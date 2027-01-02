package org.baam.messenger

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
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
        "forced" to "عضویت اجباری",
        "retention" to "پاک‌سازی",
        "explore" to "اکسپلور",
        "reports" to "گزارش‌ها",
      )
      .filter {
        permissions.optBoolean("*") ||
          permissions.optBoolean("admin.${it.first}") ||
          // Forced membership used to live under settings; keep it visible
          // for admins who only have that permission.
          (it.first == "forced" && permissions.optBoolean("admin.settings"))
      }
  val icons =
    mapOf(
      "users" to "👥", "roles" to "🛡️", "settings" to "🎛️", "forced" to "🔒",
      "retention" to "🧹", "explore" to "🧭", "reports" to "🚩",
    )
  Column(Modifier.fillMaxSize()) {
    Surface(
      shape = RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp),
      shadowElevation = 6.dp,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Column(
        Modifier.background(
            Brush.linearGradient(listOf(SignalBlue, Color(0xFF123B73), Color(0xFF5E35B1)))
          )
          .padding(horizontal = 18.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            Text("پنل مدیریت", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
            Text("مدیریت کاربران، نقش‌ها، محدودیت‌ها و گزارش‌ها", color = Color.White.copy(alpha = 0.82f), style = MaterialTheme.typography.bodyMedium)
          }
          FilledIconButton(
            onClick = onBack,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.White.copy(alpha = 0.18f), contentColor = Color.White),
          ) { Text("←", style = MaterialTheme.typography.titleLarge) }
        }
      }
    }
    Spacer(Modifier.height(12.dp))
    Row(
      Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      sections.forEachIndexed { i, p ->
        FilterChip(
          tab == i,
          { tab = i },
          label = { Text("${icons[p.first].orEmpty()} ${p.second}", fontWeight = if (tab == i) FontWeight.Bold else FontWeight.Normal) },
          colors = signalChipColors(),
          shape = RoundedCornerShape(999.dp),
        )
      }
    }
    Spacer(Modifier.height(6.dp))
    Box(Modifier.weight(1f)) {
      when (sections.getOrNull(tab)?.first) {
        "users" -> AdminUsers(vm)
        "roles" -> AdminRoles(vm)
        "settings" -> AdminSettings(vm)
        "forced" -> AdminForcedMembership(vm)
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
  LaunchedEffect(q) { kotlinx.coroutines.delay(350); load() }
  Column(Modifier.padding(16.dp)) {
    Field(q, { q = it }, "جستجو با نام نمایشی، آیدی یا ایمیل")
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
              "@${u.text("username")} · ${u.text("email")} · نقش ${u.optLong("role_id")}" +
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
  val usernameAvailability =
    rememberAvailability(vm, "user", username, current = user.text("username"))
  val usernameError =
    if (!isValidUsernameId(username)) UsernameIdErrorFa else usernameAvailability.error
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("کاربر #${user.optLong("id")}") },
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Field(name, { name = it }, "نام")
        Field(username, { username = it }, "آیدی", error = usernameError)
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
      TextButton(
        onClick = {
          if (usernameError == null && !usernameAvailability.checking)
            confirmSave = true
        },
        enabled = usernameError == null && !usernameAvailability.checking,
      ) { Text("ذخیره") }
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
                "username" to normalizeUsernameId(username),
                "email" to email,
                "role_id" to r,
                "badge" to badge,
                "banned" to banned,
              )
            if (password.isNotBlank()) body.put("password", password)
            vm.api.call("PATCH", "/admin/users/${user.optLong("id")}", body)
            vm.showToast("کاربر با موفقیت ویرایش شد ✓")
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
        vm.showToast("کاربر حذف شد ✓")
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
            vm.showToast("نقش با موفقیت ذخیره شد ✓")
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
          vm.showToast("نقش حذف شد ✓")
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
          vm.showToast("تنظیمات با موفقیت ذخیره شد ✓")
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
  var exempt by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var exemptEnd by remember { mutableStateOf(false) }
  var query by remember { mutableStateOf("") }
  var results by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  fun loadExempt(more: Boolean = false) {
    if (more && exemptEnd) return
    vm.launch {
      val before =
        if (more && exempt.isNotEmpty()) "?before=${exempt.last().optLong("id")}" else ""
      val next = vm.api.list("/admin/cleanup-exempt$before")
      exempt = if (more) (exempt + next).distinctBy { it.optLong("id") } else next
      if (next.size < 30) exemptEnd = true
    }
  }
  fun search() {
    vm.launch {
      results = vm.api.list("/admin/conversations?q=${android.net.Uri.encode(query.trim())}")
    }
  }
  fun setExempt(c: JSONObject, value: Boolean) {
    vm.launch {
      vm.api.call(
        "PATCH",
        "/admin/conversations/${c.optLong("id")}",
        obj("cleanup_exempt" to value),
      )
      vm.showToast(
        if (value) "«${c.text("title")}» از پاک‌سازی معاف شد ✓"
        else "معافیت «${c.text("title")}» برداشته شد ✓")
      exemptEnd = false
      loadExempt()
      if (results.isNotEmpty()) search()
    }
  }
  LaunchedEffect(Unit) { loadExempt() }
  LazyColumn(
    Modifier.fillMaxSize().padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    item { Text("پاک‌سازی قدیمی‌ها", style = MaterialTheme.typography.titleLarge) }
    item { Field(days, { days = it }, "قدیمی‌تر از چند روز؟ ۳، ۷، ۱۰، ۲۰…") }
    item { ModePicker(mode) { mode = it } }
    item {
      Text(
        "عکس پروفایل کاربران و عکس گروه‌ها و کانال‌ها همیشه از پاک‌سازی فایل‌ها مستثناست. " +
          "گروه‌ها و کانال‌های معاف زیر هم پیام و فایلشان حذف نمی‌شود."
      )
    }
    item {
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
        },
      ) {
        Text("پیش‌نمایش حذف")
      }
    }
    item { Text("معاف از پاک‌سازی", style = MaterialTheme.typography.titleMedium) }
    item {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f)) { Field(query, { query = it }, "جستجوی گروه یا کانال برای افزودن") }
        Button(
          onClick = { search() },
          shape = RoundedCornerShape(20.dp),
          colors = signalButtonColors(),
          modifier = Modifier.height(52.dp),
        ) {
          Text("جستجو")
        }
      }
    }
    items(results, key = { "search-${it.optLong("id")}" }) { c ->
      val isExempt = c.optBoolean("cleanup_exempt")
      Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          Modifier.padding(14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Avatar(vm, c.text("title"), c.optLong("avatar_id"), 46)
          Column(Modifier.weight(1f)) {
            Text(c.text("title"), style = MaterialTheme.typography.titleMedium)
            Text(
              (if (c.text("kind") == "channel") "کانال" else "گروه") + " · @${c.text("slug")}",
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              style = MaterialTheme.typography.bodySmall,
            )
          }
          Switch(isExempt, { setExempt(c, it) }, colors = signalSwitchColors())
        }
      }
    }
    if (exempt.isEmpty()) {
      item {
        Text(
          "هنوز گروه یا کانالی معاف نشده است.",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    items(exempt, key = { "exempt-${it.optLong("id")}" }) { c ->
      Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          Modifier.padding(14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Avatar(vm, c.text("title"), c.optLong("avatar_id"), 46)
          Column(Modifier.weight(1f)) {
            Text(c.text("title"), style = MaterialTheme.typography.titleMedium)
            Text(
              (if (c.text("kind") == "channel") "کانال" else "گروه") +
                " · @${c.text("slug")} · معاف از پاک‌سازی",
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              style = MaterialTheme.typography.bodySmall,
            )
          }
          TextButton(onClick = { setExempt(c, false) }) { Text("حذف معافیت") }
        }
      }
    }
    if (!exemptEnd && exempt.isNotEmpty()) {
      item {
        OutlinedButton(onClick = { loadExempt(true) }, modifier = Modifier.fillMaxWidth()) {
          Text("نمایش بیشتر")
        }
      }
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
        vm.showToast("پاک‌سازی با موفقیت انجام شد ✓")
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
  var cleanupExempt by remember { mutableStateOf(false) }
  var confirmSave by remember { mutableStateOf(false) }
  fun search() {
    vm.launch {
      results =
        vm.api.list("/admin/conversations?q=${android.net.Uri.encode(query.trim())}")
    }
  }
  LaunchedEffect(Unit) { search() }
  Column(
    Modifier.fillMaxSize()
      .then(if (selected != null) Modifier.verticalScroll(rememberScrollState()) else Modifier)
      .padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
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
                cleanupExempt = c.optBoolean("cleanup_exempt")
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
                    (if (c.optBoolean("explore")) " · در اکسپلور" else "") +
                    if (c.optBoolean("cleanup_exempt")) " · معاف از پاک‌سازی" else "",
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
      if (c.text("kind") == "channel")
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
            Switch(cleanupExempt, { cleanupExempt = it }, colors = signalSwitchColors())
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text("معاف از پاک‌سازی")
              Text(
                "پیام‌ها و فایل‌های این کانال در پاک‌سازی قدیمی‌ها حذف نمی‌شوند.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
              )
            }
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
          Text("ذخیره تنظیمات")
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
      text =
        "نمایش در اکسپلور، تیک و معافیت از پاک‌سازی «${selected!!.text("title")}» تغییر می‌کند.",
      confirmLabel = "ذخیره",
      danger = false,
      onDismiss = { confirmSave = false },
    ) {
      val target = selected!!.optLong("id")
      vm.launch {
        val payload = obj("explore" to show, "badge" to badge)
        // Cleanup exemption is per selected channel; groups don't send it.
        if (selected!!.text("kind") == "channel")
          payload.put("cleanup_exempt", cleanupExempt)
        vm.api.call("PATCH", "/admin/conversations/$target", payload)
        vm.showToast("تنظیمات اکسپلور با موفقیت ذخیره شد ✓")
        selected = null
        search()
      }
    }
}


fun isForcedConversation(c: JSONObject): Boolean =
  c.optBoolean("forced") ||
    c.optBoolean("forced_membership") ||
    c.optBoolean("is_forced") ||
    c.optBoolean("forced_member")

private fun withForcedFlag(c: JSONObject, forced: Boolean): JSONObject =
  JSONObject(c.toString())
    .put("forced", forced)
    .put("forced_membership", forced)
    .put("is_forced", forced)

/**
 * Forced membership for channels AND groups, in its own admin tab.
 *
 * API contract:
 *   GET /admin/conversations?kind=group|channel&q=&before=&limit=30
 *     -> [conversation, ...] with forced: Boolean (kind omitted = both).
 *        Cursor pagination by conversation id (`before`), page size 30.
 *   GET /admin/forced-memberships?before=&limit=
 *     -> [conversation, ...] currently forced (used to mark rows when a
 *        payload lacks the forced flag).
 *   POST /admin/forced-memberships {"conversation_id": id}
 *     -> apply forced membership (joins everyone, blocks leaving).
 *   DELETE /admin/forced-memberships/{conversation_id}
 *     -> cancel forced membership (nobody is kicked).
 * Conversation payloads carry forced / forced_membership so clients can
 * hide "leave" for forced chats. Legacy fallbacks (older server):
 * PUT /admin/forced-channel for channels, PATCH /admin/conversations/{id}
 * {"forced": ...} for groups.
 */
@Composable
fun AdminForcedMembership(vm: MessengerViewModel) {
  var kind by remember { mutableStateOf("all") }
  var query by remember { mutableStateOf("") }
  var items by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var end by remember { mutableStateOf(false) }
  var loading by remember { mutableStateOf(false) }
  var cursor by remember { mutableLongStateOf(0L) }
  var generation by remember { mutableIntStateOf(0) }
  var toggling by remember { mutableStateOf<Set<Long>>(emptySet()) }
  var forcedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

  fun parseList(raw: String): List<JSONObject> {
    val trimmed = raw.trim()
    if (trimmed.startsWith("[")) return org.json.JSONArray(trimmed).objects()
    val obj = JSONObject(trimmed)
    return (obj.optJSONArray("items") ?: obj.optJSONArray("conversations") ?: org.json.JSONArray())
      .objects()
  }

  fun load(reset: Boolean = false) {
    if (loading && !reset) return
    if (!reset && end) return
    if (reset) {
      end = false
      cursor = 0L
      generation++
    }
    val gen = generation
    val kindArg = kind
    val queryArg = query.trim()
    loading = true
    vm.launch {
      try {
        val before = if (reset) 0L else cursor
        if (reset) {
          // Mark rows from the forced list too, in case a payload lacks
          // the forced flag (older server).
          forcedIds =
            runCatching {
                val ids = mutableSetOf<Long>()
                var forcedBefore = 0L
                repeat(10) {
                  val forcedPage =
                    parseList(
                      vm.api.call(
                        "GET",
                        "/admin/forced-memberships?limit=100" +
                          if (forcedBefore > 0) "&before=$forcedBefore" else "",
                      )
                    )
                  if (forcedPage.isEmpty()) return@repeat
                  forcedPage.forEach { ids.add(it.optLong("id")) }
                  forcedBefore = forcedPage.last().optLong("id")
                  if (forcedPage.size < 100) return@runCatching ids
                }
                ids
              }
              .recoverCatching {
                val legacy =
                  vm.api.json("GET", "/admin/forced-channel")
                    .optJSONObject("conversation")?.optLong("id") ?: 0L
                if (legacy > 0) setOf(legacy) else emptySet()
              }
              .getOrDefault(emptySet())
        }
        val page =
          vm.api
            .list(
              "/admin/conversations?limit=30&q=${android.net.Uri.encode(queryArg)}" +
                (if (kindArg != "all") "&kind=$kindArg" else "") +
                if (before > 0) "&before=$before" else ""
            )
            .map { c ->
              if (c.optLong("id") in forcedIds) withForcedFlag(c, true) else c
            }
        if (gen != generation) return@launch
        if (page.isNotEmpty()) cursor = page.last().optLong("id")
        val visible =
          page.filter {
            (it.text("kind") == "channel" || it.text("kind") == "group") &&
              (kindArg == "all" || it.text("kind") == kindArg)
          }
        val merged =
          if (reset) visible else (items + visible).distinctBy { it.optLong("id") }
        if (page.size < 30 || (!reset && merged.size == items.size)) end = true
        items = merged
      } finally {
        if (gen == generation) loading = false
      }
    }
  }

  LaunchedEffect(kind, query) {
    kotlinx.coroutines.delay(if (query.isEmpty()) 0 else 400)
    load(reset = true)
  }

  fun toggle(c: JSONObject, forced: Boolean) {
    val cid = c.optLong("id")
    if (cid <= 0 || cid in toggling) return
    toggling = toggling + cid
    // Optimistic toggle; rolled back if the server rejects it.
    forcedIds = if (forced) forcedIds + cid else forcedIds - cid
    items = items.map { if (it.optLong("id") == cid) withForcedFlag(it, forced) else it }
    vm.launch {
      try {
        try {
          if (forced) {
            vm.api.call(
              "POST",
              "/admin/forced-memberships",
              obj("conversation_id" to cid),
            )
          } else {
            vm.api.call("DELETE", "/admin/forced-memberships/$cid")
          }
        } catch (e: Throwable) {
          if (!vm.isNotFound(e)) throw e
          if (c.text("kind") == "channel") {
            vm.api.call(
              "PUT",
              "/admin/forced-channel",
              obj("conversation_id" to if (forced) cid else 0L),
            )
          } else {
            vm.api.call("PATCH", "/admin/conversations/$cid", obj("forced" to forced))
          }
        }
        vm.showToast(
          if (forced) "عضویت اجباری «${c.text("title")}» فعال شد ✓"
          else "عضویت اجباری «${c.text("title")}» برداشته شد ✓")
        vm.refreshLists()
      } catch (e: Throwable) {
        forcedIds = if (forced) forcedIds - cid else forcedIds + cid
        items =
          items.map { if (it.optLong("id") == cid) withForcedFlag(it, !forced) else it }
        throw e
      } finally {
        toggling = toggling - cid
      }
    }
  }

  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text("عضویت اجباری", style = MaterialTheme.typography.titleLarge)
    Text(
      "کانال یا گروهی که فعال باشد، کاربران تازه خودکار عضوش می‌شوند و هیچ‌کس نمی‌تواند از آن خارج شود. با سوییچ هر ردیف، عضویت اجباری را اعمال یا لغو کن.",
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      style = MaterialTheme.typography.bodyMedium,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      listOf("all" to "همه", "channel" to "کانال‌ها", "group" to "گروه‌ها").forEach { (k, label) ->
        FilterChip(
          selected = kind == k,
          onClick = { kind = k },
          label = { Text(label) },
          colors = signalChipColors(),
        )
      }
    }
    Field(query, { query = it }, "جستجو؛ عنوان، آیدی یا شناسه")
    val forcedCount = items.count { isForcedConversation(it) }
    if (forcedCount > 0)
      Text(
        "$forcedCount مورد در این فهرست عضویت اجباری دارد 🔒",
        color = SignalBlue,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
      )
    val state = rememberLazyListState()
    InfiniteScrollEffect(state, items.size) { load() }
    if (!loading && items.isEmpty())
      Text(
        "کانال یا گروهی پیدا نشد.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp),
      )
    LazyColumn(
      state = state,
      verticalArrangement = Arrangement.spacedBy(10.dp),
      contentPadding = PaddingValues(bottom = 24.dp),
    ) {
      items(items, key = { it.optLong("id") }) { c ->
        val forced = isForcedConversation(c)
        Surface(
          shape = RoundedCornerShape(24.dp),
          color = MaterialTheme.colorScheme.surfaceVariant,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Avatar(vm, c.text("title"), c.optLong("avatar_id"), 52)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c.text("title"), style = MaterialTheme.typography.titleMedium)
                Badge(c.text("badge"))
                if (forced) Text("🔒", style = MaterialTheme.typography.bodyMedium)
              }
              Text(
                (if (c.text("kind") == "channel") "کانال" else "گروه") +
                  " · @${c.text("slug")} · شناسه ${c.optLong("id")}" +
                  if (c.optLong("member_count") > 0) " · ${compactCount(c.optLong("member_count"))} عضو" else "",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
              )
              Text(
                if (forced) "عضویت اجباری فعال است" else "عضویت اجباری ندارد",
                color = if (forced) SignalBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (forced) FontWeight.Bold else FontWeight.Normal,
              )
            }
            Switch(
              checked = forced,
              onCheckedChange = { toggle(c, it) },
              enabled = c.optLong("id") !in toggling,
              colors = signalSwitchColors(),
            )
          }
        }
      }
    }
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
          vm.showToast("ذخیره‌سازی با موفقیت آزمایش و ذخیره شد ✓")
        }
      },
      colors = signalButtonColors(),
    ) { Text("آزمایش اتصال و ذخیره") }
  }
}


