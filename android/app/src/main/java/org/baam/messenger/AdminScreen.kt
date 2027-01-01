package org.baam.messenger

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
fun AdminScreen(vm: MessengerViewModel, onBack: () -> Unit) {
  var tab by remember { mutableIntStateOf(0) }
  val permissions =
    runCatching { JSONObject((vm.me?.optJSONObject("role") ?: JSONObject()).text("permissions").ifBlank { "{}" }) }
      .getOrDefault(JSONObject())
  val sections =
    listOf(
        "users" to "کاربران",
        "roles" to "نقش‌ها",
        "settings" to "محدودیت‌ها",
        "retention" to "پاک‌سازی",
        "explore" to "اکسپلور",
        "reports" to "گزارش‌ها",
      )
      .filter { permissions.optBoolean("*") || permissions.optBoolean("admin.${it.first}") }
  Column(Modifier.fillMaxSize()) {
    Header("پنل مدیریت", onBack)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
      sections.forEachIndexed { i, p ->
        FilterChip(tab == i, { tab = i }, label = { Text(p.second) }, colors = signalChipColors())
      }
    }
    Box(Modifier.weight(1f)) {
      when (sections.getOrNull(tab)?.first) {
        "users" -> AdminUsers(vm)
        "roles" -> AdminRoles(vm)
        "settings" -> AdminSettings(vm)
        "retention" -> AdminRetention(vm)
        "explore" -> AdminExplore(vm)
        "reports" -> AdminReports(vm)
      }
    }
  }
}

@Composable
fun AdminUsers(vm: MessengerViewModel) {
  var users by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var usersEnd by remember { mutableStateOf(false) }
  var usersLoading by remember { mutableStateOf(false) }
  var q by remember { mutableStateOf("") }
  var selected by remember { mutableStateOf<JSONObject?>(null) }
  fun load(more: Boolean = false) {
    if (more && (usersEnd || usersLoading)) return
    if (!more) usersEnd = false
    usersLoading = true
    vm.launch {
      try {
        val before = if (more && users.isNotEmpty()) "&before=${users.lastOrNull()?.optLong("id") ?: 0}" else ""
        val next = vm.api.list("/admin/users?q=${android.net.Uri.encode(q)}$before")
        users = if (more) (users + next).distinctBy { it.optLong("id") } else next
        if (next.size < 30) usersEnd = true
      } finally {
        usersLoading = false
      }
    }
  }
  LaunchedEffect(Unit) { load() }
  Column(Modifier.padding(16.dp)) {
    Field(q, { q = it }, "نام، آیدی یا ایمیل")
    TextButton(onClick = { load() }) { Text("جستجو") }
    val usersState = rememberLazyListState()
    InfiniteScrollEffect(usersState, users.size) { load(true) }
    LazyColumn(state = usersState) {
      items(users, key = { it.optLong("id") }) { u ->
        ListItem(
          headlineContent = {
            Row {
              Text(u.text("name"))
              Badge(u.text("badge"))
            }
          },
          supportingContent = {
            Text(
              "${u.text("email")} · نقش ${u.optLong("role_id")}" +
                if (u.optBoolean("banned")) " · مسدود" else ""
            )
          },
          trailingContent = { TextButton(onClick = { selected = u }) { Text("ویرایش") } },
        )
      }
    }
  }
  selected?.let {
    UserDialog(
      vm,
      it,
      onDismiss = { selected = null },
      onSaved = {
        selected = null
        load()
      },
    )
  }
}

@Composable
fun BadgePicker(value: String, onValue: (String) -> Unit) {
  Row(Modifier.horizontalScroll(rememberScrollState())) {
    listOf("" to "بدون تیک", "blue" to "آبی", "yellow" to "زرد", "pink" to "صورتی", "red" to "قرمز")
      .forEach { (key, title) ->
        FilterChip(value == key, { onValue(key) }, label = { Text(title) }, leadingIcon = if (key.isNotBlank()) ({ Badge(key) }) else null, colors = signalChipColors())
      }
  }
}

