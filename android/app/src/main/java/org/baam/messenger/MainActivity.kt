package org.baam.messenger

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import org.json.JSONObject

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent {
      BaamTheme {
        val vm: MessengerViewModel = viewModel()
        Root(vm)
      }
    }
  }
}

@Composable
fun BaamTheme(content: @Composable () -> Unit) {
  val dark = isSystemInDarkTheme()
  val family = FontFamily(Font(R.font.vazirmatn_regular))
  val base = Typography()
  val typography =
    Typography(
      displayLarge = base.displayLarge.copy(fontFamily = family),
      displayMedium = base.displayMedium.copy(fontFamily = family),
      displaySmall = base.displaySmall.copy(fontFamily = family),
      headlineLarge = base.headlineLarge.copy(fontFamily = family),
      headlineMedium = base.headlineMedium.copy(fontFamily = family),
      headlineSmall = base.headlineSmall.copy(fontFamily = family),
      titleLarge = base.titleLarge.copy(fontFamily = family),
      titleMedium = base.titleMedium.copy(fontFamily = family),
      titleSmall = base.titleSmall.copy(fontFamily = family),
      bodyLarge = base.bodyLarge.copy(fontFamily = family),
      bodyMedium = base.bodyMedium.copy(fontFamily = family),
      bodySmall = base.bodySmall.copy(fontFamily = family),
      labelLarge = base.labelLarge.copy(fontFamily = family),
      labelMedium = base.labelMedium.copy(fontFamily = family),
      labelSmall = base.labelSmall.copy(fontFamily = family),
    )
  val colors =
    if (dark)
      darkColorScheme(
        primary = Color(0xFFA6D6BC),
        secondary = Color(0xFFD8C5A3),
        surface = Color(0xFF101A16),
        background = Color(0xFF101A16),
      )
    else
      lightColorScheme(
        primary = Color(0xFF326A51),
        secondary = Color(0xFF736246),
        surface = Color(0xFFF9FBF7),
        background = Color(0xFFF9FBF7),
      )
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
  }
}

@Composable
fun Root(vm: MessengerViewModel) {
  val snackbar = remember { SnackbarHostState() }
  var admin by remember { mutableStateOf(false) }
  var info by remember { mutableStateOf(false) }
  LaunchedEffect(vm.error) {
    if (vm.error.isNotEmpty()) {
      val e = vm.error
      vm.error = ""
      snackbar.showSnackbar(e)
    }
  }
  val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
  LaunchedEffect(vm.me != null) {
    if (vm.me != null && Build.VERSION.SDK_INT >= 33)
      permission.launch(Manifest.permission.POST_NOTIFICATIONS)
  }
  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    containerColor = MaterialTheme.colorScheme.background,
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
      when {
        vm.me == null -> AuthScreen(vm)
        admin -> AdminScreen(vm, onBack = { admin = false })
        info && vm.selected != null -> ChatInfoScreen(vm, onBack = { info = false })
        vm.selected != null ->
          key(vm.selected!!.getLong("id")) {
            ChatScreen(vm, onBack = { vm.selected = null }, onInfo = { info = true })
          }
        else -> HomeScreen(vm, onAdmin = { admin = true })
      }
    }
  }
  BackHandler(enabled = admin || info || vm.selected != null) {
    when {
      admin -> admin = false
      info -> info = false
      else -> vm.selected = null
    }
  }
}

