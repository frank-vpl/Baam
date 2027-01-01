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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import org.json.JSONObject

/** Signal blue. */
val SignalBlue = Color(0xFF2C6BED)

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
      titleLarge = base.titleLarge.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
      titleMedium = base.titleMedium.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
      titleSmall = base.titleSmall.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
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
        primary = Color(0xFF7FA8F5),
        onPrimary = Color(0xFF0B1B3A),
        primaryContainer = SignalBlue,
        onPrimaryContainer = Color.White,
        secondaryContainer = Color(0xFF2B2B2B),
        onSecondaryContainer = Color(0xFFF2F2F2),
        surface = Color(0xFF1B1B1B),
        surfaceVariant = Color(0xFF2B2B2B),
        surfaceContainerHigh = Color(0xFF242424),
        background = Color(0xFF121212),
        onSurface = Color(0xFFF2F2F2),
        onSurfaceVariant = Color(0xFFB8B8B8),
        outline = Color(0xFF4A4A4A),
        outlineVariant = Color(0xFF333333),
      )
    else
      lightColorScheme(
        primary = SignalBlue,
        onPrimary = Color.White,
        primaryContainer = SignalBlue,
        onPrimaryContainer = Color.White,
        secondaryContainer = Color(0xFFE9E9E9),
        onSecondaryContainer = Color(0xFF1B1B1B),
        surface = Color.White,
        surfaceVariant = Color(0xFFF0F0F0),
        surfaceContainerHigh = Color(0xFFF6F6F6),
        background = Color.White,
        onSurface = Color(0xFF1B1B1B),
        onSurfaceVariant = Color(0xFF6B6B6B),
        outline = Color(0xFFC9C9C9),
        outlineVariant = Color(0xFFE4E4E4),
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
      if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = SignalBlue)
      val selected = vm.selected
      when {
        vm.me == null -> AuthScreen(vm)
        admin -> AdminScreen(vm, onBack = { admin = false })
        info && selected != null -> ChatInfoScreen(vm, onBack = { info = false })
        selected != null ->
          key(selected.optLong("id")) {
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
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Spacer(Modifier.height(56.dp))
    Surface(shape = CircleShape, color = SignalBlue, modifier = Modifier.size(88.dp)) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          painterResource(R.drawable.ic_chat),
          contentDescription = null,
          tint = Color.White,
          modifier = Modifier.size(44.dp),
        )
      }
    }
    Text("بام", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
    Text(
      "گفتگو، نزدیک‌تر از همیشه",
      style = MaterialTheme.typography.titleMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(20.dp))
    Field(server, { server = it }, "آدرس سرور HTTPS")
    Field(email, { email = it }, "ایمیل")
    OutlinedTextField(
      password,
      { password = it },
      label = { Text("رمز عبور؛ حداقل ۱۰ کاراکتر") },
      visualTransformation = PasswordVisualTransformation(),
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(16.dp),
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
      shape = RoundedCornerShape(28.dp),
      colors = ButtonDefaults.buttonColors(containerColor = SignalBlue),
    ) {
      Text(if (register) "ساخت حساب" else "ورود", fontSize = 17.sp)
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
    shape = RoundedCornerShape(16.dp),
  )
}

