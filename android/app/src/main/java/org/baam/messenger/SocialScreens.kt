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
  var title by remember(cid) { mutableStateOf(c.text("title")) }
  var slug by remember(cid) { mutableStateOf(c.text("slug")) }
  var public by remember(cid) { mutableStateOf(c.text("visibility") == "public") }
  var members by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var selectedMember by remember { mutableStateOf<JSONObject?>(null) }
  var identity by remember { mutableStateOf("") }
  var deleteConfirm by remember { mutableStateOf(false) }
  var leaveConfirm by remember { mutableStateOf(false) }
  var deletePhotoConfirm by remember { mutableStateOf(false) }
  var muted by remember { mutableStateOf(false) }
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
    }
  }
  Column(Modifier.fillMaxSize()) {
    Header("اطلاعات گفتگو", onBack)
    LazyColumn(
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      item {
        Avatar(vm, c.text("title"), c.optLong("avatar_id"), 80)
        Text("شناسه: $cid", style = MaterialTheme.typography.labelSmall)
      }
      if (c.text("kind") != "direct") {
        item {
          Field(title, { title = it }, "عنوان")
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
              }
            }
          ) {
            Text("ذخیره اطلاعات")
          }
          Row {
            TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text("تغییر عکس") }
            TextButton(onClick = { deletePhotoConfirm = true }) { Text("حذف عکس") }
          }
        }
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
        Text("اعضا و مدیران", style = MaterialTheme.typography.titleMedium)
      }
      items(members, key = { it.optJSONObject("user")?.optLong("id") ?: 0 }) { entry ->
        val user = entry.optJSONObject("user") ?: JSONObject()
        ListItem(
          headlineContent = { Text(user.text("name")) },
          supportingContent = { Text("@${user.text("username")}") },
          leadingContent = { Avatar(vm, user.text("name"), user.optLong("avatar_id")) },
          trailingContent = { TextButton(onClick = { selectedMember = entry }) { Text("مدیریت") } },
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
      if (c.text("kind") != "direct")
        item {
          OutlinedButton(onClick = { leaveConfirm = true }) { Text("خروج از گفتگو") }
          if (c.optLong("owner_id") == vm.userId)
            TextButton(onClick = { deleteConfirm = true }) { Text("حذف گروه یا کانال") }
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
        names.forEach { (key, label) ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(state.contains(key), { v -> state = if (v) state + key else state - key }, colors = signalCheckboxColors())
            Text(label)
          }
        }
        TextButton(onClick = { confirm = "remove" }) { Text("حذف از گفتگو") }
        TextButton(onClick = { confirm = "block" }) { Text("مسدود کردن کاربر برای من") }
        if (c.optLong("owner_id") == vm.userId)
          TextButton(onClick = { confirm = "transfer" }) {
            Text("انتقال مالکیت به این کاربر")
          }
      }
    },
    confirmButton = {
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