@Composable
fun AuthScreen(vm: MessengerViewModel) {
  var register by remember { mutableStateOf(false) }
  var email by remember { mutableStateOf("") }
  var password by remember { mutableStateOf("") }
  var name by remember { mutableStateOf("") }
  var username by remember { mutableStateOf("") }
  var server by remember { mutableStateOf(vm.api.store.server) }
  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(28.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Spacer(Modifier.height(36.dp))
    Text("بام", style = MaterialTheme.typography.displayMedium)
    Text(
      "گفتگو، نزدیک‌تر از همیشه",
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.primary,
    )
    Spacer(Modifier.height(24.dp))
    Field(server, { server = it }, "آدرس سرور HTTPS")
    Field(email, { email = it }, "ایمیل")
    OutlinedTextField(
      password,
      { password = it },
      label = { Text("رمز عبور؛ حداقل ۱۰ کاراکتر") },
      visualTransformation = PasswordVisualTransformation(),
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(18.dp),
      singleLine = true,
    )
    if (register) {
      Field(name, { name = it }, "نام یا لقب")
      Field(username, { username = it }, "آیدی انگلیسی؛ حداقل ۳ کاراکتر")
    }
    Button(
      onClick = {
        runCatching { vm.api.store.server = server }
          .onFailure { vm.error = it.message ?: "آدرس نادرست" }
          .onSuccess { vm.login(email, password, name, username, register) }
      },
      enabled = !vm.busy,
      modifier = Modifier.fillMaxWidth().height(54.dp),
    ) {
      Text(if (register) "ساخت حساب" else "ورود")
    }
    TextButton(onClick = { register = !register }) {
      Text(if (register) "حساب دارم؛ ورود" else "حساب جدید می‌سازم")
    }
  }
}

@Composable
fun Field(
  value: String,
  onValue: (String) -> Unit,
  label: String,
  modifier: Modifier = Modifier,
  singleLine: Boolean = true,
) {
  OutlinedTextField(
    value,
    onValue,
    label = { Text(label) },
    singleLine = singleLine,
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(18.dp),
  )
}

@Composable
fun Header(
  title: String,
  onBack: (() -> Unit)? = null,
  actions: @Composable RowScope.() -> Unit = {},
) {
  Row(
    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (onBack != null) TextButton(onClick = onBack) { Text("بازگشت") }
    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
    actions()
  }
}

@Composable
fun Badge(color: String) {
  val c =
    when (color) {
      "blue" -> Color(0xFF1768BF)
      "yellow" -> Color(0xFF916300)
      "pink" -> Color(0xFFB63F83)
      "red" -> Color(0xFFB3261E)
      else -> null
    }
  if (c != null)
    Surface(color = c, shape = CircleShape) {
      Text(
        "✓",
        color = Color.White,
        modifier = Modifier.padding(horizontal = 5.dp),
        style = MaterialTheme.typography.labelSmall,
      )
    }
}

@Composable
fun Avatar(vm: MessengerViewModel, name: String, id: Long = 0, size: Int = 52) {
  val context = LocalContext.current
  Surface(
    Modifier.size(size.dp),
    shape = CircleShape,
    color = MaterialTheme.colorScheme.secondaryContainer,
  ) {
    if (id > 0)
      AsyncImage(
        ImageRequest.Builder(context)
          .data(vm.api.mediaUrl(id))
          .addHeader("Authorization", "Bearer " + vm.api.store.token)
          .diskCachePolicy(CachePolicy.DISABLED)
          .memoryCachePolicy(CachePolicy.DISABLED)
          .build(),
        contentDescription = "تصویر $name",
        modifier = Modifier.fillMaxSize(),
        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
      )
    else
      Box(contentAlignment = Alignment.Center) {
        Text(name.take(1), style = MaterialTheme.typography.titleLarge)
      }
  }
}

@Composable
fun ChatTile(vm: MessengerViewModel, chat: JSONObject, onClick: () -> Unit) {
  ListItem(
    headlineContent = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(chat.text("title").ifBlank { "گفتگو" }, maxLines = 1)
        Badge(chat.text("badge"))
      }
    },
    supportingContent = {
      Text(
        if (chat.text("kind") == "channel") "کانال · ${chat.text("slug")}"
        else if (chat.text("kind") == "group") "گروه · ${chat.text("slug")}" else "گفتگوی خصوصی"
      )
    },
    leadingContent = { Avatar(vm, chat.text("title"), chat.optLong("avatar_id")) },
    modifier = Modifier.clickable(onClick = onClick),
  )
}