@Composable
fun UserDialog(
  vm: MessengerViewModel,
  user: JSONObject,
  onDismiss: () -> Unit,
  onSaved: () -> Unit,
) {
  var name by remember { mutableStateOf(user.text("name")) }
  var email by remember { mutableStateOf(user.text("email")) }
  var username by remember { mutableStateOf(user.text("username")) }
  var password by remember { mutableStateOf("") }
  var role by remember { mutableStateOf(user.optLong("role_id").toString()) }
  var badge by remember { mutableStateOf(user.text("badge")) }
  var banned by remember { mutableStateOf(user.optBoolean("banned")) }
  var delete by remember { mutableStateOf(false) }
  var confirmSave by remember { mutableStateOf(false) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("کاربر #${user.optLong("id")}") },
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Field(name, { name = it }, "نام")
        Field(username, { username = it }, "آیدی")
        Field(email, { email = it }, "ایمیل")
        Field(role, { role = it }, "شماره نقش")
        OutlinedTextField(
          password,
          { password = it },
          label = { Text("رمز جدید؛ خالی = بدون تغییر") },
          visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
          modifier = Modifier.fillMaxWidth(),
        )
        BadgePicker(badge) { badge = it }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Switch(banned, { banned = it }, colors = signalSwitchColors())
          Text("بن حساب")
        }
        TextButton(onClick = { delete = true }) { Text("حذف حساب") }
      }
    },
    confirmButton = {
      TextButton(onClick = { confirmSave = true }) { Text("ذخیره") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )
  if (confirmSave)
    ConfirmDialog(
      title = "ذخیره تغییرات کاربر؟",
      text =
        "اطلاعات، نقش و وضعیت بن «${user.text("username")}» تغییر می‌کند." +
          if (banned && !user.optBoolean("banned")) " این حساب مسدود می‌شود." else "",
      confirmLabel = "ذخیره تغییرات",
      danger = banned && !user.optBoolean("banned"),
      onDismiss = { confirmSave = false },
    ) {
      vm.launch {
            val r = role.toLongOrNull() ?: error("شماره نقش معتبر نیست")
            val body =
              obj(
                "name" to name,
                "username" to username,
                "email" to email,
                "role_id" to r,
                "badge" to badge,
                "banned" to banned,
              )
            if (password.isNotBlank()) body.put("password", password)
            vm.api.call("PATCH", "/admin/users/${user.optLong("id")}", body)
            vm.error = "کاربر با موفقیت ویرایش شد ✓"
            onSaved()
      }
    }
  if (delete)
    ConfirmDialog(
      title = "حذف حساب ${user.text("username")}؟",
      text = "حساب و نشست‌ها حذف می‌شوند. مالکیت گروه‌ها و کانال‌ها باید قبلاً منتقل شود.",
      confirmLabel = "حذف حساب",
      onDismiss = { delete = false },
    ) {
      vm.launch {
        vm.api.call("DELETE", "/admin/users/${user.optLong("id")}")
        vm.error = "کاربر حذف شد ✓"
        onSaved()
      }
    }
}

@Composable
fun AdminRoles(vm: MessengerViewModel) {
  var roles by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var rolesEnd by remember { mutableStateOf(false) }
  var rolesLoading by remember { mutableStateOf(false) }
  var options by remember { mutableStateOf<List<String>>(emptyList()) }
  var selected by remember { mutableStateOf<JSONObject?>(null) }
  fun load(more: Boolean = false) {
    if (more && (rolesEnd || rolesLoading)) return
    if (!more) rolesEnd = false
    rolesLoading = true
    vm.launch {
      try {
      val r =
        vm.api.json(
          "GET",
          "/admin/roles" +
            (if (more && roles.isNotEmpty()) "?after=${roles.lastOrNull()?.optLong("id") ?: 0}" else ""),
        )
      val next = r.optJSONArray("roles")?.objects() ?: emptyList()
      roles = if (more) roles + next else next
      options =
        (r.optJSONArray("permissions")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList())
      if (next.size < 30) rolesEnd = true
      } finally {
        rolesLoading = false
      }
    }
  }
  LaunchedEffect(Unit) { load() }
  Column(Modifier.padding(16.dp)) {
    Button(
      onClick = { selected = obj("id" to 0, "name" to "", "permissions" to "{}", "limits" to "{}") },
      colors = signalButtonColors(),
    ) {
      Text("نقش تازه")
    }
    val rolesState = rememberLazyListState()
    InfiniteScrollEffect(rolesState, roles.size) { load(true) }
    LazyColumn(state = rolesState) {
      items(roles, key = { it.optLong("id") }) { r ->
        ListItem(
          headlineContent = { Text("${r.optLong("id")} · ${r.text("name")}") },
          trailingContent = {
            TextButton(onClick = { selected = r }, enabled = r.optLong("id") != 1L) {
              Text("ویرایش")
            }
          },
        )
      }
    }
  }
  selected?.let {
    RoleDialog(
      vm,
      it,
      options,
      onDismiss = { selected = null },
      onSaved = {
        selected = null
        load()
      },
    )
  }
}

