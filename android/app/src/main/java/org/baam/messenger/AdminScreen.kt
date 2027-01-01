package org.baam.messenger

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
        "reports" to "گزارش‌ها",
        "explore" to "اکسپلور",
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
        "reports" -> AdminReports(vm)
        "explore" -> AdminExplore(vm)
      }
    }
  }
}

@Composable
fun AdminUsers(vm: MessengerViewModel) {
  var users by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var q by remember { mutableStateOf("") }
  var selected by remember { mutableStateOf<JSONObject?>(null) }
  fun load(more: Boolean = false) {
    vm.launch {
      val before = if (more && users.isNotEmpty()) "&before=${users.lastOrNull()?.optLong("id") ?: 0}" else ""
      val next = vm.api.list("/admin/users?q=${android.net.Uri.encode(q)}$before")
      users = if (more) (users + next).distinctBy { it.optLong("id") } else next
    }
  }
  LaunchedEffect(Unit) { load() }
  Column(Modifier.padding(16.dp)) {
    Field(q, { q = it }, "نام، آیدی یا ایمیل")
    TextButton(onClick = { load() }) { Text("جستجو") }
    LazyColumn {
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
      item { TextButton(onClick = { load(true) }) { Text("کاربران بیشتر") } }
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
        FilterChip(value == key, { onValue(key) }, label = { Text(title) }, colors = signalChipColors())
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
        onSaved()
      }
    }
}

@Composable
fun AdminRoles(vm: MessengerViewModel) {
  var roles by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var options by remember { mutableStateOf<List<String>>(emptyList()) }
  var selected by remember { mutableStateOf<JSONObject?>(null) }
  fun load(more: Boolean = false) {
    vm.launch {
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
    LazyColumn {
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
      item { TextButton(onClick = { load(true) }) { Text("بیشتر") } }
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
    "admin.reports" to "رسیدگی به گزارش‌ها",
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
        listOf("text", "caption", "image", "video", "voice", "music", "document", "avatar")
          .forEach { k ->
            Field(
              limits.text(k),
              { s ->
                limits =
                  JSONObject(limits.toString()).apply { if (s.isBlank()) remove(k) else put(k, s) }
              },
              if (k == "text") "طول متن" else if (k == "caption") "طول کپشن" else k,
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
fun AdminReports(vm: MessengerViewModel) {
  var reports by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var confirmReport by remember { mutableStateOf<JSONObject?>(null) }
  fun load(more: Boolean = false) {
    vm.launch {
      val next =
        vm.api.list(
          "/admin/reports" +
            if (more && reports.isNotEmpty()) "?before=${reports.lastOrNull()?.optLong("id") ?: 0}" else ""
        )
      reports = if (more) reports + next else next
    }
  }
  LaunchedEffect(Unit) { load() }
  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    items(reports, key = { it.optLong("id") }) { r ->
      ElevatedCard {
        Column(Modifier.padding(16.dp)) {
          Text("${r.text("target_type")} #${r.optLong("target_id")}")
          Text(r.text("reason"))
          TextButton(onClick = { confirmReport = r }) {
            Text(if (r.optBoolean("closed")) "بازکردن دوباره" else "رسیدگی شد")
          }
        }
      }
    }
    item { TextButton(onClick = { load(true) }) { Text("بیشتر") } }
  }
  confirmReport?.let { r ->
    ConfirmDialog(
      title = if (r.optBoolean("closed")) "باز کردن دوبارهٔ گزارش؟" else "بستن گزارش؟",
      text =
        if (r.optBoolean("closed")) "این گزارش دوباره در فهرست رسیدگی قرار می‌گیرد."
        else "این گزارش رسیدگی‌شده علامت می‌خورد.",
      confirmLabel = if (r.optBoolean("closed")) "باز کردن" else "رسیدگی شد",
      danger = false,
      onDismiss = { confirmReport = null },
    ) {
      vm.launch {
        vm.api.call(
          "PATCH",
          "/admin/reports/${r.optLong("id")}",
          obj("closed" to !r.optBoolean("closed")),
        )
        load()
      }
    }
  }
}

@Composable
fun AdminExplore(vm: MessengerViewModel) {
  var confirmSave by remember { mutableStateOf(false) }
  var id by remember { mutableStateOf("") }
  var badge by remember { mutableStateOf("") }
  var show by remember { mutableStateOf(true) }
  Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Field(id, { id = it }, "شناسه عددی گروه یا کانال")
    BadgePicker(badge) { badge = it }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Switch(show, { show = it }, colors = signalSwitchColors())
      Text("نمایش در اکسپلور")
    }
    Button(onClick = { confirmSave = true }, colors = signalButtonColors()) {
      Text("ذخیره")
    }
  }
  if (confirmSave)
    ConfirmDialog(
      title = "ذخیره تنظیمات اکسپلور؟",
      text = "نمایش در اکسپلور و تیک این گروه یا کانال تغییر می‌کند.",
      confirmLabel = "ذخیره",
      danger = false,
      onDismiss = { confirmSave = false },
    ) {
      vm.launch {
          val target = id.toLongOrNull() ?: error("شناسه نامعتبر")
          vm.api.call(
            "PATCH",
            "/admin/conversations/$target",
            obj("explore" to show, "badge" to badge),
          )
      }
    }
}