@Composable
fun HomeScreen(vm: MessengerViewModel, onAdmin: () -> Unit) {
  var tab by remember { mutableIntStateOf(0) }
  var create by remember { mutableStateOf(false) }
  var search by remember { mutableStateOf("") }
  Column(Modifier.fillMaxSize()) {
    Header("بام") {
      Text(if (vm.connected) "متصل" else "اتصال…", color = MaterialTheme.colorScheme.primary)
      TextButton(onClick = { create = true }) { Text("گفتگوی تازه") }
    }
    Box(Modifier.weight(1f)) {
      when (tab) {
        0 ->
          Column {
            Field(
              search,
              { search = it },
              "جستجوی گروه و کانال عمومی",
              Modifier.padding(horizontal = 16.dp),
            )
            if (search.isNotBlank()) TextButton(onClick = { vm.search(search) }) { Text("جستجو") }
            LazyColumn {
              if (search.isNotBlank()) {
                items(vm.searchResults, key = { "search-${it.optLong("id")}" }) { c ->
                  ChatTile(vm, c) { vm.join(c.text("slug")) }
                }
              } else {
                items(vm.invitations, key = { "invite-${it.optLong("id")}" }) { inv ->
                  ElevatedCard(Modifier.fillMaxWidth().padding(12.dp)) {
                    Column(Modifier.padding(16.dp)) {
                      Text("دعوت به گفتگو #${inv.optLong("conversation_id")}")
                      Row {
                        TextButton(onClick = { vm.answer(inv, true) }) { Text("پذیرش") }
                        TextButton(onClick = { vm.answer(inv, false) }) { Text("رد دعوت") }
                      }
                    }
                  }
                }
                items(vm.chats, key = { it.optLong("id") }) { c ->
                  ChatTile(vm, c) { vm.openChat(c) }
                }
                item { TextButton(onClick = { vm.loadMoreChats() }) { Text("گفتگوهای بیشتر") } }
              }
            }
          }
        1 -> StoriesScreen(vm)
        2 -> {
          LaunchedEffect(Unit) { vm.loadExplore() }
          LazyColumn {
            items(vm.explore, key = { it.optLong("id") }) { c ->
              ChatTile(vm, c) { vm.join(c.text("slug")) }
            }
            item { TextButton(onClick = { vm.loadExplore(true) }) { Text("بیشتر") } }
          }
        }
        3 -> ContactsScreen(vm)
        4 -> ProfileScreen(vm, onAdmin)
      }
    }
    NavigationBar {
      listOf("گفتگوها", "استوری", "اکسپلور", "مخاطبان", "حساب").forEachIndexed { i, title ->
        NavigationBarItem(
          selected = tab == i,
          onClick = { tab = i },
          icon = { Text(listOf("گ", "ا", "ک", "م", "ح")[i]) },
          label = { Text(title) },
        )
      }
    }
  }
  if (create) CreateChatDialog(vm, onDismiss = { create = false })
}

@Composable
fun CreateChatDialog(vm: MessengerViewModel, onDismiss: () -> Unit) {
  var kind by remember { mutableStateOf("direct") }
  var title by remember { mutableStateOf("") }
  var slug by remember { mutableStateOf("") }
  var identity by remember { mutableStateOf("") }
  var public by remember { mutableStateOf(false) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("گفتگوی تازه") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row {
          listOf("direct" to "خصوصی", "group" to "گروه", "channel" to "کانال").forEach { (k, n) ->
            FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(n) })
          }
        }
        if (kind == "direct") Field(identity, { identity = it }, "ایمیل یا آیدی کاربر")
        else {
          Field(title, { title = it }, "عنوان")
          Field(slug, { slug = it }, "آیدی انگلیسی")
          Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(public, { public = it })
            Text("عمومی")
          }
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          vm.create(kind, title, slug, if (public) "public" else "private", identity)
          onDismiss()
        }
      ) {
        Text("ایجاد")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
  )
}