private fun permissionLabel(k: String) =
  mapOf(
    "chat.send" to "ارسال پیام",
    "chat.image" to "تصویر",
    "chat.video" to "ویدیو",
    "chat.voice" to "ویس",
    "chat.music" to "موزیک",
    "chat.document" to "سند",
    "chat.location" to "موقعیت",
    "chat.create_group" to "ساخت گروه",
    "chat.create_channel" to "ساخت کانال",
    "story.create" to "انتشار استوری",
    "admin.users" to "مدیریت کاربران",
    "admin.roles" to "مدیریت نقش‌ها",
    "admin.settings" to "تنظیم محدودیت‌ها",
    "admin.retention" to "پاک‌سازی محتوا",
    "admin.explore" to "مدیریت اکسپلور و تیک‌ها",
  )[k] ?: k

@Composable
fun RoleDialog(
  vm: MessengerViewModel,
  role: JSONObject,
  options: List<String>,
  onDismiss: () -> Unit,
  onSaved: () -> Unit,
) {
  val original = remember { JSONObject(role.text("permissions")) }
  var selected by remember { mutableStateOf(options.filter { original.optBoolean(it) }.toSet()) }
  var name by remember { mutableStateOf(role.text("name")) }
  var limits by remember { mutableStateOf(JSONObject(role.text("limits"))) }
  var confirm by remember { mutableStateOf<String?>(null) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("نقش #${role.optLong("id")}") },
    text = {
      Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
        Field(name, { name = it }, "نام نقش")
        options.forEach { k ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(
              selected.contains(k),
              { v -> selected = if (v) selected + k else selected - k },
              colors = signalCheckboxColors(),
            )
            Text(permissionLabel(k))
          }
        }
        Text(
          "محدودیت نقش؛ خالی = سقف عمومی. حجم‌ها برحسب بایت.",
          style = MaterialTheme.typography.bodySmall,
        )
        listOf("text", "caption", "image", "video", "voice", "music", "document", "avatar", "story_daily", "edit_group_hours", "edit_private_hours")
          .forEach { k ->
            Field(
              limits.text(k),
              { s ->
                limits =
                  JSONObject(limits.toString()).apply { if (s.isBlank()) remove(k) else put(k, s) }
              },
              when (k) { "text" -> "طول متن"; "caption" -> "طول کپشن"; "story_daily" -> "سقف استوری روزانه (۰ = نامحدود، خالی = ۲۰)"; "edit_group_hours" -> "مهلت ویرایش گروه/کانال ساعت (پیش‌فرض ۴۸، ۰ = نامحدود)"; "edit_private_hours" -> "مهلت ویرایش خصوصی ساعت (پیش‌فرض ۲۴، ۰ = نامحدود)"; else -> k },
            )
          }
        if (role.optLong("id") > 2)
          TextButton(onClick = { confirm = "delete" }) { Text("حذف نقش بدون کاربر") }
      }
    },
    confirmButton = {
      TextButton(onClick = { confirm = "save" }) { Text("ذخیره نقش") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
  )
  when (confirm) {
    "save" ->
      ConfirmDialog(
        title = "ذخیره نقش؟",
        text = "دسترسی‌ها و محدودیت‌های نقش «$name» برای همهٔ کاربران این نقش تغییر می‌کند.",
        confirmLabel = "ذخیره نقش",
        danger = false,
        onDismiss = { confirm = null },
      ) {
        vm.launch {
            val p = JSONObject()
            selected.forEach { p.put(it, true) }
            val l = JSONObject()
            limits.keys().forEach { k ->
              l.put(k, limits.text(k).toLongOrNull() ?: error("محدودیت نامعتبر"))
            }
            val id = role.optLong("id")
            vm.api.call(
              if (id == 0L) "POST" else "PUT",
              "/admin/roles" + if (id == 0L) "" else "/$id",
              obj("name" to name, "permissions" to p, "limits" to l),
            )
            onSaved()
        }
      }
    "delete" ->
      ConfirmDialog(
        title = "حذف نقش؟",
        text = "نقش «${role.text("name")}» حذف می‌شود. این کار قابل بازگشت نیست.",
        confirmLabel = "حذف نقش",
        onDismiss = { confirm = null },
      ) {
        vm.launch {
          vm.api.call("DELETE", "/admin/roles/${role.optLong("id")}")
          vm.error = "نقش حذف شد ✓"
          onSaved()
        }
      }
  }
}

