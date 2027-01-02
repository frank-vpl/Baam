package org.baam.messenger

import android.Manifest
import android.os.Build
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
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
val SignalBlue = Color(0xFF0A84FF)
val IosGreen = Color(0xFF30D158)

/**
 * Fixed bottom-navigation geometry. The bar height never depends on label
 * length, font scale or which tab is selected, so the tabs, the FAB and
 * snackbars can all be positioned from these constants instead of
 * hard-coded offsets that drift when the bar changes size.
 */
private val BottomNavHeight = 76.dp
private val BottomNavTopGap = 8.dp
private val BottomNavBottomGap = 10.dp

/** Space the floating bar reserves above the navigation-bar inset. */
private val BottomNavReservedHeight =
  BottomNavHeight + BottomNavTopGap + BottomNavBottomGap

/**
 * Insets that must stay clear at the bottom edge: the system navigation
 * bar (gesture pill or 3-button bar, whichever the device uses) plus the
 * caption/task bar on large-screen modes. Applied exactly once, by the
 * bottom-most element of each screen — never also by a parent, or the
 * bar floats a whole navigation-bar height too high.
 */
@Composable
private fun bottomSafeInsets(): WindowInsets =
  WindowInsets.navigationBars.union(WindowInsets.captionBar)

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent {
      val prefs = remember { getSharedPreferences("ui", Context.MODE_PRIVATE) }
      var themeMode by remember { mutableStateOf(prefs.getString("theme", "system") ?: "system") }
      BaamTheme(themeMode) {
        val vm: MessengerViewModel = viewModel()
        Root(vm, themeMode) { mode ->
          themeMode = mode
          prefs.edit().putString("theme", mode).apply()
        }
      }
    }
  }
}

