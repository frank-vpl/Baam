package org.baam.messenger

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
fun StoriesScreen(vm: MessengerViewModel) {
  var audience by remember { mutableStateOf("public") }
  var caption by remember { mutableStateOf("") }
  var download by remember { mutableStateOf<JSONObject?>(null) }
  var deleteStory by remember { mutableStateOf<JSONObject?>(null) }
  val downloader =
    rememberLauncherForActivityResult(
      ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
      val m = download
      if (uri != null && m != null) vm.launch { vm.api.download(m, uri) }
    }
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null)
        vm.launch {
          val type = vm.api.context.contentResolver.getType(uri).orEmpty()
          val kind = if (type.startsWith("video/")) "video" else "image"
          val media = vm.api.upload(uri, kind, "story")
          vm.api.call(
            "POST",
            "/stories",
            obj("media_id" to media.optLong("id"), "caption" to caption, "audience" to audience),
          )
          vm.storyList = vm.api.list("/stories")
          caption = ""
        }
    }
  LaunchedEffect(Unit) { vm.loadStories() }
  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
    Field(caption, { caption = it }, "کپشن استوری")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      FilterChip(audience == "public", { audience = "public" }, label = { Text("عمومی") }, colors = signalChipColors())
      FilterChip(audience == "contacts", { audience = "contacts" }, label = { Text("مخاطبان من") }, colors = signalChipColors())
      TextButton(onClick = { picker.launch(arrayOf("image/*", "video/*")) }, enabled = !vm.busy) {
        Text("استوری تازه")
      }
    }
    if (vm.storyList.isNotEmpty()) {
      LazyRow(
        contentPadding = PaddingValues(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        item {
          Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(68.dp)) {
            Box(contentAlignment = Alignment.BottomEnd) {
              Avatar(vm, vm.me?.optJSONObject("user")?.text("name").orEmpty(),
                vm.me?.optJSONObject("user")?.optLong("avatar_id") ?: 0, 64)
              Surface(shape = CircleShape, color = SignalBlue, modifier = Modifier.size(22.dp)) {
                Icon(painterResource(R.drawable.ic_add), contentDescription = "استوری تازه",
                  tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.padding(3.dp))
              }
            }
            Spacer(Modifier.height(4.dp))
            Text("استوری تو", style = MaterialTheme.typography.labelMedium, maxLines = 1)
          }
        }
        items(vm.storyList, key = { "ring-${it.optLong("id")}" }) { story ->
          val author = story.optJSONObject("author")
          Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(68.dp)) {
            Box(
              Modifier.size(64.dp).clip(CircleShape)
                .border(2.5.dp, SignalBlue, CircleShape).padding(3.dp)
            ) {
              Avatar(vm, author?.text("name").orEmpty(), author?.optLong("avatar_id") ?: 0, 58)
            }
            Spacer(Modifier.height(4.dp))
            Text(author?.text("name").orEmpty(), style = MaterialTheme.typography.labelMedium,
              maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
      }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
      items(vm.storyList, key = { it.optLong("id") }) { story ->
        ElevatedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
          Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val author = story.optJSONObject("author")
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Avatar(vm, author?.text("name").orEmpty(), author?.optLong("avatar_id") ?: 0)
              Text(author?.text("name").orEmpty())
              Badge(author?.text("badge").orEmpty())
            }
            story.optJSONObject("media")?.let {
              MediaTile(vm, it, onDownload = { m ->
                download = m
                downloader.launch(m.text("name"))
              })
            }
            Text(story.text("caption"))
            Text(
              "تا ۲۴ ساعت · " + if (story.text("audience") == "public") "عمومی" else "مخاطبان",
              style = MaterialTheme.typography.labelSmall,
            )
            if (story.optLong("user_id") == vm.userId)
              TextButton(onClick = { deleteStory = story }) { Text("حذف استوری") }
          }
        }
      }
      item { TextButton(onClick = { vm.loadStories(true) }) { Text("استوری‌های بیشتر") } }
    }
  }
  deleteStory?.let { story ->
    ConfirmDialog(
      title = "حذف استوری؟",
      text = "استوری تو برای همه حذف می‌شود و قابل بازگشت نیست.",
      confirmLabel = "حذف استوری",
      onDismiss = { deleteStory = null },
    ) {
      vm.launch {
        vm.api.call("DELETE", "/stories/${story.optLong("id")}")
        vm.storyList = vm.api.list("/stories")
      }
    }
  }
}

