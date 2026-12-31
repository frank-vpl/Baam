package org.baam.messenger

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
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
            obj("media_id" to media.getLong("id"), "caption" to caption, "audience" to audience),
          )
          vm.storyList = vm.api.list("/stories")
          caption = ""
        }
    }
  LaunchedEffect(Unit) { vm.loadStories() }
  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
    Field(caption, { caption = it }, "کپشن استوری")
    Row(verticalAlignment = Alignment.CenterVertically) {
      FilterChip(audience == "public", { audience = "public" }, label = { Text("عمومی") })
      FilterChip(audience == "contacts", { audience = "contacts" }, label = { Text("مخاطبان من") })
      TextButton(onClick = { picker.launch(arrayOf("image/*", "video/*")) }, enabled = !vm.busy) {
        Text("استوری تازه")
      }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp)) {
      items(vm.storyList, key = { it.optLong("id") }) { story ->
        ElevatedCard(Modifier.fillMaxWidth()) {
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
              MediaTile(vm, it) { m ->
                download = m
                downloader.launch(m.text("name"))
              }
            }
            Text(story.text("caption"))
            Text(
              "تا ۲۴ ساعت · " + if (story.text("audience") == "public") "عمومی" else "مخاطبان",
              style = MaterialTheme.typography.labelSmall,
            )
            if (story.optLong("user_id") == vm.userId)
              TextButton(
                onClick = {
                  vm.launch {
                    vm.api.call("DELETE", "/stories/${story.optLong("id")}")
                    vm.storyList = vm.api.list("/stories")
                  }
                }
              ) {
                Text("حذف استوری")
              }
          }
        }
      }
      item { TextButton(onClick = { vm.loadStories(true) }) { Text("استوری‌های بیشتر") } }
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
  var muted by remember { mutableStateOf(false) }
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null)
        vm.launch {
          val media = vm.api.upload(uri, "avatar", "avatar")
          vm.selected =
            vm.api.json("PATCH", "/conversations/$cid", obj("avatar_id" to media.getLong("id")))
        }
    }
  LaunchedEffect(cid) {
    vm.launch {
      members = vm.api.list("/conversations/$cid/members")
      val mine = vm.api.json("GET", "/conversations/$cid")
      muted = mine.getJSONObject("member").optBoolean("muted")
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
          Field(slug, { slug = it }, "آیدی عمومی")
          Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(public, { public = it })
            Text("عمومی و قابل جستجو")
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
            TextButton(
              onClick = {
                vm.launch {
                  vm.selected = vm.api.json("PATCH", "/conversations/$cid", obj("avatar_id" to 0))
                }
              }
            ) {
              Text("حذف عکس")
            }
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
        Row(verticalAlignment = Alignment.CenterVertically) {
          Switch(
            muted,
            { v ->
              vm.launch {
                vm.api.call("PATCH", "/conversations/$cid/members/${vm.userId}", obj("muted" to v))
                muted = v
              }
            },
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
              val last = members.lastOrNull()?.getJSONObject("user")?.optLong("id") ?: 0
              members =
                (members + vm.api.list("/conversations/$cid/members?after=$last")).distinctBy {
                  it.getJSONObject("user").optLong("id")
                }
            }
          }
        ) {
          Text("اعضای بیشتر")
        }
      }
      if (c.text("kind") != "direct")
        item {
          OutlinedButton(
            onClick = {
              vm.launch {
                vm.api.call("DELETE", "/conversations/$cid/members/${vm.userId}")
                vm.selected = null
                vm.refreshLists()
              }
            }
          ) {
            Text("خروج از گفتگو")
          }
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
    AlertDialog(
      onDismissRequest = { deleteConfirm = false },
      title = { Text("حذف کامل گفتگو؟") },
      text = { Text("پیام‌ها و عضویت‌ها حذف می‌شوند. این کار قابل بازگشت نیست.") },
      confirmButton = {
        TextButton(
          onClick = {
            vm.launch {
              vm.api.call("DELETE", "/conversations/$cid")
              vm.selected = null
              vm.refreshLists()
            }
            deleteConfirm = false
          }
        ) {
          Text("حذف کامل")
        }
      },
      dismissButton = { TextButton(onClick = { deleteConfirm = false }) { Text("انصراف") } },
    )
}

@Composable
fun MemberDialog(
  vm: MessengerViewModel,
  c: JSONObject,
  entry: JSONObject,
  onDismiss: () -> Unit,
  onChanged: () -> Unit,
) {
  val member = entry.getJSONObject("member")
  val user = entry.getJSONObject("user")
  val rights = remember {
    runCatching { JSONObject(member.text("permissions")) }.getOrDefault(JSONObject())
  }
  var state by remember {
    mutableStateOf(rights.keys().asSequence().filter { rights.optBoolean(it) }.toSet())
  }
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
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(state.contains(key), { v -> state = if (v) state + key else state - key })
            Text(label)
          }
        }
        TextButton(
          onClick = {
            vm.launch {
              vm.api.call(
                "DELETE",
                "/conversations/${c.getLong("id")}/members/${user.getLong("id")}",
              )
              onChanged()
            }
          }
        ) {
          Text("حذف از گفتگو")
        }
        TextButton(
          onClick = {
            vm.launch {
              vm.api.call("PUT", "/blocks/${user.getLong("id")}")
              onChanged()
            }
          }
        ) {
          Text("مسدود کردن کاربر برای من")
        }
        if (c.optLong("owner_id") == vm.userId)
          TextButton(
            onClick = {
              vm.launch {
                vm.api.call(
                  "POST",
                  "/conversations/${c.getLong("id")}/transfer",
                  obj("user_id" to user.getLong("id")),
                )
                vm.selected =
                  vm.api
                    .json("GET", "/conversations/${c.getLong("id")}")
                    .getJSONObject("conversation")
                onChanged()
              }
            }
          ) {
            Text("انتقال مالکیت به این کاربر")
          }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          vm.launch {
            val p = JSONObject()
            state.forEach { p.put(it, true) }
            vm.api.call(
              "PATCH",
              "/conversations/${c.getLong("id")}/members/${user.getLong("id")}",
              obj("permissions" to p),
            )
            onChanged()
          }
        }
      ) {
        Text("ذخیره دسترسی‌ها")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )
}