@Composable
fun AdminSettings(vm: MessengerViewModel) {
  var data by remember { mutableStateOf<JSONObject?>(null) }
  var confirmSave by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) { vm.launch { data = vm.api.json("GET", "/admin/settings") } }
  val d = data ?: return
  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    ForcedChannelSettings(vm)
    StorageSettings(vm)
    Text("سقف‌های عمومی", style = MaterialTheme.typography.titleLarge)
    listOf(
        "text" to "طول متن",
        "caption" to "طول کپشن",
        "retention_days" to "حذف خودکار بعد از چند روز؛ صفر = خاموش",
      )
      .forEach { (k, title) ->
        Field(d.text(k), { s -> data = JSONObject(d.toString()).put(k, s) }, title)
      }
    Text("سقف فایل‌ها برحسب بایت؛ صفر = غیرفعال")
    listOf(
        "image" to "تصویر",
        "video" to "ویدیو",
        "voice" to "ویس",
        "music" to "موزیک",
        "document" to "سند",
        "avatar" to "عکس پروفایل",
      )
      .forEach { (key, title) ->
        Field(
          (d.optJSONObject("upload") ?: JSONObject()).text(key),
          { s -> data = JSONObject(d.toString()).apply { put("upload", (optJSONObject("upload") ?: JSONObject()).put(key, s)) } },
          title,
        )
      }
    ModePicker(d.text("retention_mode")) { s ->
      data = JSONObject(d.toString()).put("retention_mode", s)
    }
    Button(onClick = { confirmSave = true }, colors = signalButtonColors()) {
      Text("ذخیره تنظیمات")
    }
  }
  if (confirmSave)
    ConfirmDialog(
      title = "ذخیره محدودیت‌ها؟",
      text = "سقف‌های عمومی و سیاست پاک‌سازی برای همهٔ کاربران تغییر می‌کند.",
      confirmLabel = "ذخیره تنظیمات",
      danger = false,
      onDismiss = { confirmSave = false },
    ) {
      vm.launch {
          val result = JSONObject(d.toString())
          listOf("text", "caption", "retention_days").forEach { k ->
            result.put(k, d.text(k).toLongOrNull() ?: error("عدد نامعتبر"))
          }
          (result.optJSONObject("upload") ?: JSONObject()).keys().forEach { k ->
            (result.optJSONObject("upload") ?: JSONObject().also { result.put("upload", it) })
              .put(k, (d.optJSONObject("upload") ?: JSONObject()).text(k).toLongOrNull() ?: error("حجم نامعتبر"))
          }
          data = vm.api.json("PUT", "/admin/settings", result)
      }
    }
}

@Composable
fun ModePicker(mode: String, onChange: (String) -> Unit) {
  Row(Modifier.horizontalScroll(rememberScrollState())) {
    listOf("messages" to "فقط پیام", "files" to "فقط فایل", "both" to "پیام و فایل").forEach {
      (key, title) ->
      FilterChip(mode == key, { onChange(key) }, label = { Text(title) }, colors = signalChipColors())
    }
  }
}