/** Signal-style top bar: back icon, optional avatar + title/subtitle, actions. */
@Composable
fun Header(
  title: String,
  onBack: (() -> Unit)? = null,
  subtitle: String = "",
  vm: MessengerViewModel? = null,
  avatarName: String? = null,
  avatarId: Long = 0,
  onTitleClick: (() -> Unit)? = null,
  actions: @Composable RowScope.() -> Unit = {},
) {
  Surface(color = MaterialTheme.colorScheme.background, shadowElevation = 1.dp) {
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (onBack != null)
        IconButton(onClick = onBack) {
          Icon(painterResource(R.drawable.ic_back), contentDescription = "بازگشت")
        }
      if (vm != null && avatarName != null) {
        Avatar(vm, avatarName, avatarId, 42)
        Spacer(Modifier.width(10.dp))
      }
      Column(
        Modifier.weight(1f)
          .then(if (onTitleClick != null) Modifier.clickable { onTitleClick() } else Modifier)
          .padding(start = if (onBack == null && avatarName == null) 12.dp else 0.dp)
      ) {
        Text(
          title,
          style = MaterialTheme.typography.titleLarge,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank())
          Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
      }
      actions()
    }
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

private val avatarPalette =
  listOf(
    Color(0xFF2C6BED), Color(0xFF7A4FA3), Color(0xFFC2185B), Color(0xFF00897B),
    Color(0xFFEF6C00), Color(0xFF5E35B1), Color(0xFF039BE5), Color(0xFF43A047),
    Color(0xFF8E24AA), Color(0xFFD81B60), Color(0xFF00ACC1), Color(0xFFFB8C00),
  )

fun avatarColor(name: String): Color =
  avatarPalette[(name.hashCode().mod(avatarPalette.size) + avatarPalette.size) % avatarPalette.size]

fun initials(name: String): String {
  val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
  return when {
    parts.isEmpty() -> "؟"
    parts.size == 1 -> parts[0].take(1)
    else -> parts[0].take(1) + parts[1].take(1)
  }
}

/** "2027-01-01T03:28:44Z" -> "03:28" (falls back gracefully). */
fun timeLabel(raw: String): String =
  if (raw.length >= 16 && raw.getOrNull(10) == 'T') raw.substring(11, 16) else ""

@Composable
fun Avatar(vm: MessengerViewModel, name: String, id: Long = 0, size: Int = 52) {
  val context = LocalContext.current
  Box(
    Modifier.size(size.dp).clip(CircleShape).background(avatarColor(name.ifBlank { "بام" })),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      initials(name),
      color = Color.White,
      fontWeight = FontWeight.SemiBold,
      fontSize = (size * 0.38f).sp,
    )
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
        contentScale = ContentScale.Crop,
      )
  }
}

@Composable
fun ChatTile(vm: MessengerViewModel, chat: JSONObject, onClick: () -> Unit) {
  val title = chat.text("title").ifBlank { "گفتگو" }
  val last = chat.optJSONObject("last_message")
  val preview =
    listOf(
        last?.text("body").orEmpty(),
        last?.text("caption").orEmpty(),
        chat.text("last_message_body"),
        chat.text("preview"),
      )
      .firstOrNull { it.isNotBlank() }
      ?: when (chat.text("kind")) {
        "channel" -> "کانال · ${chat.text("slug")}"
        "group" -> "گروه · ${chat.text("slug")}"
        else -> "گفتگوی خصوصی"
      }
  val time =
    timeLabel(
      listOf(last?.text("created_at").orEmpty(), chat.text("last_message_at"), chat.text("updated_at"))
        .firstOrNull { it.isNotBlank() } ?: ""
    )
  val unread = maxOf(chat.optInt("unread_count"), chat.optInt("unread"))
  Column {
    Row(
      Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Avatar(vm, title, chat.optLong("avatar_id"), 56)
      Spacer(Modifier.width(14.dp))
      Column(Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Spacer(Modifier.width(6.dp))
          Badge(chat.text("badge"))
          Spacer(Modifier.weight(1f))
          if (time.isNotBlank())
            Text(
              time,
              style = MaterialTheme.typography.labelMedium,
              color =
                if (unread > 0) SignalBlue else MaterialTheme.colorScheme.onSurfaceVariant,
              fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.Normal,
            )
        }
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            preview,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
          )
          if (unread > 0) {
            Spacer(Modifier.width(8.dp))
            Surface(shape = CircleShape, color = SignalBlue) {
              Text(
                if (unread > 99) "۹۹+" else unread.toString(),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
              )
            }
          }
        }
      }
    }
    HorizontalDivider(
      Modifier.padding(start = 86.dp, end = 16.dp),
      color = MaterialTheme.colorScheme.outlineVariant,
    )
  }
}