@Composable
fun AdminUserCard(vm: MessengerViewModel, title: String, user: JSONObject?) {
  if (user == null) return
  Surface(
    shape = RoundedCornerShape(22.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(title, style = MaterialTheme.typography.labelLarge, color = SignalBlue, fontWeight = FontWeight.Bold)
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Avatar(vm, user.text("name"), user.optLong("avatar_id"), 52)
        Column(Modifier.weight(1f)) {
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(user.text("name").ifBlank { "بدون نام" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Badge(user.text("badge"))
          }
          UsernameText(user.text("username"), color = MaterialTheme.colorScheme.onSurfaceVariant)
          if (user.text("email").isNotBlank())
            Text(user.text("email"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      if (user.text("bio").isNotBlank()) Text("بیو: ${user.text("bio")}", style = MaterialTheme.typography.bodyMedium)
      Text(
        "شناسه ${user.optLong("id")} · نقش ${user.optLong("role_id")}" +
          (if (user.optBoolean("banned")) " · مسدود" else "") +
          (if (user.text("created_at").isNotBlank()) " · عضویت ${user.text("created_at").take(10)}" else ""),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
fun AdminReportDetail(
  vm: MessengerViewModel,
  rep: JSONObject,
  onDismiss: () -> Unit,
  onAction: (String) -> Unit,
  onDelete: () -> Unit,
) {
  val detail = rep.optJSONObject("detail") ?: JSONObject()
  val message = detail.optJSONObject("message")
  val conversation = detail.optJSONObject("conversation")
  val targetUser = detail.optJSONObject("target_user") ?: message?.optJSONObject("sender")
  var viewing by remember { mutableStateOf<JSONObject?>(null) }
  var pendingDownload by remember { mutableStateOf<JSONObject?>(null) }
  val downloader =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
      val media = pendingDownload
      pendingDownload = null
      if (uri != null && media != null) vm.startDownload(media, uri)
    }
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    title = {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("جزئیات گزارش #${rep.optLong("id")}", fontWeight = FontWeight.ExtraBold)
        Text(
          "${reportCategoryLabel(rep.text("category"))} · ${rep.text("created_at").take(16).replace('T', ' ')}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    },
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (rep.text("reason").isNotBlank())
          Surface(shape = RoundedCornerShape(20.dp), color = SignalBlue.copy(alpha = 0.12f), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text("پیام گزارش‌دهنده", style = MaterialTheme.typography.labelLarge, color = SignalBlue, fontWeight = FontWeight.Bold)
              Text(rep.text("reason"), style = MaterialTheme.typography.bodyLarge)
            }
          }
        AdminUserCard(vm, "گزارش‌دهنده", rep.optJSONObject("reporter"))
        AdminUserCard(vm, "کاربر گزارش‌شده", targetUser)
        if (conversation != null)
          Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text("گفتگو", style = MaterialTheme.typography.labelLarge, color = SignalBlue, fontWeight = FontWeight.Bold)
              Text(
                conversation.text("title").ifBlank { "گفتگوی خصوصی" } +
                  " · " +
                  when (conversation.text("kind")) {
                    "channel" -> "کانال"
                    "group" -> "گروه"
                    else -> "خصوصی"
                  },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
              )
              val slug = conversation.text("slug")
              if (slug.isNotBlank()) UsernameText(slug, color = MaterialTheme.colorScheme.onSurfaceVariant)
              if (conversation.text("bio").isNotBlank()) Text(conversation.text("bio"))
              Text("شناسه گفتگو ${conversation.optLong("id")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        if (message != null) {
          Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
              Text("محتوای گزارش‌شده", style = MaterialTheme.typography.labelLarge, color = SignalBlue, fontWeight = FontWeight.Bold)
              Text(
                "پیام #${message.optLong("id")} · ${message.text("kind")} · ${message.text("created_at").take(16).replace('T', ' ')}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              if (message.text("body").isNotBlank())
                Text(message.text("body"), style = MaterialTheme.typography.bodyLarge)
              if (message.text("caption").isNotBlank())
                Text(message.text("caption"), style = MaterialTheme.typography.bodyMedium)
              message.optJSONObject("poll")?.let { poll ->
                Text("📊 ${poll.text("question")}", fontWeight = FontWeight.Bold)
                poll.optJSONArray("options")?.let { options ->
                  for (i in 0 until options.length()) Text("• ${options.optString(i)}")
                }
              }
              message.optJSONArray("media")?.objects()?.forEach { media ->
                val kind = media.text("kind")
                when (kind) {
                  "image" ->
                    AsyncImage(
                      ImageRequest.Builder(LocalContext.current)
                        .data(vm.api.mediaUrl(media.optLong("id")))
                        .addHeader("Authorization", "Bearer " + vm.api.store.token)
                        .build(),
                      contentDescription = media.text("name"),
                      contentScale = ContentScale.Crop,
                      modifier =
                        Modifier.fillMaxWidth()
                          .height(220.dp)
                          .clip(RoundedCornerShape(18.dp))
                          .clickable { viewing = media },
                    )
                  "video", "voice", "music" -> InlinePlayer(vm, media)
                  else ->
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                      Row(
                        Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                      ) {
                        Text("📎", style = MaterialTheme.typography.headlineSmall)
                        Column(Modifier.weight(1f)) {
                          Text(media.text("name").ifBlank { "فایل" }, fontWeight = FontWeight.Bold, maxLines = 1)
                          Text(
                            "${media.text("mime")} · ${media.optLong("size") / 1024} KB",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                          )
                        }
                        TextButton(
                          onClick = {
                            pendingDownload = media
                            downloader.launch(media.text("name").ifBlank { "file" })
                          }
                        ) { Text("دانلود") }
                      }
                    }
                }
                if (media.text("name").isNotBlank() && kind != "document")
                  Text(media.text("name"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
              }
              if (message.text("body").isBlank() && message.text("caption").isBlank() &&
                (message.optJSONArray("media")?.length() ?: 0) == 0 && message.optJSONObject("poll") == null)
                Text("محتوای این پیام دیگر در دسترس نیست.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
      }
    },
    confirmButton = {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!rep.optBoolean("closed")) {
          Button(onClick = { onAction("approved") }, colors = signalButtonColors(), shape = RoundedCornerShape(18.dp)) { Text("تأیید") }
          OutlinedButton(onClick = { onAction("rejected") }, shape = RoundedCornerShape(18.dp)) { Text("رد") }
        }
        OutlinedButton(
          onClick = onDelete,
          shape = RoundedCornerShape(18.dp),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text("حذف") }
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )
  viewing?.let { media ->
    ImageViewerDialog(
      vm,
      media,
      onDownload = {
        pendingDownload = it
        downloader.launch(it.text("name").ifBlank { "image" })
      },
    ) { viewing = null }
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
  var selected by remember { mutableStateOf<JSONObject?>(null) }
  fun load(reset: Boolean = false) {
    if (loading || (end && !reset)) return
    loading = true
    vm.launch {
      try {
        val before = if (reset) 0 else reports.lastOrNull()?.optLong("id") ?: 0
        val page = vm.api.list("/admin/reports?limit=30" + if (before > 0) "&before=$before" else "")
        reports = if (reset) page else (reports + page).distinctBy { it.optLong("id") }
        end = page.size < 30
      } finally {
        loading = false
      }
    }
  }
  LaunchedEffect(Unit) { load(true) }
  val pending = reports.filter { !it.optBoolean("closed") }
  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Surface(shape = RoundedCornerShape(28.dp), shadowElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
      Row(
        Modifier.background(Brush.linearGradient(listOf(Color(0xFFFF7A59), Color(0xFFD81B60), Color(0xFF5E35B1))))
          .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Text("🚩", style = MaterialTheme.typography.displaySmall)
        Column(Modifier.weight(1f)) {
          Text("گزارش‌ها", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold)
          Text(
            "${pending.size} گزارش در انتظار بررسی · روی هر گزارش بزن تا محتوا و اطلاعات کاربر را ببینی",
            color = Color.White.copy(alpha = 0.88f),
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(onClick = { confirmAll = "approved" }, enabled = pending.isNotEmpty(), colors = signalButtonColors(), shape = RoundedCornerShape(18.dp)) {
        Text("تأیید همه")
      }
      OutlinedButton(onClick = { confirmAll = "rejected" }, enabled = pending.isNotEmpty(), shape = RoundedCornerShape(18.dp)) { Text("رد همه") }
      OutlinedButton(
        onClick = { confirmClear = true },
        enabled = reports.isNotEmpty(),
        shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
      ) { Text("پاکسازی همه") }
    }
    if (!loading && reports.isEmpty())
      Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
        Text("🎉 گزارشی وجود ندارد", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    val state = rememberLazyListState()
    LaunchedEffect(state) {
      snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
        .collect { if (it >= reports.size - 5) load() }
    }
    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
      items(reports, key = { it.optLong("id") }) { rep ->
        val detail = rep.optJSONObject("detail") ?: JSONObject()
        val targetUser = detail.optJSONObject("target_user")
        val reporter = rep.optJSONObject("reporter")
        val statusText =
          when {
            rep.text("status") == "approved" -> "تأیید شده ✓"
            rep.text("status") == "rejected" -> "رد شده"
            rep.optBoolean("closed") -> "بسته شده"
            else -> "در انتظار بررسی"
          }
        Surface(
          shape = RoundedCornerShape(26.dp),
          color = MaterialTheme.colorScheme.surfaceVariant,
          shadowElevation = 2.dp,
          modifier = Modifier.fillMaxWidth().clickable { selected = rep },
        ) {
          Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Surface(shape = RoundedCornerShape(999.dp), color = SignalBlue.copy(alpha = 0.14f)) {
                Text(
                  reportCategoryLabel(rep.text("category")),
                  color = SignalBlue,
                  style = MaterialTheme.typography.labelMedium,
                  fontWeight = FontWeight.Bold,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
              }
              Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (rep.optBoolean("closed")) MaterialTheme.colorScheme.surface else Color(0xFFFF9800).copy(alpha = 0.18f),
              ) {
                Text(
                  statusText,
                  color = if (rep.optBoolean("closed")) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFE65100),
                  style = MaterialTheme.typography.labelMedium,
                  modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
              }
              Spacer(Modifier.weight(1f))
              Text("#${rep.optLong("id")}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            Text(
              (if (rep.text("target_type") == "message") "💬 پیام" else if (rep.text("target_type") == "conversation") "👥 گفتگو" else "👤 کاربر") +
                " #${rep.optLong("target_id")}" +
                (targetUser?.text("name")?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
            )
            if (rep.text("reason").isNotBlank())
              Text(rep.text("reason"), style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            Text(
              "گزارش‌دهنده: ${reporter?.text("name").orEmpty().ifBlank { "نامشخص" }} · ${rep.text("created_at").take(16).replace('T', ' ')}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text("مشاهده محتوا و اطلاعات", color = SignalBlue, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
              Spacer(Modifier.weight(1f))
              Text("‹", color = SignalBlue, style = MaterialTheme.typography.headlineSmall)
            }
          }
        }
      }
    }
  }
  selected?.let { rep ->
    AdminReportDetail(
      vm,
      rep,
      onDismiss = { selected = null },
      onAction = { status ->
        vm.launch {
          vm.api.call("PATCH", "/admin/reports/${rep.optLong("id")}", obj("status" to status))
          vm.showToast(if (status == "approved") "گزارش تأیید شد ✓" else "گزارش رد شد ✓")
          selected = null
          load(true)
        }
      },
      onDelete = {
        selected = null
        confirmDelete = rep
      },
    )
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
        vm.showToast(if (status == "approved") "همهٔ گزارش‌ها تأیید شدند ✓" else "همهٔ گزارش‌ها رد شدند ✓")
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
        vm.showToast("گزارش حذف شد ✓")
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
        vm.showToast("همهٔ گزارش‌ها پاک‌سازی شدند ✓")
        load(true)
      }
    }
}