@Composable
fun AdminRetention(vm: MessengerViewModel) {
  var days by remember { mutableStateOf("7") }
  var mode by remember { mutableStateOf("both") }
  var preview by remember { mutableStateOf<JSONObject?>(null) }
  Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Text("پاک‌سازی قدیمی‌ها", style = MaterialTheme.typography.titleLarge)
    Field(days, { days = it }, "قدیمی‌تر از چند روز؟ ۳، ۷، ۱۰، ۲۰…")
    ModePicker(mode) { mode = it }
    Text("عکس فعال کاربران، گروه‌ها و کانال‌ها از پاک‌سازی پیام‌ها مستثناست.")
    Button(
      colors = signalButtonColors(),
      onClick = {
        vm.launch {
          preview =
            vm.api.json(
              "POST",
              "/admin/retention",
              obj(
                "days" to (days.toIntOrNull() ?: error("تعداد روز نامعتبر")),
                "mode" to mode,
                "dry_run" to true,
              ),
            )
        }
      }
    ) {
      Text("پیش‌نمایش حذف")
    }
  }
  preview?.let { p ->
    ConfirmDialog(
      title = "تأیید پاک‌سازی",
      text =
        "${p.optLong("messages")} پیام و ${p.optLong("files")} فایل در پیش‌نمایش. این عملیات قابل بازگشت نیست.",
      confirmLabel = "اجرای حذف",
      onDismiss = { preview = null },
    ) {
      vm.launch {
        vm.api.call(
          "POST",
          "/admin/retention",
          obj("days" to days.toInt(), "mode" to mode, "dry_run" to false),
        )
        preview = null
      }
    }
  }
}

@Composable
fun AdminExplore(vm: MessengerViewModel) {
  var query by remember { mutableStateOf("") }
  var results by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var selected by remember { mutableStateOf<JSONObject?>(null) }
  var badge by remember { mutableStateOf("") }
  var show by remember { mutableStateOf(true) }
  var confirmSave by remember { mutableStateOf(false) }
  fun search() {
    vm.launch {
      results =
        vm.api.list("/admin/conversations?q=${android.net.Uri.encode(query.trim())}")
    }
  }
  LaunchedEffect(Unit) { search() }
  Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("اکسپلور و تیک‌ها", style = MaterialTheme.typography.titleLarge)
    Text(
      "اول گروه یا کانال را جستجو کن، بعد تیک و نمایش در اکسپلور را ویرایش کن.",
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      style = MaterialTheme.typography.bodyMedium,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Box(Modifier.weight(1f)) {
        Field(query, { query = it }, "جستجوی عنوان، آیدی یا شناسه")
      }
      Button(
        onClick = { search() },
        shape = RoundedCornerShape(20.dp),
        colors = signalButtonColors(),
        modifier = Modifier.height(52.dp),
      ) {
        Text("جستجو")
      }
    }
    if (selected == null) {
      if (results.isEmpty())
        Text(
          "گروه یا کانالی پیدا نشد.",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 12.dp),
        )
      LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(results, key = { it.optLong("id") }) { c ->
          Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier =
              Modifier.fillMaxWidth().clickable {
                selected = c
                badge = c.text("badge")
                show = c.optBoolean("explore")
              },
          ) {
            Row(
              Modifier.padding(14.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Avatar(vm, c.text("title"), c.optLong("avatar_id"), 52)
              Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  Text(c.text("title"), style = MaterialTheme.typography.titleMedium)
                  Badge(c.text("badge"))
                }
                Text(
                  (if (c.text("kind") == "channel") "کانال" else "گروه") +
                    " · @${c.text("slug")} · شناسه ${c.optLong("id")}" +
                    if (c.optBoolean("explore")) " · در اکسپلور" else "",
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  style = MaterialTheme.typography.bodySmall,
                )
              }
              Text("ویرایش", color = SignalBlue, style = MaterialTheme.typography.labelLarge)
            }
          }
        }
      }
    } else {
      val c = selected!!
      Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          Modifier.padding(18.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Avatar(vm, c.text("title"), c.optLong("avatar_id"), 80)
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(c.text("title"), style = MaterialTheme.typography.titleLarge)
            Badge(badge)
          }
          Text(
            (if (c.text("kind") == "channel") "کانال" else "گروه") +
              " · @${c.text("slug")} · شناسه ${c.optLong("id")}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }
      Text("تیک تأیید", style = MaterialTheme.typography.titleMedium)
      BadgePicker(badge) { badge = it }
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
          Switch(show, { show = it }, colors = signalSwitchColors())
          Text("نمایش در اکسپلور")
        }
      }
      if (show && c.text("visibility") != "public")
        Text(
          "این گفتگو عمومی نیست؛ برای نمایش در اکسپلور اول باید عمومی شود.",
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodySmall,
        )
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
          onClick = { confirmSave = true },
          shape = RoundedCornerShape(24.dp),
          colors = signalButtonColors(),
          modifier = Modifier.weight(1f).height(52.dp),
        ) {
          Text("ذخیره")
        }
        OutlinedButton(
          onClick = { selected = null },
          shape = RoundedCornerShape(24.dp),
          modifier = Modifier.weight(1f).height(52.dp),
        ) {
          Text("بازگشت به جستجو")
        }
      }
    }
  }
  if (confirmSave && selected != null)
    ConfirmDialog(
      title = "ذخیره تنظیمات اکسپلور؟",
      text = "نمایش در اکسپلور و تیک «${selected!!.text("title")}» تغییر می‌کند.",
      confirmLabel = "ذخیره",
      danger = false,
      onDismiss = { confirmSave = false },
    ) {
      val target = selected!!.optLong("id")
      vm.launch {
        vm.api.call(
          "PATCH",
          "/admin/conversations/$target",
          obj("explore" to show, "badge" to badge),
        )
        vm.error = "تنظیمات اکسپلور با موفقیت ذخیره شد ✓"
        selected = null
        search()
      }
    }
}