@Composable
fun BaamTheme(themeMode: String = "system", content: @Composable () -> Unit) {
  val dark =
    when (themeMode) {
      "dark" -> true
      "light" -> false
      else -> isSystemInDarkTheme()
    }
  val family = FontFamily(Font(R.font.vazirmatn_regular))
  val base = Typography()
  val typography =
    Typography(
      displayLarge = base.displayLarge.copy(fontFamily = family),
      displayMedium = base.displayMedium.copy(fontFamily = family),
      displaySmall = base.displaySmall.copy(fontFamily = family),
      headlineLarge = base.headlineLarge.copy(fontFamily = family, fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
      headlineMedium = base.headlineMedium.copy(fontFamily = family, fontSize = 28.sp, fontWeight = FontWeight.Bold),
      headlineSmall = base.headlineSmall.copy(fontFamily = family, fontSize = 22.sp, fontWeight = FontWeight.Bold),
      titleLarge = base.titleLarge.copy(fontFamily = family, fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
      titleMedium = base.titleMedium.copy(fontFamily = family, fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
      titleSmall = base.titleSmall.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
      bodyLarge = base.bodyLarge.copy(fontFamily = family, fontSize = 17.sp, lineHeight = 24.sp),
      bodyMedium = base.bodyMedium.copy(fontFamily = family, fontSize = 15.sp, lineHeight = 21.sp),
      bodySmall = base.bodySmall.copy(fontFamily = family),
      labelLarge = base.labelLarge.copy(fontFamily = family),
      labelMedium = base.labelMedium.copy(fontFamily = family),
      labelSmall = base.labelSmall.copy(fontFamily = family),
    )
  val colors =
    if (dark)
      darkColorScheme(
        primary = Color(0xFF0A84FF),
        onPrimary = Color.White,
        primaryContainer = SignalBlue,
        onPrimaryContainer = Color.White,
        secondaryContainer = Color(0xFF2C2C2E),
        onSecondaryContainer = Color.White,
        surface = Color(0xFF1C1C1E),
        surfaceVariant = Color(0xFF2C2C2E),
        surfaceContainerHigh = Color(0xFF2C2C2E),
        background = Color.Black,
        onSurface = Color.White,
        onSurfaceVariant = Color(0xFF98989F),
        outline = Color(0xFF48484A),
        outlineVariant = Color(0xFF38383A),
        error = Color(0xFFFF453A),
        onError = Color.White,
      )
    else
      lightColorScheme(
        primary = SignalBlue,
        onPrimary = Color.White,
        primaryContainer = SignalBlue,
        onPrimaryContainer = Color.White,
        secondaryContainer = Color(0xFFE9E9EB),
        onSecondaryContainer = Color.Black,
        surface = Color.White,
        surfaceVariant = Color(0xFFE9E9EB),
        surfaceContainerHigh = Color.White,
        background = Color(0xFFF2F2F7),
        onSurface = Color.Black,
        onSurfaceVariant = Color(0xFF8A8A8E),
        outline = Color(0xFFC6C6C8),
        outlineVariant = Color(0xFFD1D1D6),
        error = Color(0xFFFF3B30),
        onError = Color.White,
      )
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
    MaterialTheme(colorScheme = colors, typography = typography, shapes = Shapes(extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp), extraLarge = RoundedCornerShape(36.dp)), content = content)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Root(vm: MessengerViewModel, themeMode: String = "system", onTheme: (String) -> Unit = {}) {
  val snackbar = remember { SnackbarHostState() }
  var admin by remember { mutableStateOf(false) }
  var info by remember { mutableStateOf(false) }
  val toastContext = androidx.compose.ui.platform.LocalContext.current
  LaunchedEffect(vm.toast) {
    if (vm.toast.isNotEmpty()) {
      val t = vm.toast
      vm.toast = ""
      android.widget.Toast.makeText(toastContext, t, android.widget.Toast.LENGTH_SHORT).show()
    }
  }
  LaunchedEffect(vm.error, vm.me) {
    if (vm.error.isNotEmpty() && vm.me != null) {
      val e = vm.error
      vm.error = ""
      snackbar.showSnackbar(e)
    }
  }
  val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
  LaunchedEffect(vm.me != null) {
    if (vm.me != null && Build.VERSION.SDK_INT >= 33 && notificationsEnabled(vm.api.context))
      permission.launch(Manifest.permission.POST_NOTIFICATIONS)
  }
  // targetSdk 37 forces edge-to-edge, so insets are applied by hand,
  // each exactly once: status bar + cutout (top and sides) here at the
  // root, and the bottom inset by whichever element sits at the bottom
  // edge — the bottom navigation on Home, a safe-area wrapper on every
  // other screen. Splitting it this way keeps the navigation bar glued
  // to the system navigation bar in gesture and 3-button modes alike,
  // instead of floating by whatever a parent happened to pad.
  val selected = vm.selected
  val homeVisible = vm.me != null && !admin && selected == null
  Scaffold(
    snackbarHost = {
      // Above the navigation bar / keyboard, and above the floating
      // bottom navigation while it is on screen, never on top of it.
      SnackbarHost(
        snackbar,
        modifier =
          Modifier.windowInsetsPadding(bottomSafeInsets().union(WindowInsets.ime))
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .padding(
              bottom =
                if (homeVisible && !WindowInsets.isImeVisible) BottomNavReservedHeight
                else 0.dp
            ),
      )
    },
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
  ) { padding ->
    Column(
      Modifier.fillMaxSize().padding(padding)
        .windowInsetsPadding(
          WindowInsets.systemBars.union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
        )
    ) {
      AudioMiniPlayer()
      // Weighted, so a visible mini-player shrinks the screen below it
      // instead of pushing its bottom edge (and the bottom navigation)
      // off the display; fillMaxSize screens get exactly this box.
      Box(Modifier.weight(1f).fillMaxWidth()) {
        when {
          vm.booting && vm.me == null -> SafeBottom { BootLoadingScreen() }
          vm.me == null -> SafeBottom { AuthScreen(vm) }
          admin -> SafeBottom { AdminScreen(vm, onBack = { admin = false }) }
          info && selected != null -> SafeBottom { ChatInfoScreen(vm, onBack = { info = false }) }
          selected != null ->
            SafeBottom {
              key(selected.optLong("id").toString() + ":" + selected.text("pending_identity")) {
                ChatScreen(vm, onBack = { vm.selected = null }, onInfo = { info = true })
              }
            }
          // Home owns its bottom inset: the navigation bar pads itself
          // by navigationBars, and its content by the keyboard.
          else -> HomeScreen(vm, onAdmin = { admin = true }, themeMode = themeMode, onTheme = onTheme)
        }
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

/**
 * Bottom safe area for screens without their own bottom bar: content
 * ends above the system navigation bar, and above the keyboard while it
 * is open (the larger of the two, never their sum). Insets consumed
 * here are not re-applied inside, so ChatScreen's own imePadding adds
 * nothing on top of this.
 */
@Composable
private fun SafeBottom(content: @Composable () -> Unit) {
  Box(
    Modifier.fillMaxSize()
      .windowInsetsPadding(
        bottomSafeInsets().union(WindowInsets.ime)
          .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
      )
  ) {
    content()
  }
}

/**
 * Lightweight startup splash shown while a saved session is restored.
 * One infinite transition drives a gentle logo pulse, three bouncing dots
 * and a soft progress sweep — cheap enough for weak phones (no blur,
 * no particles, no images beyond the vector logo).
 */
@Composable
fun BootLoadingScreen() {
  val transition = rememberInfiniteTransition(label = "boot")
  val pulse by
    transition.animateFloat(
      initialValue = 0.94f,
      targetValue = 1.06f,
      animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
      label = "pulse",
    )
  val glow by
    transition.animateFloat(
      initialValue = 0.35f,
      targetValue = 0.85f,
      animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
      label = "glow",
    )
  val sweep by
    transition.animateFloat(
      initialValue = 0f,
      targetValue = 1f,
      animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Restart),
      label = "sweep",
    )
  Box(
    Modifier.fillMaxSize()
      .background(
        Brush.verticalGradient(
          listOf(
            MaterialTheme.colorScheme.background,
            SignalBlue.copy(alpha = 0.16f),
            MaterialTheme.colorScheme.background,
          )
        )
      ),
    contentAlignment = Alignment.Center,
  ) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Box(contentAlignment = Alignment.Center) {
        Box(
          Modifier.size(148.dp)
            .scale(pulse)
            .alpha(glow)
            .clip(CircleShape)
            .background(SignalBlue.copy(alpha = 0.22f))
        )
        Surface(
          shape = CircleShape,
          color = SignalBlue,
          shadowElevation = 18.dp,
          modifier = Modifier.size(104.dp).scale(pulse),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              painterResource(R.drawable.ic_baam_foreground),
              contentDescription = "بام",
              tint = Color.White,
              modifier = Modifier.size(62.dp),
            )
          }
        }
      }
      Spacer(Modifier.height(26.dp))
      Text("بام", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
      Spacer(Modifier.height(6.dp))
      Text(
        "در حال ورود…",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(28.dp))
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) { i ->
          val dot by
            transition.animateFloat(
              initialValue = 0.35f,
              targetValue = 1f,
              animationSpec =
                infiniteRepeatable(
                  tween(450, delayMillis = i * 150),
                  RepeatMode.Reverse,
                ),
              label = "dot$i",
            )
          Box(
            Modifier.size(10.dp)
              .scale(0.75f + dot * 0.45f)
              .alpha(dot)
              .clip(CircleShape)
              .background(SignalBlue)
          )
        }
      }
      Spacer(Modifier.height(22.dp))
      Box(
        Modifier.width(168.dp)
          .height(5.dp)
          .clip(RoundedCornerShape(3.dp))
          .background(MaterialTheme.colorScheme.surfaceVariant)
      ) {
        Box(
          Modifier.fillMaxHeight()
            .fillMaxWidth(0.38f)
            .offset(x = (168 * sweep - 64).dp)
            .clip(RoundedCornerShape(3.dp))
            .background(SignalBlue)
        )
      }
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
  var submitted by remember { mutableStateOf(false) }
  var passwordVisible by remember { mutableStateOf(false) }
  val serverError =
    when {
      server.isBlank() -> "آدرس سرور را وارد کنید"
      else -> {
        val parsed = android.net.Uri.parse(server.trim())
        if (
          parsed.scheme == "https" &&
            !parsed.host.isNullOrEmpty() &&
            parsed.userInfo == null &&
            parsed.query == null &&
            parsed.fragment == null &&
            parsed.path.orEmpty().trim('/').isEmpty()
        )
          null
        else "آدرس باید HTTPS و بدون مسیر باشد؛ مثل https://api.baamapp.org"
      }
    }
  val emailError =
    when {
      email.isBlank() -> if (register) "ایمیل را وارد کنید" else "ایمیل یا آیدی را وارد کنید"
      register && !Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(email.trim()) ->
        "ایمیل معتبر نیست"
      else -> null
    }
  val passwordError =
    when {
      password.isEmpty() -> "رمز عبور را وارد کنید"
      password.length < 10 -> "رمز عبور باید حداقل ۱۰ کاراکتر باشد"
      else -> null
    }
  val nameError = if (name.trim().length < 2) "نام نمایشی را وارد کنید" else null
  val usernameError =
    when {
      username.isBlank() -> "آیدی را وارد کنید"
      !isValidUsernameId(username) -> UsernameIdErrorFa
      else -> null
    }
  fun shown(error: String?, value: String) =
    if (submitted || value.isNotEmpty()) error else null
  val usernameAvailability =
    if (register) rememberAvailability(vm, "user", username, server = server)
    else AvailabilityCheck()
  val usernameTaken = usernameAvailability.error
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
    Field(
      server,
      { server = it },
      "آدرس سرور HTTPS",
      error = shown(serverError, server),
      keyboardType = KeyboardType.Uri,
    )
    Field(
      email,
      { email = it },
      if (register) "ایمیل" else "ایمیل یا آیدی",
      error = shown(emailError, email),
      keyboardType = KeyboardType.Email,
    )
    OutlinedTextField(
      password,
      { password = it },
      label = { Text("رمز عبور؛ حداقل ۱۰ کاراکتر") },
      visualTransformation =
        if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
      trailingIcon = {
        IconButton(onClick = { passwordVisible = !passwordVisible }) {
          Icon(
            painterResource(if (passwordVisible) R.drawable.ic_eye_off else R.drawable.ic_eye),
            contentDescription = if (passwordVisible) "مخفی کردن رمز عبور" else "نمایش رمز عبور",
          )
        }
      },
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
      isError = shown(passwordError, password) != null,
      supportingText =
        shown(passwordError, password)?.let { e ->
          { Text(e, color = MaterialTheme.colorScheme.error) }
        },
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(16.dp),
      singleLine = true,
    )
    if (register) {
      Field(name, { name = it }, "نام یا لقب", error = shown(nameError, name))
      Field(
        username,
        { username = it },
        "آیدی انگلیسی؛ ۳ تا ۳۲ کاراکتر",
        error = shown(usernameError, username) ?: usernameTaken,
      )
    }
    if (vm.error.isNotEmpty())
      Surface(
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          vm.error,
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
      }
    Button(
      onClick = {
        submitted = true
        vm.error = ""
        val invalid =
          serverError != null ||
            emailError != null ||
            passwordError != null ||
            (register &&
              (nameError != null ||
                usernameError != null ||
                usernameTaken != null ||
                usernameAvailability.checking))
        if (!invalid)
          runCatching { vm.api.store.server = server }
            .onFailure { vm.error = it.message ?: "آدرس نادرست است" }
            .onSuccess {
              vm.login(email.trim(), password, name.trim(), username.trim(), register)
            }
      },
      enabled = !vm.busy && usernameTaken == null && !usernameAvailability.checking,
      modifier = Modifier.fillMaxWidth().height(54.dp),
      shape = RoundedCornerShape(28.dp),
      colors = signalButtonColors(),
    ) {
      Text(if (register) "ساخت حساب" else "ورود", fontSize = 17.sp, color = Color.White)
    }
    TextButton(
      onClick = {
        register = !register
        submitted = false
        vm.error = ""
      }
    ) {
      Text(if (register) "حساب دارم؛ ورود" else "حساب جدید می‌سازم")
    }
    Spacer(Modifier.height(32.dp))
  }
}

@Composable
fun Field(
  value: String,
  onValue: (String) -> Unit,
  label: String,
  modifier: Modifier = Modifier,
  singleLine: Boolean = true,
  error: String? = null,
  keyboardType: KeyboardType = KeyboardType.Text,
) {
  OutlinedTextField(
    value,
    onValue,
    label = { Text(label) },
    singleLine = singleLine,
    isError = error != null,
    supportingText =
      error?.let { e -> { Text(e, color = MaterialTheme.colorScheme.error) } },
    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    visualTransformation =
      if (keyboardType == KeyboardType.Password) androidx.compose.ui.text.input.PasswordVisualTransformation()
      else androidx.compose.ui.text.input.VisualTransformation.None,
    modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
    shape = RoundedCornerShape(16.dp),
  )
}

/** Modern glassy top bar: soft surface, avatar + online dot, round actions. */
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
  val online = subtitle == "متصل" || subtitle.startsWith("در حال نوشتن")
  Surface(
    color = MaterialTheme.colorScheme.background.copy(alpha = 0.86f),
    shadowElevation = 0.dp,
    tonalElevation = 0.dp,
  ) {
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (onBack != null) RoundIconButton(R.drawable.ic_back, "بازگشت", onBack)
      if (vm != null && avatarName != null) {
        Box {
          Avatar(vm, avatarName, avatarId, 44)
          if (online)
            Box(
              Modifier.size(13.dp)
                .align(Alignment.BottomEnd)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surface)
                .padding(2.dp)
                .clip(CircleShape)
                .background(Color(0xFF2EAB66))
            )
        }
      }
      Column(
        Modifier.weight(1f)
          .then(if (onTitleClick != null) Modifier.clickable { onTitleClick() } else Modifier)
          .padding(start = if (onBack == null && avatarName == null) 8.dp else 4.dp)
      ) {
        Text(
          title,
          style = if (onBack == null && avatarName != null) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
          maxLines = 1,
          softWrap = false,
          overflow = TextOverflow.Visible,
        )
        if (subtitle.isNotBlank())
          Text(
            subtitle,
            style = MaterialTheme.typography.bodySmall,
            color =
              if (online) Color(0xFF2EAB66) else MaterialTheme.colorScheme.onSurfaceVariant,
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
  val res =
    when (color) {
      "blue" -> R.drawable.ic_verified_blue
      "yellow" -> R.drawable.ic_verified_yellow
      "pink" -> R.drawable.ic_verified_pink
      "red" -> R.drawable.ic_verified_red
      else -> null
    }
  if (res != null)
    Icon(
      painterResource(res),
      contentDescription = "نشان تأیید رسمی",
      tint = Color.Unspecified,
      modifier = Modifier.size(19.dp),
    )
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

/** Server timestamps are UTC; show them in the device timezone. */
private val serverTimeCache =
  object : LinkedHashMap<String, java.time.ZonedDateTime?>(512, 0.75f, true) {
    override fun removeEldestEntry(
      eldest: MutableMap.MutableEntry<String, java.time.ZonedDateTime?>?
    ): Boolean = size > 512
  }
private val timeFormatter = java.time.format.DateTimeFormatter.ofPattern("HH:mm")

fun parseServerTime(raw: String): java.time.ZonedDateTime? {
  if (raw.isBlank()) return null
  synchronized(serverTimeCache) {
    if (serverTimeCache.containsKey(raw)) return serverTimeCache[raw]
  }
  val parsed =
    runCatching {
        java.time.OffsetDateTime.parse(raw).atZoneSameInstant(java.time.ZoneId.systemDefault())
      }
      .getOrNull()
      ?: runCatching {
          java.time.Instant.parse(raw).atZone(java.time.ZoneId.systemDefault())
        }
        .getOrNull()
  synchronized(serverTimeCache) { serverTimeCache[raw] = parsed }
  return parsed
}

fun timeLabel(raw: String): String = parseServerTime(raw)?.format(timeFormatter) ?: ""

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
    if (id > 0) {
      val density = androidx.compose.ui.platform.LocalDensity.current
      val px = with(density) { size.dp.roundToPx() }.coerceAtLeast(1)
      val imageRequest =
        remember(id, px, vm.api.store.token) {
          ImageRequest.Builder(context)
            .data(vm.api.mediaUrl(id))
            .addHeader("Authorization", "Bearer " + vm.api.store.token)
            .size(px, px)
            .memoryCacheKey("avatar-$id-$px")
            .diskCacheKey("media-$id")
            .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
            .diskCachePolicy(coil.request.CachePolicy.ENABLED)
            .crossfade(false)
            .build()
        }
      AsyncImage(
        imageRequest,
        contentDescription = "تصویر $name",
        modifier = Modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatTile(vm: MessengerViewModel, chat: JSONObject, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
  val title = chat.text("title").ifBlank { "گفتگو" }
  val last = chat.optJSONObject("last_message")
  val mediaLabel =
    when (last?.text("kind")) {
      "image" -> "📷 عکس"
      "video" -> "🎬 ویدیو"
      "voice" -> "🎤 پیام صوتی"
      "music" -> "🎵 موسیقی"
      "document" -> "📎 فایل"
      "location" -> "📍 موقعیت مکانی"
      "poll" -> "📊 نظرسنجی"
      else -> ""
    }
  val previewBody =
    when {
      last == null -> ""
      last.optBoolean("deleted") -> "پیام حذف‌شده"
      last.text("kind") == "location" || last.text("kind") == "poll" -> mediaLabel
      last.text("body").isNotBlank() -> last.text("body")
      last.text("caption").isNotBlank() ->
        if (mediaLabel.isNotBlank()) "$mediaLabel · ${last.text("caption")}" else last.text("caption")
      else -> mediaLabel
    }
  val senderPrefix =
    when {
      last == null || previewBody.isBlank() -> ""
      last.optLong("sender_id") == vm.userId && vm.userId > 0 -> "شما: "
      chat.text("kind") == "group" || chat.text("kind") == "channel" ->
        last.optJSONObject("sender")?.text("name")?.ifBlank { null }?.plus(": ") ?: ""
      else -> ""
    }
  val preview =
    (senderPrefix + previewBody).ifBlank {
      listOf(chat.text("last_message_body"), chat.text("preview")).firstOrNull { it.isNotBlank() }
        ?: when (chat.text("kind")) {
          "channel" -> "کانال · ${chat.text("slug")}"
          "group" -> "گروه · ${chat.text("slug")}"
          else -> "گفتگوی خصوصی"
        }
    }
  val time =
    timeLabel(
      listOf(last?.text("created_at").orEmpty(), chat.text("last_message_at"), chat.text("updated_at"))
        .firstOrNull { it.isNotBlank() } ?: ""
    )
  val unread = maxOf(chat.optInt("unread_count"), chat.optInt("unread"))
  val unseenReactions = vm.unseenReactionCount(chat.optLong("id"))
  val reactionPreview =
    if (unseenReactions > 0) {
      val emoji =
        vm.unseenReactionsFor(chat.optLong("id")).lastOrNull()?.emoji.orEmpty()
      when {
        unseenReactions == 1 && emoji.isNotBlank() -> "$emoji کسی به پیامت ری‌اکشن داد"
        unseenReactions == 1 -> "کسی به پیامت ری‌اکشن داد"
        else -> "$unseenReactions ری‌اکشن تازه به پیام‌هایت"
      }
    } else ""
  val shownPreview = reactionPreview.ifBlank { preview }
  Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
   Column {
    Row(
      Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 14.dp, vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Avatar(vm, title, chat.optLong("avatar_id"), 60)
      Spacer(Modifier.width(14.dp))
      Column(Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
          )
          Badge(chat.text("badge"))
          if (isForcedConversation(chat))
            Text("🔒", style = MaterialTheme.typography.bodySmall)
          if (chat.optBoolean("pinned"))
            Icon(
              painterResource(R.drawable.ic_pin),
              contentDescription = "سنجاق‌شده",
              tint = SignalBlue,
              modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(
          shownPreview,
          style = MaterialTheme.typography.bodyMedium,
          color =
            if (unseenReactions > 0) Color(0xFFE0245E)
            else MaterialTheme.colorScheme.onSurfaceVariant,
          fontWeight = if (unseenReactions > 0) FontWeight.Bold else FontWeight.Normal,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.width(10.dp))
      // Fixed-width time/unread column pinned to the left edge (End in RTL),
      // so times line up in a straight column across every chat row.
      Column(
        Modifier.widthIn(min = 64.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        Text(
          time.ifBlank { " " },
          style = MaterialTheme.typography.labelMedium,
          color = if (unread > 0) SignalBlue else MaterialTheme.colorScheme.onSurfaceVariant,
          fontWeight = if (unread > 0) FontWeight.Bold else FontWeight.Normal,
          maxLines = 1,
        )
        Row(
          horizontalArrangement = Arrangement.spacedBy(4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (unseenReactions > 0)
            Surface(shape = CircleShape, color = Color(0xFFE0245E)) {
              Text(
                "@" + if (unseenReactions > 99) "۹۹+" else unseenReactions.toString(),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
              )
            }
          if (unread > 0)
            Surface(shape = CircleShape, color = SignalBlue) {
              Text(
                if (unread > 99) "۹۹+" else unread.toString(),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
              )
            }
          if (unread == 0 && unseenReactions == 0) Spacer(Modifier.height(18.dp))
        }
      }
    }
   }
  }
}

private val bottomNavTabs =
  listOf(
    "گفتگوها" to R.drawable.ic_chat,
    "استوری" to R.drawable.ic_camera,
    "اکسپلور" to R.drawable.ic_explore,
    "مخاطبان" to R.drawable.ic_people,
    "حساب" to R.drawable.ic_person,
  )

/**
 * Floating bottom navigation with a fully fixed layout: constant bar
 * height, five equal-width tabs (weight 1f each, so label length can
 * never shift a neighbour), a fixed-size indicator pill and single-line
 * labels that ellipsize instead of wrapping. The container pads itself
 * by the navigation-bar inset, so the pill always sits the same gap
 * above the gesture pill / 3-button bar, and because it is in the
 * layout flow (not an overlay) tab content ends above it.
 */
@Composable
private fun BaamBottomNavigation(selectedTab: Int, onTab: (Int) -> Unit) {
  Box(
    Modifier.fillMaxWidth()
      .windowInsetsPadding(bottomSafeInsets())
      .padding(
        start = 14.dp,
        end = 14.dp,
        top = BottomNavTopGap,
        bottom = BottomNavBottomGap,
      )
  ) {
    Surface(
      shape = RoundedCornerShape(28.dp),
      color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
      contentColor = MaterialTheme.colorScheme.onSurface,
      shadowElevation = 10.dp,
      tonalElevation = 0.dp,
      border =
        BorderStroke(
          1.dp,
          MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
      modifier = Modifier.fillMaxWidth().height(BottomNavHeight),
    ) {
      Row(
        Modifier.fillMaxSize().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        bottomNavTabs.forEachIndexed { index, (title, icon) ->
          val selected = selectedTab == index
          val tint =
            if (selected) SignalBlue else MaterialTheme.colorScheme.onSurfaceVariant
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier =
              Modifier.weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(22.dp))
                .selectable(selected = selected, role = Role.Tab) { onTab(index) }
                .padding(horizontal = 2.dp, vertical = 7.dp),
          ) {
            Box(
              contentAlignment = Alignment.Center,
              modifier =
                Modifier.fillMaxWidth()
                  .height(32.dp)
                  .clip(RoundedCornerShape(16.dp))
                  .background(
                    if (selected) SignalBlue.copy(alpha = 0.16f) else Color.Transparent
                  ),
            ) {
              Icon(
                painterResource(icon),
                contentDescription = title,
                tint = tint,
                modifier = Modifier.size(24.dp),
              )
            }
            Spacer(Modifier.height(4.dp))
            Text(
              title,
              style = MaterialTheme.typography.labelMedium,
              color = tint,
              fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
              textAlign = TextAlign.Center,
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(vm: MessengerViewModel, onAdmin: () -> Unit, themeMode: String = "system", onTheme: (String) -> Unit = {}) {
  var tab by remember { mutableIntStateOf(0) }
  var create by remember { mutableStateOf(false) }
  var search by remember { mutableStateOf("") }
  var declineInvite by remember { mutableStateOf<JSONObject?>(null) }
  // Boolean only: reading the raw IME inset here would recompose the
  // whole tab content on every frame of the keyboard animation.
  val imeVisible = WindowInsets.isImeVisible
  LaunchedEffect(Unit) { runCatching { vm.loadStories(); vm.loadContacts() } }
  Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
      Header(
        "بام",
        subtitle = if (vm.connected) "متصل" else "آفلاین",
        vm = vm,
        avatarName = vm.me?.optJSONObject("user")?.text("name").orEmpty(),
        avatarId = vm.me?.optJSONObject("user")?.optLong("avatar_id") ?: 0,
      ) {
        RoundIconButton(R.drawable.ic_edit, "گفتگوی تازه") { create = true }
      }
      // In the layout flow above the bottom navigation, so tab content
      // can never slide underneath it; imePadding ends it exactly at
      // the top of the keyboard while typing (search, caption, profile).
      Box(Modifier.weight(1f).fillMaxWidth().imePadding()) {
        when (tab) {
          0 ->
            Column {
              LaunchedEffect(search) {
                if (search.isNotBlank()) {
                  kotlinx.coroutines.delay(300)
                  vm.search(search)
                }
              }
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
                shape = RoundedCornerShape(14.dp),
                colors =
                  TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                  ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
              )
              // Server-side chat-list filters; hidden while searching,
              // when the list shows public search results instead.
              if (search.isBlank())
                LazyRow(
                  contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  items(
                    listOf(
                      "all" to "همه",
                      "unread" to "خوانده‌نشده",
                      "groups" to "گروه‌ها",
                      "channels" to "کانال‌ها",
                    ),
                    key = { it.first },
                  ) { (key, label) ->
                    FilterChip(
                      selected = vm.chatFilter == key,
                      onClick = { vm.updateChatFilter(key) },
                      label = { Text(label) },
                      colors = signalChipColors(),
                    )
                  }
                }
              if (search.isNotBlank())
                TextButton(
                  onClick = { vm.search(search) },
                  modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                  Icon(painterResource(R.drawable.ic_search), contentDescription = null)
                  Spacer(Modifier.width(6.dp))
                  Text("جستجوی کاربر، گروه و کانال عمومی")
                }
              val homeStories = vm.storyList.filter { it.optLong("user_id") == vm.userId || vm.contacts.any { c -> c.optLong("id") == it.optLong("user_id") } }
              if (search.isBlank() && homeStories.isNotEmpty()) {
                LazyRow(
                  contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                  horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                  items(homeStories, key = { "story-${it.optLong("id")}" }) { story ->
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
              val chatListState = rememberLazyListState()
              // A new filter is a new list: start from its top.
              LaunchedEffect(vm.chatFilter) { chatListState.scrollToItem(0) }
              InfiniteScrollEffect(
                chatListState,
                if (search.isNotBlank()) vm.searchResults.size + vm.searchUsers.size
                else vm.chats.size,
              ) {
                if (search.isNotBlank()) vm.search(search, more = true) else vm.loadMoreChats()
              }
              LazyColumn(
                state = chatListState,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 12.dp),
              ) {
                if (search.isNotBlank()) {
                  items(vm.searchUsers, key = { "search-user-${it.optLong("id")}" }) { u ->
                    Row(
                      Modifier.fillMaxWidth()
                        .clickable { vm.openPendingDirect(u) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Avatar(vm, u.text("name"), u.optLong("avatar_id"), 52)
                      Spacer(Modifier.width(14.dp))
                      Column(Modifier.weight(1f)) {
                        Row(
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                          Text(u.text("name"), style = MaterialTheme.typography.titleMedium)
                          Badge(u.text("badge"))
                        }
                        UsernameText(
                          u.text("username"),
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                      }
                      Text("پیام", color = SignalBlue, style = MaterialTheme.typography.labelLarge)
                    }
                  }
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
                            colors = signalButtonColors(),
                          ) {
                            Text("پذیرش")
                          }
                          Spacer(Modifier.width(8.dp))
                          TextButton(onClick = { declineInvite = inv }) { Text("رد دعوت") }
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
                          when {
                            vm.busy -> "در حال بارگذاری…"
                            vm.chatFilter == "unread" -> "گفتگوی خوانده‌نشده‌ای نداری"
                            vm.chatFilter == "groups" -> "هنوز گروهی نداری"
                            vm.chatFilter == "channels" -> "هنوز کانالی نداری"
                            else -> "هنوز گفتگویی نداری"
                          },
                          style = MaterialTheme.typography.titleMedium,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!vm.busy)
                          Text(
                            when (vm.chatFilter) {
                              "unread" -> "همهٔ گفتگوها خوانده شده‌اند"
                              "groups" -> "گروه‌هایت اینجا نمایش داده می‌شوند"
                              "channels" -> "کانال‌هایت اینجا نمایش داده می‌شوند"
                              else -> "با دکمهٔ مداد، اولین گفتگو را شروع کن"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                          )
                      }
                    }
                  items(vm.chats, key = { it.optLong("id") }) { c ->
                    var menu by remember(c.optLong("id")) { mutableStateOf(false) }
                    var confirmAction by remember(c.optLong("id")) { mutableStateOf<String?>(null) }
                    Box {
                      ChatTile(vm, c, onLongClick = { menu = true }) { vm.openChat(c) }
                      DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                          text = {
                            Text(if (c.optBoolean("pinned")) "برداشتن سنجاق" else "سنجاق کردن گفتگو")
                          },
                          leadingIcon = {
                            Icon(painterResource(R.drawable.ic_pin), contentDescription = null)
                          },
                          onClick = {
                            menu = false
                            vm.togglePinChat(c)
                          },
                        )
                        DropdownMenuItem(
                          text = { Text("پاک کردن تاریخچه برای من") },
                          leadingIcon = {
                            Icon(painterResource(R.drawable.ic_delete), contentDescription = null)
                          },
                          onClick = {
                            menu = false
                            confirmAction = "clear"
                          },
                        )
                        if (c.text("kind") == "direct")
                          DropdownMenuItem(
                            text = { Text("حذف گفتگو برای من") },
                            leadingIcon = {
                              Icon(painterResource(R.drawable.ic_delete), contentDescription = null)
                            },
                            onClick = {
                              menu = false
                              confirmAction = "delete"
                            },
                          )
                      }
                      when (confirmAction) {
                        "clear" ->
                          ConfirmDialog(
                            title = "پاک کردن تاریخچه؟",
                            text = "همهٔ پیام‌ها فقط برای تو پاک می‌شوند؛ طرف مقابل همچنان آن‌ها را می‌بیند.",
                            confirmLabel = "پاک کن",
                            onDismiss = { confirmAction = null },
                          ) { vm.clearHistory(c) }
                        "delete" ->
                          ConfirmDialog(
                            title = "حذف گفتگو برای من؟",
                            text = "گفتگو و تاریخچه‌اش فقط برای تو حذف می‌شود؛ طرف مقابل همچنان آن را دارد. با پیام تازه دوباره ظاهر می‌شود.",
                            confirmLabel = "حذف کن",
                            onDismiss = { confirmAction = null },
                          ) { vm.deleteChatSelf(c) }
                      }
                    }
                  }
                }
              }
            }
          1 -> StoriesScreen(vm)
          2 -> {
            LaunchedEffect(Unit) { vm.loadExplore() }
            var exploreQuery by remember { mutableStateOf(vm.exploreQuery) }
            var exploreKind by remember { mutableStateOf(vm.exploreKind) }
            LaunchedEffect(exploreQuery, exploreKind) {
              vm.exploreQuery = exploreQuery
              vm.exploreKind = exploreKind
              kotlinx.coroutines.delay(300)
              vm.loadExplore()
            }
            val exploreState = rememberLazyListState()
            InfiniteScrollEffect(exploreState, vm.explore.size) { vm.loadExplore(true) }
            val shownExplore = vm.explore
            Column(Modifier.fillMaxSize()) {
              Text("اکسپلور", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
              TextField(value = exploreQuery, onValueChange = { exploreQuery = it }, placeholder = { Text("جستجوی کانال و گروه") }, leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) }, singleLine = true, shape = RoundedCornerShape(14.dp), colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
              Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("all" to "همه", "channel" to "کانال‌ها", "group" to "گروه‌ها").forEach { (key, label) ->
                  FilterChip(selected = exploreKind == key, onClick = { exploreKind = key }, label = { Text(label) }, colors = signalChipColors())
                }
              }
              if (shownExplore.isEmpty())
                Text("چیزی پیدا نشد.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp))
              LazyColumn(state = exploreState, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(shownExplore, key = { it.optLong("id") }) { c ->
                  ChatTile(vm, c) { vm.join(c.text("slug")) }
                }
              }
            }
          }
          3 -> ContactsScreen(vm)
          4 -> ProfileScreen(vm, onAdmin, themeMode, onTheme)
        }
      }
      // The bar leaves with the keyboard instead of riding on top of
      // it or hiding underneath it; content above already ends at the
      // keyboard via imePadding, so nothing is covered either way.
      AnimatedVisibility(
        visible = !imeVisible,
        enter = expandVertically(expandFrom = Alignment.Bottom) + fadeIn(),
        exit = shrinkVertically(shrinkTowards = Alignment.Bottom) + fadeOut(),
      ) {
        BaamBottomNavigation(tab) { tab = it }
      }
    }
    if (tab == 0 && !imeVisible)
      FloatingActionButton(
        onClick = { create = true },
        containerColor = SignalBlue,
        contentColor = Color.White,
        shape = RoundedCornerShape(18.dp),
        // Same inset + reserved height as the bar itself, so the FAB
        // always clears it by exactly 12.dp in every nav-bar mode.
        modifier =
          Modifier.align(Alignment.BottomEnd)
            .windowInsetsPadding(bottomSafeInsets())
            .padding(end = 20.dp, bottom = BottomNavReservedHeight + 12.dp),
      ) {
        Icon(painterResource(R.drawable.ic_edit), contentDescription = "گفتگوی تازه")
      }
  }
  declineInvite?.let { inv ->
    ConfirmDialog(
      title = "رد دعوت؟",
      text = "دعوت به این گفتگو رد می‌شود.",
      confirmLabel = "رد دعوت",
      onDismiss = { declineInvite = null },
    ) {
      vm.answer(inv, false)
    }
  }
  if (create) CreateChatDialog(vm, onDismiss = { create = false })
}


@Composable
fun UserPreviewCard(vm: MessengerViewModel, user: JSONObject) {
  Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
    Row(
      Modifier.fillMaxWidth().padding(14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Avatar(vm, user.text("name"), user.optLong("avatar_id"), 56)
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(user.text("name"), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Badge(user.text("badge"))
        }
        UsernameText(user.text("username"))
        Text(
          presenceLabel(user.optBoolean("online"), user.text("last_seen_at")),
          color = if (user.optBoolean("online")) Color(0xFF2E9E5B) else MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodySmall,
        )
        if (user.text("bio").isNotBlank())
          Text(user.text("bio"), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
    }
  }
}

@Composable
fun CreateChatDialog(vm: MessengerViewModel, onDismiss: () -> Unit) {
  var kind by remember { mutableStateOf("direct") }
  var title by remember { mutableStateOf("") }
  var slug by remember { mutableStateOf("") }
  var identity by remember { mutableStateOf("") }
  var public by remember { mutableStateOf(false) }
  var preview by remember { mutableStateOf<JSONObject?>(null) }
  var previewState by remember { mutableStateOf("") }
  LaunchedEffect(kind, identity) {
    preview = null
    if (kind != "direct" || identity.isBlank()) {
      previewState = ""
      return@LaunchedEffect
    }
    previewState = "loading"
    kotlinx.coroutines.delay(450)
    val found =
      runCatching {
          vm.api.json(
            "GET",
            "/users/lookup?identity=" + android.net.Uri.encode(identity.trim()),
          )
        }
        .getOrNull()
    if (found == null) previewState = "notfound"
    else {
      preview = found
      previewState = "found"
    }
  }
  val slugAvailability =
    if (kind != "direct") rememberAvailability(vm, "conversation", slug)
    else AvailabilityCheck()
  val slugTaken = slugAvailability.error
  val slugError =
    if (kind != "direct" && (public || slug.isNotBlank()) && !isValidUsernameId(slug))
      UsernameIdErrorFa
    else slugTaken
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    title = { Text("گفتگوی تازه") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf("direct" to "خصوصی", "group" to "گروه", "channel" to "کانال").forEach { (k, n) ->
            FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(n) }, colors = signalChipColors())
          }
        }
        if (kind == "direct") {
          Field(identity, { identity = it }, "ایمیل یا آیدی کاربر")
          when (previewState) {
            "notfound" ->
              Text(
                "کاربری با این ایمیل یا آیدی پیدا نشد.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
              )
            "found" -> preview?.let { UserPreviewCard(vm, it) }
          }
          if (preview != null)
            Text(
              "قبل از شروع گفتگو، مشخصات کاربر را بررسی کن؛ هنوز گفتگویی ساخته نشده است.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        else {
          Field(title, { title = it }, "عنوان")
          Field(slug, { slug = it }, "آیدی انگلیسی؛ ۳ تا ۳۲ کاراکتر", error = slugError)
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(public, { public = it }, colors = signalCheckboxColors())
            Text("عمومی")
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          if (slugError == null && !slugAvailability.checking) {
            if (kind == "direct") {
              preview?.let { vm.openPendingDirect(it, identity.trim()) }
            } else {
              vm.create(kind, title, slug, if (public) "public" else "private", identity)
            }
            onDismiss()
          }
        },
        enabled =
          slugError == null && !slugAvailability.checking && (kind != "direct" || preview != null),
        shape = RoundedCornerShape(20.dp),
        colors = signalButtonColors(),
      ) {
        Text(if (kind == "direct") "شروع گفتگو" else "ایجاد")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
  )
}

@Composable
fun ContactsScreen(vm: MessengerViewModel) {
  var identity by remember { mutableStateOf("") }
  var deleteTarget by remember { mutableStateOf<JSONObject?>(null) }
  var previewTarget by remember { mutableStateOf<JSONObject?>(null) }
  var contactSearch by remember { mutableStateOf(vm.contactsQuery) }
  LaunchedEffect(Unit) { vm.loadContacts() }
  LaunchedEffect(contactSearch) {
    vm.contactsQuery = contactSearch
    kotlinx.coroutines.delay(300)
    vm.loadContacts()
  }
  Column(Modifier.padding(horizontal = 16.dp)) {
    Field(contactSearch, { contactSearch = it }, "جستجوی مخاطب با نام یا @آیدی")
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Box(Modifier.weight(1f)) { Field(identity, { identity = it }, "افزودن با ایمیل یا آیدی") }
      Spacer(Modifier.width(8.dp))
      FilledIconButton(
        onClick = {
          vm.addContact(identity)
          identity = ""
        },
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = SignalBlue, contentColor = Color.White),
      ) {
        Icon(painterResource(R.drawable.ic_add), contentDescription = "افزودن مخاطب", tint = Color.White)
      }
    }
    Spacer(Modifier.height(8.dp))
    val contactsState = rememberLazyListState()
    InfiniteScrollEffect(contactsState, vm.contacts.size) { vm.loadContacts(true) }
    LazyColumn(
      state = contactsState,
      modifier = Modifier.fillMaxWidth(),
      contentPadding = PaddingValues(bottom = 12.dp),
    ) {
      items(vm.contacts, key = { it.optLong("id") }) { u ->
        Row(
          Modifier.fillMaxWidth()
            .clickable { previewTarget = u }
            .padding(vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Avatar(vm, u.text("name"), u.optLong("avatar_id"), 52)
          Spacer(Modifier.width(14.dp))
          Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              Text(u.text("name"), style = MaterialTheme.typography.titleMedium)
              Spacer(Modifier.width(6.dp))
              Badge(u.text("badge"))
            }
            UsernameText(u.text("username"), color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          IconButton(onClick = { deleteTarget = u }) {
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
    }
  }
  previewTarget?.let { u ->
    AlertDialog(
      onDismissRequest = { previewTarget = null },
      shape = RoundedCornerShape(28.dp),
      title = { Text("گفتگوی خصوصی تازه") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          UserPreviewCard(vm, u)
          Text(
            "با شروع گفتگو، صفحهٔ چت باز می‌شود و تا پیام نفرستی چیزی برای کاربر ارسال نمی‌شود.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      },
      confirmButton = {
        Button(
          onClick = {
            previewTarget = null
            vm.openPendingDirect(u, u.text("username"))
          },
          shape = RoundedCornerShape(20.dp),
          colors = signalButtonColors(),
        ) {
          Text("شروع گفتگو")
        }
      },
      dismissButton = { TextButton(onClick = { previewTarget = null }) { Text("انصراف") } },
    )
  }
  deleteTarget?.let { u ->
    ConfirmDialog(
      title = "حذف مخاطب؟",
      text = "«${u.text("name")}» از مخاطبان تو حذف می‌شود. گفتگوهای قبلی پاک نمی‌شوند.",
      confirmLabel = "حذف مخاطب",
      onDismiss = { deleteTarget = null },
    ) {
      vm.launch {
        if (u.optLong("id") > 0) vm.api.call("DELETE", "/contacts/${u.optLong("id")}")
        vm.contacts = vm.api.list("/contacts")
        vm.error = "مخاطب حذف شد ✓"
      }
    }
  }
}

@Composable
fun ProfileScreen(vm: MessengerViewModel, onAdmin: () -> Unit, themeMode: String = "system", onTheme: (String) -> Unit = {}) {
  val user = vm.me?.optJSONObject("user") ?: return
  var name by remember(user.text("name")) { mutableStateOf(user.text("name")) }
  var username by remember(user.text("username")) { mutableStateOf(user.text("username")) }
  var bio by remember(user.text("bio")) { mutableStateOf(user.text("bio")) }
  var invites by
    remember(user.optBoolean("allow_invites")) { mutableStateOf(user.optBoolean("allow_invites")) }
  var confirmLogout by remember { mutableStateOf(false) }
  var confirmClearCache by remember { mutableStateOf(false) }
  var cacheTick by remember { mutableIntStateOf(0) }
  val cacheContext = androidx.compose.ui.platform.LocalContext.current
  var notificationsOn by
    remember { mutableStateOf(notificationsEnabled(cacheContext)) }
  val notificationPermission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
  val cacheSize =
    remember(cacheTick) {
      fun dirSize(f: java.io.File?): Long =
        f?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
      dirSize(cacheContext.cacheDir) + dirSize(cacheContext.externalCacheDir)
    }
  var confirmDeletePhoto by remember { mutableStateOf(false) }
  var editing by remember { mutableStateOf(false) }
  var showPassword by remember { mutableStateOf(false) }
  var profileMessage by remember { mutableStateOf("") }
  var profileError by remember { mutableStateOf("") }
  var passwordMessage by remember { mutableStateOf("") }
  var passwordError by remember { mutableStateOf("") }
  var oldPassword by remember { mutableStateOf("") }
  var newPassword by remember { mutableStateOf("") }
  var confirmPassword by remember { mutableStateOf("") }
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
      it?.let { u -> vm.setProfileAvatar(u) }
    }
  if (editing) {
    BackHandler { editing = false }
    val usernameAvailability =
      rememberAvailability(vm, "user", username, current = user.text("username"))
    val usernameError =
      if (!isValidUsernameId(username)) UsernameIdErrorFa else usernameAvailability.error
    Column(
      Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { editing = false }) { Text("→", style = MaterialTheme.typography.titleLarge) }
        Column {
          Text("ویرایش پروفایل", style = MaterialTheme.typography.headlineSmall)
          Text("نام، آیدی و بیوی خودت را تغییر بده", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
      }
      Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Avatar(vm, user.text("name"), user.optLong("avatar_id"), 104)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilledTonalButton(onClick = { picker.launch(arrayOf("image/*")) }, shape = RoundedCornerShape(20.dp)) { Text("تغییر عکس") }
          OutlinedButton(onClick = { confirmDeletePhoto = true }, shape = RoundedCornerShape(20.dp)) { Text("حذف عکس") }
        }
      }
      Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Field(name, { name = it }, "نام نمایشی")
          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Field(username, { username = it }, "آیدی (@ سمت چپ)", error = usernameError)
          }
          Field(bio, { if (it.length <= 200) bio = it }, "بیو")
          Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
              Text("اجازه دریافت دعوت", style = MaterialTheme.typography.bodyLarge)
              Text("دیگران بتوانند تو را به گروه و کانال دعوت کنند", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Switch(invites, { invites = it }, colors = signalSwitchColors())
          }
        }
      }
      if (profileError.isNotEmpty())
        Text(profileError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
      Button(
        onClick = {
          if (usernameError != null || usernameAvailability.checking)
            return@Button
          profileMessage = ""; profileError = ""
          vm.launch {
            try {
              vm.api.call("PATCH", "/me", obj("name" to name, "username" to normalizeUsernameId(username), "allow_invites" to invites, "bio" to bio))
              vm.me = vm.api.json("GET", "/me")
              android.widget.Toast.makeText(cacheContext, "پروفایل با موفقیت ذخیره شد ✓", android.widget.Toast.LENGTH_SHORT).show()
              editing = false
            } catch (e: Throwable) {
              profileError = "ذخیرهٔ پروفایل انجام نشد: " + (e.message ?: "خطا")
            }
          }
        },
        enabled = usernameError == null && !usernameAvailability.checking,
        modifier = Modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(27.dp),
        colors = signalButtonColors(),
      ) { Text("ذخیره تغییرات") }
    }
    if (confirmDeletePhoto)
      ConfirmDialog(title = "حذف عکس پروفایل؟", text = "عکس پروفایل تو حذف می‌شود و حرف اول نامت نمایش داده می‌شود.", confirmLabel = "حذف عکس", onDismiss = { confirmDeletePhoto = false }) {
        vm.launch { vm.api.call("DELETE", "/me/avatar"); vm.me = vm.api.json("GET", "/me"); vm.error = "عکس پروفایل حذف شد ✓" }
      }
    return
  }
  Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Surface(shape = RoundedCornerShape(32.dp), shadowElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
      Column(
        Modifier.background(Brush.verticalGradient(listOf(SignalBlue.copy(alpha = 0.20f), MaterialTheme.colorScheme.surfaceVariant))).padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(Modifier.clip(CircleShape).background(SignalBlue.copy(alpha = 0.25f)).padding(4.dp)) {
          Avatar(vm, user.text("name"), user.optLong("avatar_id"), 112)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
          Text(user.text("name"), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
          if (user.text("badge").isNotBlank()) { Spacer(Modifier.width(7.dp)); Badge(user.text("badge")) }
        }
        if (user.text("username").isNotBlank())
          Surface(shape = RoundedCornerShape(999.dp), color = SignalBlue.copy(alpha = 0.16f), modifier = Modifier.clickable {
            val clipboard = cacheContext.getSystemService(android.content.ClipboardManager::class.java)
            clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("username", "@" + user.text("username")))
            vm.error = "آیدی کپی شد ✓"
          }) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
              Text("@" + user.text("username"), color = SignalBlue, style = MaterialTheme.typography.titleMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
          }
        Text(user.text("email"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        if (user.text("bio").isNotBlank())
          Text(user.text("bio"), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().clickable {
            val clipboard = cacheContext.getSystemService(android.content.ClipboardManager::class.java)
            clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("bio", user.text("bio")))
            vm.error = "بیو کپی شد ✓"
          }.padding(vertical = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilledTonalButton(onClick = { picker.launch(arrayOf("image/*")) }, shape = RoundedCornerShape(20.dp)) { Text("تغییر عکس") }
          OutlinedButton(onClick = { confirmDeletePhoto = true }, shape = RoundedCornerShape(20.dp)) { Text("حذف عکس") }
        }
      }
    }
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
      Column {
        ProfileMenuRow("✏️", "ویرایش پروفایل", "نام، آیدی و بیو") { editing = true }
        HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
        ProfileMenuRow("🔐", "تغییر رمز عبور", "رمز فعلی و رمز تازه") { passwordMessage = ""; passwordError = ""; showPassword = true }
        if (vm.isAdmin) {
          HorizontalDivider(Modifier.padding(start = 56.dp), color = MaterialTheme.colorScheme.outlineVariant)
          ProfileMenuRow("🛠️", "پنل مدیریت", "کاربران، نقش‌ها و گزارش‌ها") { onAdmin() }
        }
      }
    }
    Text(
      "دریافت بدون فایربیس با اتصال زنده و بررسی دوره‌ای انجام می‌شود. در حالت توقف اجباری یا محدودیت باتری، اعلان فوری تضمین نمی‌شود.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // Appearance, like CCloud Android: system / light / dark, persisted.
    Text("تنظیمات برنامه", style = MaterialTheme.typography.titleMedium)
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
      Row(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Text("🔔  اعلان‌ها", style = MaterialTheme.typography.bodyLarge)
          Text(
            if (notificationsOn) "اعلان پیام‌های جدید روشن است" else "اعلان پیام‌های جدید خاموش است",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
          )
        }
        Switch(
          notificationsOn,
          {
            notificationsOn = it
            setNotificationsEnabled(cacheContext, it)
            if (it && Build.VERSION.SDK_INT >= 33)
              notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            vm.error = if (it) "اعلان‌ها روشن شد ✓" else "اعلان‌ها خاموش شد"
          },
          colors = signalSwitchColors(),
        )
      }
    }
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
      Row(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Text("🔊  صدای گفتگو", style = MaterialTheme.typography.bodyLarge)
          Text(
            if (vm.chatSoundEnabled) "برای پیام‌های ورودی صدای ملایم پخش می‌شود" else "صدای پیام‌های ورودی خاموش است",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
          )
        }
        Switch(
          vm.chatSoundEnabled,
          { vm.updateChatSoundEnabled(it) },
          colors = signalSwitchColors(),
        )
      }
    }
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
      Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("🎨  ظاهر برنامه", style = MaterialTheme.typography.bodyLarge)
        Text("تم روشن، تیره یا هماهنگ با دستگاه", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      listOf("system" to "دستگاه", "light" to "روشن", "dark" to "تیره").forEach { (mode, label) ->
        FilterChip(
          selected = themeMode == mode,
          onClick = { onTheme(mode) },
          label = { Text(label) },
          colors = signalChipColors(),
        )
      }
    }
      }
    }
    Text("حافظهٔ موقت", style = MaterialTheme.typography.titleMedium)
    Surface(
      shape = RoundedCornerShape(24.dp),
      color = MaterialTheme.colorScheme.surfaceVariant,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Text("🧹  داده‌های موقت (کش)", style = MaterialTheme.typography.bodyLarge)
          Text(
            "حجم فعلی: ${fileSizeLabel(cacheSize)}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
          )
        }
        Button(
          onClick = { confirmClearCache = true },
          enabled = cacheSize > 0,
          shape = RoundedCornerShape(20.dp),
          colors = signalButtonColors(),
        ) {
          Text("پاک‌سازی")
        }
      }
    }
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
      Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("ℹ️", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
          Text("نسخهٔ برنامه", style = MaterialTheme.typography.bodyLarge)
          Text("بام " + BuildConfig.VERSION_NAME, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
          Text(BuildConfig.VERSION_NAME, color = SignalBlue, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
        }
      }
    }
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f), modifier = Modifier.fillMaxWidth().clickable { confirmLogout = true }) {
      Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("🚪", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
          Text("خروج از حساب", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
          Text("برای ورود دوباره به ایمیل و رمز عبور نیاز داری", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Text("‹", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
  if (showPassword)
    AlertDialog(
      onDismissRequest = { showPassword = false },
      shape = RoundedCornerShape(28.dp),
      title = { Text("تغییر رمز عبور") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Field(oldPassword, { oldPassword = it }, "رمز فعلی", keyboardType = androidx.compose.ui.text.input.KeyboardType.Password)
          Field(newPassword, { newPassword = it }, "رمز تازه؛ حداقل ۱۰ کاراکتر", keyboardType = androidx.compose.ui.text.input.KeyboardType.Password)
          Field(confirmPassword, { confirmPassword = it }, "تکرار رمز تازه", keyboardType = androidx.compose.ui.text.input.KeyboardType.Password)
          if (newPassword.isNotEmpty() && newPassword != confirmPassword)
            Text("رمز تازه و تکرارش یکی نیستند", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
          if (passwordError.isNotEmpty())
            Text(passwordError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
          if (passwordMessage.isNotEmpty())
            Text(passwordMessage, color = SignalBlue, style = MaterialTheme.typography.bodyMedium)
        }
      },
      confirmButton = {
        Button(
          onClick = {
            passwordMessage = ""; passwordError = ""
            vm.launch {
              try {
                vm.api.call("PATCH", "/me", obj("old_password" to oldPassword, "password" to newPassword))
                oldPassword = ""; newPassword = ""; confirmPassword = ""
                passwordMessage = "رمز عبور با موفقیت تغییر کرد؛ دوباره وارد شو ✓"
                android.widget.Toast.makeText(cacheContext, passwordMessage, android.widget.Toast.LENGTH_LONG).show()
                showPassword = false
                vm.logout()
              } catch (e: Throwable) {
                passwordError = "تغییر رمز انجام نشد: " + (e.message ?: "خطا")
              }
            }
          },
          enabled = oldPassword.isNotEmpty() && newPassword.length >= 10 && newPassword == confirmPassword,
          shape = RoundedCornerShape(20.dp),
          colors = signalButtonColors(),
        ) { Text("تغییر رمز") }
      },
      dismissButton = { TextButton(onClick = { showPassword = false }) { Text("انصراف") } },
    )
  if (confirmLogout)
    ConfirmDialog(
      title = "خروج از حساب؟",
      text = "از حساب خود خارج می‌شوی و برای ورود دوباره به ایمیل و رمز عبور نیاز داری.",
      confirmLabel = "خروج",
      onDismiss = { confirmLogout = false },
    ) {
      vm.logout()
    }
  if (confirmClearCache)
    ConfirmDialog(
      title = "پاک‌سازی حافظهٔ موقت؟",
      text =
        "داده‌های موقت به حجم ${fileSizeLabel(cacheSize)} حذف می‌شوند. پیام‌ها و حساب تو حذف نمی‌شوند.",
      confirmLabel = "پاک‌سازی",
      onDismiss = { confirmClearCache = false },
    ) {
      vm.launch {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
          listOf(cacheContext.cacheDir, cacheContext.externalCacheDir).forEach { dir ->
            dir?.listFiles()?.forEach { it.deleteRecursively() }
          }
        }
        cacheTick++
        vm.error = "حافظهٔ موقت پاک‌سازی شد ✓"
      }
    }
  if (confirmDeletePhoto)
    ConfirmDialog(
      title = "حذف عکس پروفایل؟",
      text = "عکس پروفایل تو حذف می‌شود و حرف اول نامت نمایش داده می‌شود.",
      confirmLabel = "حذف عکس",
      onDismiss = { confirmDeletePhoto = false },
    ) {
      vm.launch {
        vm.api.call("DELETE", "/me/avatar")
        vm.me = vm.api.json("GET", "/me")
        vm.error = "عکس پروفایل حذف شد ✓"
      }
    }
}


@Composable
fun ProfileMenuRow(icon: String, title: String, subtitle: String, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 16.dp, vertical = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Surface(shape = CircleShape, color = SignalBlue.copy(alpha = 0.14f)) {
      Text(icon, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp))
    }
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.bodyLarge)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text("‹", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}