@Composable
fun ChatInfoScreen(vm: MessengerViewModel, onBack: () -> Unit) {
  val c = vm.selected ?: return
  val cid = c.optLong("id")
  val kind = c.text("kind")
  val direct = kind == "direct"
  val isOwner = vm.userId > 0 && c.optLong("owner_id") == vm.userId
  val myPerms =
    remember(cid, c.text("my_permissions")) {
      runCatching { JSONObject(c.text("my_permissions").ifBlank { "{}" }) }
        .getOrDefault(JSONObject())
    }
  fun allowed(perm: String) = isOwner || myPerms.optBoolean(perm)
  var title by remember(cid) { mutableStateOf(c.text("title")) }
  var slug by remember(cid) { mutableStateOf(c.text("slug")) }
  var public by remember(cid) { mutableStateOf(c.text("visibility") == "public") }
  var members by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var selectedMember by remember { mutableStateOf<JSONObject?>(null) }
  var identity by remember { mutableStateOf("") }
  var deleteConfirm by remember { mutableStateOf(false) }
  var leaveConfirm by remember { mutableStateOf(false) }
  var deletePhotoConfirm by remember { mutableStateOf(false) }
  var blockConfirm by remember { mutableStateOf(false) }
  var reportConfirm by remember { mutableStateOf(false) }
  var blocked by remember { mutableStateOf(false) }
  var muted by remember { mutableStateOf(false) }
  val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null)
        vm.launch {
          val media = vm.api.upload(uri, "avatar", "avatar")
          vm.selected =
            vm.api.json("PATCH", "/conversations/$cid", obj("avatar_id" to media.optLong("id")))
        }
    }
  LaunchedEffect(cid) {
    vm.launch {
      members = vm.api.list("/conversations/$cid/members")
      val mine = vm.api.json("GET", "/conversations/$cid")
      muted = mine.optJSONObject("member")?.optBoolean("muted") ?: false
      if (direct) {
        val peerId =
          members.firstOrNull { (it.optJSONObject("user")?.optLong("id") ?: 0) != vm.userId }
            ?.optJSONObject("user")?.optLong("id") ?: 0
        blocked =
          vm.api.list("/blocks").any {
            it.optLong("UserID") == peerId || it.optLong("user_id") == peerId
          }
      }
    }
  }
  val peer =
    members.firstOrNull { (it.optJSONObject("user")?.optLong("id") ?: 0) != vm.userId }
      ?.optJSONObject("user")
  Column(Modifier.fillMaxSize()) {
    Header(if (direct) "اطلاعات کاربر" else "اطلاعات گفتگو", onBack)
    LazyColumn(
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      item {
        // Hero card
        Surface(
          shape = RoundedCornerShape(28.dp),
          color = MaterialTheme.colorScheme.surfaceVariant,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Avatar(
              vm,
              if (direct) peer?.text("name").orEmpty().ifBlank { c.text("title") } else c.text("title"),
              if (direct) peer?.optLong("avatar_id") ?: c.optLong("avatar_id") else c.optLong("avatar_id"),
              96,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(
                if (direct) peer?.text("name").orEmpty().ifBlank { c.text("title") } else c.text("title"),
                style = MaterialTheme.typography.headlineSmall,
              )
              Badge(if (direct) peer?.text("badge").orEmpty() else c.text("badge"))
            }
            Text(
              when {
                direct && peer != null -> "@${peer.text("username")}"
                c.text("slug").isNotBlank() -> "@${c.text("slug")}"
                else -> if (kind == "channel") "کانال" else "گروه"
              },
              color = SignalBlue,
              style = MaterialTheme.typography.bodyMedium,
            )
            if (direct && peer != null) {
              Text(
                presenceLabel(peer.optBoolean("online"), peer.text("last_seen_at")),
                color =
                  if (peer.optBoolean("online")) Color(0xFF2E9E5B)
                  else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
              )
              Text(
                peer.text("bio").ifBlank { "بیویی ثبت نشده است." },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
              )
            }
          }
        }
      }
      if (direct && peer != null) {
        item {
          Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
              InfoRow("آیدی", "@${peer.text("username")}") {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(peer.text("username")))
                vm.error = "آیدی کپی شد"
              }
              InfoRow("شناسهٔ کاربری", peer.optLong("id").toString())
              if (peer.text("bio").isNotBlank()) InfoRow("بیو", peer.text("bio"))
            }
          }
        }
      }
      if (!direct && allowed("edit_info")) {
        item {
          Field(title, { title = it }, "عنوان")
          Spacer(Modifier.height(10.dp))
          Field(slug, { slug = it }, "آیدی عمومی", error = rememberAvailability(vm, "conversation", slug, current = c.text("slug")))
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(public, { public = it }, colors = signalSwitchColors())
            Text("عمومی و قابل‌جستجو")
          }
          Button(
            onClick = {
              vm.launch {
                vm.selected =
                  vm.api.json(
                    "PATCH",
                    "/conversations/$cid",
                    obj(
                      "title" to title,
                      "slug" to slug,
                      "visibility" to if (public) "public" else "private",
                    ),
                  )
                vm.error = "اطلاعات با موفقیت ذخیره شد ✓"
              }
            },
            shape = RoundedCornerShape(22.dp),
            colors = signalButtonColors(),
          ) {
            Text("ذخیره اطلاعات")
          }
          Row {
            TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text("تغییر عکس") }
            TextButton(onClick = { deletePhotoConfirm = true }) { Text("حذف عکس") }
          }
        }
      }
      if (!direct && allowed("invite")) {
        item {
          Field(identity, { identity = it }, "دعوت با ایمیل یا آیدی")
          TextButton(
            onClick = {
              vm.launch {
                vm.api.call("POST", "/conversations/$cid/invite", obj("identity" to identity))
                identity = ""
              }
            }
          ) {
            Text("ارسال دعوت برای تأیید کاربر")
          }
        }
      }
      item {
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.surfaceVariant,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Switch(
              muted,
              { v ->
                vm.launch {
                  vm.api.call("PATCH", "/conversations/$cid/members/${vm.userId}", obj("muted" to v))
                  muted = v
                }
              },
              colors = signalSwitchColors(),
            )
            Text("بی‌صدا کردن اعلان این گفتگو")
          }
        }
      }
      if (direct && peer != null) {
        item {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
              onClick = { blockConfirm = true },
              modifier = Modifier.fillMaxWidth().height(52.dp),
              shape = RoundedCornerShape(26.dp),
              colors =
                ButtonDefaults.outlinedButtonColors(
                  contentColor = MaterialTheme.colorScheme.error
                ),
            ) {
              Text(if (blocked) "رفع مسدودی کاربر" else "مسدود کردن کاربر")
            }
            OutlinedButton(
              onClick = { reportConfirm = true },
              modifier = Modifier.fillMaxWidth().height(52.dp),
              shape = RoundedCornerShape(26.dp),
            ) {
              Icon(painterResource(R.drawable.ic_flag), contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("گزارش کاربر")
            }
          }
        }
      }
      if (!direct) {
        item { Text("اعضا و مدیران", style = MaterialTheme.typography.titleMedium) }
        items(members, key = { it.optJSONObject("user")?.optLong("id") ?: 0 }) { entry ->
          val user = entry.optJSONObject("user") ?: JSONObject()
          val memberPerms =
            runCatching { JSONObject(entry.optJSONObject("member")?.text("permissions") ?: "{}") }
              .getOrDefault(JSONObject())
          val isMemberOwner = user.optLong("id") == c.optLong("owner_id")
          val isAdminMember =
            isMemberOwner || memberPerms.keys().asSequence().any { memberPerms.optBoolean(it) }
          ListItem(
            headlineContent = {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(user.text("name"))
                Badge(user.text("badge"))
              }
            },
            supportingContent = {
              Text(
                "@${user.text("username")}" +
                  when {
                    isMemberOwner -> " · مالک"
                    isAdminMember -> " · مدیر"
                    else -> ""
                  }
              )
            },
            leadingContent = { Avatar(vm, user.text("name"), user.optLong("avatar_id")) },
            trailingContent = {
              if (allowed("manage_admins") && user.optLong("id") != vm.userId && !isMemberOwner)
                TextButton(onClick = { selectedMember = entry }) { Text("مدیریت") }
            },
          )
        }
        item {
          TextButton(
            onClick = {
              vm.launch {
                val last = members.lastOrNull()?.optJSONObject("user")?.optLong("id") ?: 0
                members =
                  (members + vm.api.list("/conversations/$cid/members?after=$last")).distinctBy {
                    it.optJSONObject("user")?.optLong("id") ?: 0
                  }
              }
            }
          ) {
            Text("اعضای بیشتر")
          }
        }
        item {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!isOwner)
              OutlinedButton(
                onClick = { leaveConfirm = true },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
              ) {
                Text("خروج از گفتگو")
              }
            if (isOwner)
              TextButton(onClick = { deleteConfirm = true }) { Text("حذف گروه یا کانال") }
          }
        }
      }
    }
  }
  selectedMember?.let { entry ->
    MemberDialog(
      vm,
      c,
      entry,
      onDismiss = { selectedMember = null },
      onChanged = {
        vm.launch { members = vm.api.list("/conversations/$cid/members") }
        selectedMember = null
      },
    )
  }
  if (blockConfirm && peer != null)
    ConfirmDialog(
      title = if (blocked) "رفع مسدودی؟" else "مسدود کردن کاربر؟",
      text =
        if (blocked) "«${peer.text("name")}» دوباره می‌تواند به تو پیام بدهد."
        else "«${peer.text("name")}» برای تو مسدود می‌شود و دیگر نمی‌تواند به تو پیام بدهد.",
      confirmLabel = if (blocked) "رفع مسدودی" else "مسدود کردن",
      onDismiss = { blockConfirm = false },
    ) {
      vm.launch {
        if (blocked) vm.api.call("DELETE", "/blocks/${peer.optLong("id")}")
        else vm.api.call("PUT", "/blocks/${peer.optLong("id")}")
        blocked = !blocked
      }
    }
  if (reportConfirm && peer != null)
    ConfirmDialog(
      title = "گزارش این کاربر؟",
      text = "«${peer.text("name")}» برای بررسی به مدیران فرستاده می‌شود.",
      confirmLabel = "ارسال گزارش",
      danger = false,
      onDismiss = { reportConfirm = false },
    ) {
      vm.launch {
        vm.api.call(
          "POST",
          "/reports",
          obj("target_type" to "user", "target_id" to peer.optLong("id"), "reason" to "گزارش کاربر از اطلاعات گفتگو"),
        )
        vm.error = "گزارش با موفقیت ارسال شد ✓"
      }
    }
  if (deleteConfirm)
    ConfirmDialog(
      title = "حذف کامل گفتگو؟",
      text = "پیام‌ها و عضویت‌ها حذف می‌شوند. این کار قابل بازگشت نیست.",
      confirmLabel = "حذف کامل",
      onDismiss = { deleteConfirm = false },
    ) {
      vm.launch {
        vm.api.call("DELETE", "/conversations/$cid")
        vm.selected = null
        vm.refreshLists()
      }
    }
  if (leaveConfirm)
    ConfirmDialog(
      title = "خروج از گفتگو؟",
      text = "از این گروه یا کانال خارج می‌شوی و دیگر پیام‌های تازه را نمی‌بینی.",
      confirmLabel = "خروج از گفتگو",
      onDismiss = { leaveConfirm = false },
    ) {
      vm.launch {
        vm.api.call("DELETE", "/conversations/$cid/members/${vm.userId}")
        vm.selected = null
        vm.refreshLists()
      }
    }
  if (deletePhotoConfirm)
    ConfirmDialog(
      title = "حذف عکس گفتگو؟",
      text = "عکس این گروه یا کانال حذف می‌شود.",
      confirmLabel = "حذف عکس",
      onDismiss = { deletePhotoConfirm = false },
    ) {
      vm.launch {
        vm.selected = vm.api.json("PATCH", "/conversations/$cid", obj("avatar_id" to 0))
      }
    }
}