@Composable
fun ForcedChannelSettings(vm: MessengerViewModel) {
  var current by remember { mutableStateOf<JSONObject?>(null) }
  var query by remember { mutableStateOf("") }
  var results by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  fun load() {
    vm.launch {
      val r = vm.api.json("GET", "/admin/forced-channel")
      current = r.optJSONObject("conversation")
    }
  }
  LaunchedEffect(Unit) { load() }
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("عضویت اجباری کانال", style = MaterialTheme.typography.titleLarge)
    Text(
      if (current != null)
        "کانال فعلی: ${current!!.text("title")} · @${current!!.text("slug")} — کاربران تازه بعد از ثبت‌نام خودکار عضو می‌شوند."
      else "کانالی تعیین نشده است؛ کاربران تازه خودکار عضو کانالی نمی‌شوند.",
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Box(Modifier.weight(1f)) { Field(query, { query = it }, "جستجوی کانال؛ عنوان، آیدی یا شناسه") }
      Button(
        onClick = {
          vm.launch {
            results =
              vm.api
                .list("/admin/conversations?q=${android.net.Uri.encode(query.trim())}")
                .filter { it.text("kind") == "channel" }
          }
        },
        colors = signalButtonColors(),
      ) { Text("جستجو") }
    }
    results.forEach { c ->
      ListItem(
        headlineContent = { Text(c.text("title")) },
        supportingContent = { Text("کانال · @${c.text("slug")} · شناسه ${c.optLong("id")}") },
        trailingContent = {
          TextButton(
            onClick = {
              vm.launch {
                vm.api.call("PUT", "/admin/forced-channel", obj("conversation_id" to c.optLong("id")))
                vm.error = "کانال عضویت اجباری با موفقیت تعیین شد ✓"
                results = emptyList()
                load()
              }
            }
          ) { Text("تعیین") }
        },
      )
    }
    if (current != null)
      OutlinedButton(
        onClick = {
          vm.launch {
            vm.api.call("PUT", "/admin/forced-channel", obj("conversation_id" to 0))
            vm.error = "عضویت اجباری کانال برداشته شد ✓"
            load()
          }
        }
      ) { Text("برداشتن عضویت اجباری") }
  }
}