@Composable
fun HomeScreen(vm: MessengerViewModel, onAdmin: () -> Unit) {
  var tab by remember { mutableIntStateOf(0) }
  var create by remember { mutableStateOf(false) }
  var search by remember { mutableStateOf("") }
  LaunchedEffect(Unit) { runCatching { vm.loadStories() } }
  Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
      Header("بام", subtitle = if (vm.connected) "متصل" else "در حال اتصال…") {
        IconButton(onClick = { create = true }) {
          Icon(painterResource(R.drawable.ic_edit), contentDescription = "گفتگوی تازه")
        }
      }
      Box(Modifier.weight(1f)) {
        when (tab) {
          0 ->
            Column {
              TextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("جستجو") },
                leadingIcon = {
                  Icon(painterResource(R.drawable.ic_search), contentDescription = null)
                },
                trailingIcon = {
                  if (search.isNotEmpty())
                    IconButton(onClick = { search = "" }) {
                      Icon(painterResource(R.drawable.ic_close), contentDescription = "پاک کردن")
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors =
                  TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                  ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
              )
              if (search.isNotBlank())
                TextButton(
                  onClick = { vm.search(search) },
                  modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                  Icon(painterResource(R.drawable.ic_search), contentDescription = null)
                  Spacer(Modifier.width(6.dp))
                  Text("جستجوی گروه و کانال عمومی")
                }
              if (search.isBlank() && vm.storyList.isNotEmpty()) {
                LazyRow(
                  contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                  horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                  items(vm.storyList, key = { "story-${it.optLong("id")}" }) { story ->
                    val author = story.optJSONObject("author")
                    Column(
                      horizontalAlignment = Alignment.CenterHorizontally,
                      modifier = Modifier.width(68.dp).clickable { tab = 1 },
                    ) {
                      Box(
                        Modifier.size(64.dp)
                          .clip(CircleShape)
                          .border(2.5.dp, SignalBlue, CircleShape)
                          .padding(3.dp)
                      ) {
                        Avatar(
                          vm,
                          author?.text("name").orEmpty(),
                          author?.optLong("avatar_id") ?: 0,
                          58,
                        )
                      }
                      Spacer(Modifier.height(4.dp))
                      Text(
                        author?.text("name").orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                      )
                    }
                  }
                }
              }
              LazyColumn(Modifier.weight(1f)) {
                if (search.isNotBlank()) {
                  items(vm.searchResults, key = { "search-${it.optLong("id")}" }) { c ->
                    ChatTile(vm, c) { vm.join(c.text("slug")) }
                  }
                } else {
                  items(vm.invitations, key = { "invite-${it.optLong("id")}" }) { inv ->
                    ElevatedCard(
                      Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                      shape = RoundedCornerShape(20.dp),
                    ) {
                      Column(Modifier.padding(16.dp)) {
                        Text(
                          "دعوت به گفتگو #${inv.optLong("conversation_id")}",
                          style = MaterialTheme.typography.titleMedium,
                        )
                        Row {
                          Button(
                            onClick = { vm.answer(inv, true) },
                            shape = RoundedCornerShape(20.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SignalBlue),
                          ) {
                            Text("پذیرش")
                          }
                          Spacer(Modifier.width(8.dp))
                          TextButton(onClick = { vm.answer(inv, false) }) { Text("رد دعوت") }
                        }
                      }
                    }
                  }
                  if (vm.chats.isEmpty())
                    item {
                      Column(
                        Modifier.fillMaxWidth().padding(40.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                      ) {
                        Icon(
                          painterResource(R.drawable.ic_chat),
                          contentDescription = null,
                          tint = MaterialTheme.colorScheme.onSurfaceVariant,
                          modifier = Modifier.size(56.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                          "هنوز گفتگویی نداری",
                          style = MaterialTheme.typography.titleMedium,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                          "با دکمهٔ مداد، اولین گفتگو را شروع کن",
                          style = MaterialTheme.typography.bodySmall,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                      }
                    }
                  items(vm.chats, key = { it.optLong("id") }) { c ->
                    ChatTile(vm, c) { vm.openChat(c) }
                  }
                  if (vm.chats.isNotEmpty())
                    item {
                      TextButton(
                        onClick = { vm.loadMoreChats() },
                        modifier = Modifier.padding(horizontal = 16.dp),
                      ) {
                        Text("گفتگوهای بیشتر")
                      }
                    }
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
              item {
                TextButton(
                  onClick = { vm.loadExplore(true) },
                  modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                  Text("بیشتر")
                }
              }
            }
          }
          3 -> ContactsScreen(vm)
          4 -> ProfileScreen(vm, onAdmin)
        }
      }
      NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
        val tabs =
          listOf(
            "گفتگوها" to R.drawable.ic_chat,
            "استوری" to R.drawable.ic_camera,
            "اکسپلور" to R.drawable.ic_explore,
            "مخاطبان" to R.drawable.ic_people,
            "حساب" to R.drawable.ic_person,
          )
        tabs.forEachIndexed { i, (title, icon) ->
          NavigationBarItem(
            selected = tab == i,
            onClick = { tab = i },
            icon = { Icon(painterResource(icon), contentDescription = title) },
            label = { Text(title) },
            colors =
              NavigationBarItemDefaults.colors(
                selectedIconColor = SignalBlue,
                selectedTextColor = SignalBlue,
                indicatorColor = SignalBlue.copy(alpha = 0.14f),
              ),
          )
        }
      }
    }
    if (tab == 0)
      FloatingActionButton(
        onClick = { create = true },
        containerColor = SignalBlue,
        contentColor = Color.White,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 96.dp),
      ) {
        Icon(painterResource(R.drawable.ic_edit), contentDescription = "گفتگوی تازه")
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
    shape = RoundedCornerShape(28.dp),
    title = { Text("گفتگوی تازه") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
      Button(
        onClick = {
          vm.create(kind, title, slug, if (public) "public" else "private", identity)
          onDismiss()
        },
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(containerColor = SignalBlue),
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
  Column(Modifier.padding(horizontal = 16.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.weight(1f)) { Field(identity, { identity = it }, "افزودن با ایمیل یا آیدی") }
      Spacer(Modifier.width(8.dp))
      FilledIconButton(
        onClick = {
          vm.addContact(identity)
          identity = ""
        },
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = SignalBlue),
      ) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = "افزودن مخاطب", tint = Color.White)
      }
    }
    Spacer(Modifier.height(8.dp))
    LazyColumn {
      items(vm.contacts, key = { it.optLong("id") }) { u ->
        Row(
          Modifier.fillMaxWidth()
            .clickable { vm.create("direct", "", "", "private", u.text("username")) }
            .padding(vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Avatar(vm, u.text("name"), u.optLong("avatar_id"), 52)
          Spacer(Modifier.width(14.dp))
          Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(u.text("name"), style = MaterialTheme.typography.titleMedium)
              Spacer(Modifier.width(6.dp))
              Badge(u.text("badge"))
            }
            Text(
              "@${u.text("username")}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          IconButton(
            onClick = {
              vm.launch {
                if (u.optLong("id") > 0) vm.api.call("DELETE", "/contacts/${u.optLong("id")}")
                vm.contacts = vm.api.list("/contacts")
              }
            }
          ) {
            Icon(
              painterResource(R.drawable.ic_delete),
              contentDescription = "حذف مخاطب",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        HorizontalDivider(
          Modifier.padding(start = 66.dp),
          color = MaterialTheme.colorScheme.outlineVariant,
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
    Column(
      Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Avatar(vm, user.text("name"), user.optLong("avatar_id"), 96)
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(user.text("name"), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.width(6.dp))
        Badge(user.text("badge"))
      }
      Text(
        "@${user.text("username")} · ${user.text("email")}",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
      )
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
    }
    Field(name, { name = it }, "نام نمایشی")
    Field(username, { username = it }, "آیدی")
    Row(verticalAlignment = Alignment.CenterVertically) {
      Switch(invites, { invites = it })
      Spacer(Modifier.width(10.dp))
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
      },
      modifier = Modifier.fillMaxWidth().height(52.dp),
      shape = RoundedCornerShape(26.dp),
      colors = ButtonDefaults.buttonColors(containerColor = SignalBlue),
    ) {
      Text("ذخیره تغییرات")
    }
    if (vm.isAdmin)
      FilledTonalButton(
        onClick = onAdmin,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = RoundedCornerShape(26.dp),
      ) {
        Icon(painterResource(R.drawable.ic_settings), contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text("پنل مدیریت")
      }
    Text(
      "دریافت بدون فایربیس با اتصال زنده و بررسی دوره‌ای انجام می‌شود. در حالت توقف اجباری یا محدودیت باتری، اعلان فوری تضمین نمی‌شود.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedButton(
      onClick = { vm.logout() },
      modifier = Modifier.fillMaxWidth().height(52.dp),
      shape = RoundedCornerShape(26.dp),
    ) {
      Text("خروج از حساب")
    }
  }
}