@Composable
fun InfoRow(label: String, value: String, onClick: (() -> Unit)? = null) {
  Row(
    Modifier.fillMaxWidth()
      .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
      .padding(vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      label,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(110.dp),
    )
    Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    if (onClick != null)
      Icon(
        painterResource(R.drawable.ic_copy),
        contentDescription = "کپی",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
  }
}

@Composable
fun MemberDialog(
  vm: MessengerViewModel,
  c: JSONObject,
  entry: JSONObject,
  onDismiss: () -> Unit,
  onChanged: () -> Unit,
) {
  val member = entry.optJSONObject("member") ?: JSONObject()
  val user = entry.optJSONObject("user") ?: JSONObject()
  val rights = remember {
    runCatching { JSONObject(member.text("permissions")) }.getOrDefault(JSONObject())
  }
  var state by remember {
    mutableStateOf(rights.keys().asSequence().filter { rights.optBoolean(it) }.toSet())
  }
  var confirm by remember { mutableStateOf<String?>(null) }
  val isOwner = vm.userId > 0 && c.optLong("owner_id") == vm.userId
  val myPerms =
    remember(c.optLong("id")) {
      runCatching { JSONObject(c.text("my_permissions").ifBlank { "{}" }) }
        .getOrDefault(JSONObject())
    }
  fun allowed(perm: String) = isOwner || myPerms.optBoolean(perm)
  val names =
    listOf(
      "post" to "ارسال در کانال",
      "edit_info" to "ویرایش اطلاعات و عکس",
      "invite" to "دعوت کاربران",
      "manage_admins" to "مدیریت مدیران",
      "delete_messages" to "حذف پیام دیگران",
      "pin" to "سنجاق پیام",
      "poll" to "نظرسنجی",
      "remove_members" to "حذف اعضا",
    )
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(user.text("name")) },
    text = {
      Column {
        if (allowed("manage_admins"))
        names.forEach { (key, label) ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(state.contains(key), { v -> state = if (v) state + key else state - key }, colors = signalCheckboxColors())
            Text(label)
          }
        }
        if (allowed("remove_members"))
          TextButton(onClick = { confirm = "remove" }) { Text("حذف از گفتگو") }
        TextButton(onClick = { confirm = "block" }) { Text("مسدود کردن کاربر برای من") }
        if (c.optLong("owner_id") == vm.userId)
          TextButton(onClick = { confirm = "transfer" }) {
            Text("انتقال مالکیت به این کاربر")
          }
      }
    },
    confirmButton = {
      if (allowed("manage_admins"))
        TextButton(onClick = { confirm = "permissions" }) { Text("ذخیره دسترسی‌ها") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )
  when (confirm) {
    "remove" ->
      ConfirmDialog(
        title = "حذف عضو؟",
        text = "«${user.text("name")}» از این گفتگو حذف می‌شود.",
        confirmLabel = "حذف عضو",
        onDismiss = { confirm = null },
      ) {
        vm.launch {
          vm.api.call(
            "DELETE",
            "/conversations/${c.optLong("id")}/members/${user.optLong("id")}",
          )
          onChanged()
        }
      }
    "block" ->
      ConfirmDialog(
        title = "مسدود کردن کاربر؟",
        text = "«${user.text("name")}» برای تو مسدود می‌شود و دیگر نمی‌تواند به تو پیام بدهد.",
        confirmLabel = "مسدود کردن",
        onDismiss = { confirm = null },
      ) {
        vm.launch {
          vm.api.call("PUT", "/blocks/${user.optLong("id")}")
          onChanged()
        }
      }
    "transfer" ->
      ConfirmDialog(
        title = "انتقال مالکیت؟",
        text =
          "مالکیت این گفتگو به «${user.text("name")}» منتقل می‌شود و تو دیگر مالک نخواهی بود. این کار به‌سادگی قابل بازگشت نیست.",
        confirmLabel = "انتقال مالکیت",
        onDismiss = { confirm = null },
      ) {
        vm.launch {
          vm.api.call(
            "POST",
            "/conversations/${c.optLong("id")}/transfer",
            obj("user_id" to user.optLong("id")),
          )
          vm.selected =
            vm.api
              .json("GET", "/conversations/${c.optLong("id")}")
              .optJSONObject("conversation") ?: JSONObject()
          onChanged()
        }
      }
    "permissions" ->
      ConfirmDialog(
        title = "ذخیره دسترسی‌ها؟",
        text = "دسترسی‌های «${user.text("name")}» در این گفتگو تغییر می‌کند.",
        confirmLabel = "ذخیره دسترسی‌ها",
        danger = false,
        onDismiss = { confirm = null },
      ) {
        vm.launch {
          val p = JSONObject()
          state.forEach { p.put(it, true) }
          vm.api.call(
            "PATCH",
            "/conversations/${c.optLong("id")}/members/${user.optLong("id")}",
            obj("permissions" to p),
          )
          onChanged()
        }
      }
  }
}