@Composable
fun StorageSettings(vm: MessengerViewModel) {
  var type by remember { mutableStateOf("local") }
  var host by remember { mutableStateOf("") }
  var port by remember { mutableStateOf("21") }
  var username by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  var directory by remember { mutableStateOf("") }
  var useTls by remember { mutableStateOf(false) }
  var endpoint by remember { mutableStateOf("https://s3.amazonaws.com") }
  var region by remember { mutableStateOf("us-east-1") }
  var bucket by remember { mutableStateOf("") }
  var accessKey by remember { mutableStateOf("") }
  var secretKey by remember { mutableStateOf("") }
  var prefix by remember { mutableStateOf("") }
  var pathStyle by remember { mutableStateOf(false) }
  var secretSet by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    vm.launch {
      val d = vm.api.json("GET", "/admin/storage")
      type = d.text("type").ifBlank { "local" }
      host = d.text("host"); port = d.optInt("port", 21).toString()
      username = d.text("username"); directory = d.text("directory")
      useTls = d.optBoolean("use_tls")
      endpoint = d.text("endpoint").ifBlank { "https://s3.amazonaws.com" }
      region = d.text("region").ifBlank { "us-east-1" }
      bucket = d.text("bucket"); accessKey = d.text("access_key")
      prefix = d.text("prefix"); pathStyle = d.optBoolean("path_style")
      secretSet = d.optBoolean("password_set") || d.optBoolean("secret_key_set")
    }
  }
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("ذخیره‌سازی فایل‌ها", style = MaterialTheme.typography.titleLarge)
    Text(
      "فقط فایل‌های جدید روی بک‌اند انتخابی ذخیره می‌شوند؛ فایل‌های قبلی از جای قبلی خوانده می‌شوند. رمزها رمزگذاری‌شده روی سرور نگه داشته می‌شوند و نمایش داده نمی‌شوند.",
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      listOf("local" to "سرور مجازی (VPS)", "ftp" to "FTP", "s3" to "S3").forEach { (k, title) ->
        FilterChip(type == k, { type = k }, label = { Text(title) }, colors = signalChipColors())
      }
    }
    if (type == "ftp") {
      Field(host, { host = it }, "هاست FTP")
      Field(port, { port = it }, "پورت")
      Field(username, { username = it }, "نام کاربری FTP")
      OutlinedTextField(
        password, { password = it },
        label = { Text(if (secretSet) "رمز FTP؛ خالی = بدون تغییر" else "رمز FTP") },
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
      )
      Field(directory, { directory = it }, "پوشه روی FTP؛ اختیاری")
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Switch(useTls, { useTls = it }, colors = signalSwitchColors())
        Text("FTPS (TLS صریح)")
      }
    }
    if (type == "s3") {
      Field(endpoint, { endpoint = it }, "Endpoint ‏S3")
      Field(region, { region = it }, "Region")
      Field(bucket, { bucket = it }, "Bucket")
      Field(accessKey, { accessKey = it }, "Access Key")
      OutlinedTextField(
        secretKey, { secretKey = it },
        label = { Text(if (secretSet) "Secret Key؛ خالی = بدون تغییر" else "Secret Key") },
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
      )
      Field(prefix, { prefix = it }, "Prefix؛ اختیاری")
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Switch(pathStyle, { pathStyle = it }, colors = signalSwitchColors())
        Text("Path-style (سازگار با MinIO و مشابه)")
      }
    }
    Button(
      onClick = {
        vm.launch {
          vm.api.call(
            "PUT", "/admin/storage",
            obj(
              "type" to type, "host" to host, "port" to (port.toIntOrNull() ?: 21),
              "username" to username, "password" to password, "directory" to directory,
              "use_tls" to useTls, "endpoint" to endpoint, "region" to region,
              "bucket" to bucket, "access_key" to accessKey, "secret_key" to secretKey,
              "prefix" to prefix, "path_style" to pathStyle,
            ),
          )
          password = ""; secretKey = ""
          vm.error = "ذخیره‌سازی با موفقیت آزمایش و ذخیره شد ✓"
        }
      },
      colors = signalButtonColors(),
    ) { Text("آزمایش اتصال و ذخیره") }
  }
}