@Composable
fun ContactsScreen(vm: MessengerViewModel) {
  var identity by remember { mutableStateOf("") }
  LaunchedEffect(Unit) { vm.loadContacts() }
  Column(Modifier.padding(16.dp)) {
    Field(identity, { identity = it }, "افزودن با ایمیل یا آیدی")
    TextButton(
      onClick = {
        vm.addContact(identity)
        identity = ""
      }
    ) {
      Text("افزودن مخاطب")
    }
    LazyColumn {
      items(vm.contacts, key = { it.optLong("id") }) { u ->
        ListItem(
          headlineContent = {
            Row {
              Text(u.text("name"))
              Badge(u.text("badge"))
            }
          },
          supportingContent = { Text("@${u.text("username")}") },
          leadingContent = { Avatar(vm, u.text("name"), u.optLong("avatar_id")) },
          modifier =
            Modifier.clickable { vm.create("direct", "", "", "private", u.text("username")) },
          trailingContent = {
            TextButton(
              onClick = {
                vm.launch {
                  vm.api.call("DELETE", "/contacts/${u.getLong("id")}")
                  vm.contacts = vm.api.list("/contacts")
                }
              }
            ) {
              Text("حذف")
            }
          },
        )
      }
      item { TextButton(onClick = { vm.loadContacts(true) }) { Text("بیشتر") } }
    }
  }
}

@Composable
fun ProfileScreen(vm: MessengerViewModel, onAdmin: () -> Unit) {
  val user = vm.me?.optJSONObject("user") ?: return
  var name by remember(user.text("name")) { mutableStateOf(user.text("name")) }
  var username by remember(user.text("username")) { mutableStateOf(user.text("username")) }
  var invites by
    remember(user.optBoolean("allow_invites")) { mutableStateOf(user.optBoolean("allow_invites")) }
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
      it?.let { u -> vm.setProfileAvatar(u) }
    }
  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Avatar(vm, user.text("name"), user.optLong("avatar_id"), 80)
      Column {
        Text(user.text("name"), style = MaterialTheme.typography.titleLarge)
        Badge(user.text("badge"))
        Text(user.text("email"))
      }
    }
    Row {
      TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text("تغییر عکس") }
      TextButton(
        onClick = {
          vm.launch {
            vm.api.call("DELETE", "/me/avatar")
            vm.me = vm.api.json("GET", "/me")
          }
        }
      ) {
        Text("حذف عکس")
      }
    }
    Field(name, { name = it }, "نام نمایشی")
    Field(username, { username = it }, "آیدی")
    Row(verticalAlignment = Alignment.CenterVertically) {
      Switch(invites, { invites = it })
      Text("اجازه دریافت دعوت")
    }
    Button(
      onClick = {
        vm.launch {
          vm.api.call(
            "PATCH",
            "/me",
            obj("name" to name, "username" to username, "allow_invites" to invites),
          )
          vm.me = vm.api.json("GET", "/me")
        }
      }
    ) {
      Text("ذخیره تغییرات")
    }
    if (vm.isAdmin)
      FilledTonalButton(onClick = onAdmin, modifier = Modifier.fillMaxWidth()) {
        Text("پنل مدیریت")
      }
    Text(
      "دریافت بدون فایربیس با اتصال زنده و بررسی دوره‌ای انجام می‌شود. در حالت توقف اجباری یا محدودیت باتری، اعلان فوری تضمین نمی‌شود.",
      style = MaterialTheme.typography.bodySmall,
    )
    OutlinedButton(onClick = { vm.logout() }, modifier = Modifier.fillMaxWidth()) {
      Text("خروج از حساب")
    }
  }
}