@Composable
fun AdminReports(vm: MessengerViewModel) {
  var reports by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var end by remember { mutableStateOf(false) }
  var loading by remember { mutableStateOf(false) }
  var confirmAll by remember { mutableStateOf<String?>(null) }
  var confirmDelete by remember { mutableStateOf<JSONObject?>(null) }
  var confirmClear by remember { mutableStateOf(false) }
  fun load(reset: Boolean = false) {
    if (loading || (end && !reset)) return
    loading = true
    vm.launch {
      try {
        val before = if (reset) 0 else reports.lastOrNull()?.optLong("id") ?: 0
        val page = vm.api.list("/admin/reports?limit=30" + if (before > 0) "&before=$before" else "")
        reports = if (reset) page else reports + page
        end = page.size < 30
      } finally {
        loading = false
      }
    }
  }
  LaunchedEffect(Unit) { load(true) }
  val pending = reports.filter { !it.optBoolean("closed") }
  Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text("گزارش‌های در انتظار: ${pending.size}", style = MaterialTheme.typography.titleMedium)
    Text(
      "تأیید گزارش یعنی اقدام: پیام گزارش‌شده حذف و کاربر گزارش‌شده مسدود می‌شود. رد یعنی بدون اقدام بسته می‌شود.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(onClick = { confirmAll = "approved" }, enabled = pending.isNotEmpty(), colors = signalButtonColors()) {
        Text("تأیید همه")
      }
      OutlinedButton(onClick = { confirmAll = "rejected" }, enabled = pending.isNotEmpty()) { Text("رد همه") }
      OutlinedButton(
        onClick = { confirmClear = true },
        enabled = reports.isNotEmpty(),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
      ) { Text("پاکسازی همه") }
    }
    val state = rememberLazyListState()
    LaunchedEffect(state) {
      snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
        .collect { if (it >= reports.size - 5) load() }
    }
    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(8.dp)) {
      items(reports) { rep ->
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
              (if (rep.text("target_type") == "message") "پیام" else "کاربر") + " #${rep.optLong("target_id")}",
              style = MaterialTheme.typography.titleSmall,
            )
            Text(rep.text("reason"), style = MaterialTheme.typography.bodyMedium)
            Text(
              when {
                rep.text("status") == "approved" -> "تأیید شده ✓"
                rep.text("status") == "rejected" -> "رد شده"
                rep.optBoolean("closed") -> "بسته شده"
                else -> "در انتظار بررسی"
              },
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (!rep.optBoolean("closed")) {
                Button(
                  onClick = {
                    vm.launch {
                      vm.api.call("PATCH", "/admin/reports/${rep.optLong("id")}", obj("status" to "approved"))
                      vm.error = "گزارش تأیید شد ✓"
                      load(true)
                    }
                  },
                  colors = signalButtonColors(),
                ) { Text("تأیید") }
                OutlinedButton(
                  onClick = {
                    vm.launch {
                      vm.api.call("PATCH", "/admin/reports/${rep.optLong("id")}", obj("status" to "rejected"))
                      vm.error = "گزارش رد شد ✓"
                      load(true)
                    }
                  },
                ) { Text("رد") }
              }
              OutlinedButton(
                onClick = { confirmDelete = rep },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
              ) { Text("حذف گزارش") }
            }
          }
        }
      }
    }
  }
  confirmAll?.let { status ->
    ConfirmDialog(
      title = if (status == "approved") "تأیید همهٔ گزارش‌ها؟" else "رد همهٔ گزارش‌ها؟",
      text =
        if (status == "approved")
          "همهٔ گزارش‌های در انتظار تأیید می‌شوند؛ پیام‌های گزارش‌شده حذف و کاربران گزارش‌شده مسدود می‌شوند."
        else "همهٔ گزارش‌های در انتظار بدون اقدام بسته می‌شوند.",
      confirmLabel = if (status == "approved") "تأیید همه" else "رد همه",
      onDismiss = { confirmAll = null },
    ) {
      vm.launch {
        vm.api.call("PATCH", "/admin/reports", obj("status" to status, "all" to true))
        vm.error = if (status == "approved") "همهٔ گزارش‌ها تأیید شدند ✓" else "همهٔ گزارش‌ها رد شدند ✓"
        load(true)
      }
    }
  }
  confirmDelete?.let { rep ->
    ConfirmDialog(
      title = "حذف این گزارش؟",
      text = "این گزارش برای همیشه حذف می‌شود؛ روی پیام یا کاربر گزارش‌شده اقدامی انجام نمی‌شود.",
      confirmLabel = "حذف گزارش",
      onDismiss = { confirmDelete = null },
    ) {
      vm.launch {
        vm.api.call("DELETE", "/admin/reports/${rep.optLong("id")}")
        vm.error = "گزارش حذف شد ✓"
        load(true)
      }
    }
  }
  if (confirmClear)
    ConfirmDialog(
      title = "پاکسازی همهٔ گزارش‌ها؟",
      text = "همهٔ گزارش‌ها (در انتظار و بسته‌شده) برای همیشه حذف می‌شوند؛ روی پیام‌ها و کاربران گزارش‌شده اقدامی انجام نمی‌شود.",
      confirmLabel = "پاکسازی همه",
      onDismiss = { confirmClear = false },
    ) {
      vm.launch {
        vm.api.call("DELETE", "/admin/reports")
        vm.error = "همهٔ گزارش‌ها پاک‌سازی شدند ✓"
        load(true)
      }
    }
}
