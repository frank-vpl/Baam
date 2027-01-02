package org.baam.messenger

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.time.LocalDate
import org.json.JSONObject


/** Result of [rememberAvailability]: inline error plus pending state. */
data class AvailabilityCheck(val error: String? = null, val checking: Boolean = false)

private val availabilityIdRegex = Regex("^[a-z][a-z0-9_]{2,31}$")

/** Canonical username/slug: trim, drop leading @, lowercase (Sami -> sami). */
fun normalizeUsernameId(value: String): String =
  value.trim().trimStart('@').trim().lowercase()

fun isValidUsernameId(value: String): Boolean =
  availabilityIdRegex.matches(normalizeUsernameId(value))

const val UsernameIdErrorFa =
  "آیدی معتبر نیست: ۳ تا ۳۲ کاراکتر انگلیسی، شروع با حرف و فقط حرف، عدد یا _؛ حروف بزرگ خودکار کوچک می‌شوند"

/**
 * Debounced username/slug availability check. IDs are unique across users,
 * groups and channels, so both namespaces are always queried — an account's
 * ID cannot be reused for a group/channel and vice versa. [kind] ("user" or
 * "conversation") only decides which namespace is asked first. Returns the
 * inline Persian "already taken" error, and reports [AvailabilityCheck.checking]
 * from the moment a changed, valid ID is typed until its result arrives, so
 * callers can keep submit blocked in the meantime. An unchanged ID (editing
 * your own profile / group / channel) needs no check.
 */
@Composable
fun rememberAvailability(
  vm: MessengerViewModel,
  kind: String,
  value: String,
  current: String = "",
  server: String? = null,
): AvailabilityCheck {
  val v = normalizeUsernameId(value)
  val currentId = normalizeUsernameId(current)
  val needsCheck = v.isNotEmpty() && v != currentId && availabilityIdRegex.matches(v)
  // Last completed result, keyed by everything it was checked against, so a
  // stale result for an older value never unblocks or errors the new one.
  var result by
    remember(kind) { mutableStateOf<Triple<String, String, String?>?>(null) }
  var resultError by remember(kind) { mutableStateOf<String?>(null) }
  LaunchedEffect(v, currentId, server) {
    if (!needsCheck) return@LaunchedEffect
    kotlinx.coroutines.delay(500)
    var taken = false
    for (checkKind in listOf(kind, "user", "conversation").distinct()) {
      val available =
        try {
          vm.api.availability(checkKind, v, server)
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (_: Throwable) {
          null // network failure: stay fail-open, the server still rejects dupes
        }
      if (available == false) {
        taken = true
        break
      }
    }
    resultError =
      if (taken) "این آیدی قبلاً توسط کاربر، گروه یا کانال دیگری گرفته شده است" else null
    result = Triple(v, currentId, server)
  }
  if (!needsCheck) return AvailabilityCheck()
  val checked = result == Triple(v, currentId, server)
  return AvailabilityCheck(
    error = if (checked) resultError else null,
    checking = !checked,
  )
}

/** Primary (Signal blue) button colors with guaranteed white text in both themes. */
@Composable
fun signalButtonColors() =
  ButtonDefaults.buttonColors(
    containerColor = SignalBlue,
    contentColor = Color.White,
    disabledContainerColor = SignalBlue.copy(alpha = 0.45f),
    disabledContentColor = Color.White.copy(alpha = 0.85f),
  )

/** Selected chips: blue fill, white label/icon — readable in dark and light. */
@Composable
fun signalChipColors() =
  FilterChipDefaults.filterChipColors(
    selectedContainerColor = SignalBlue,
    selectedLabelColor = Color.White,
    selectedLeadingIconColor = Color.White,
  )

@Composable
fun signalSwitchColors() =
  SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = IosGreen,
    checkedBorderColor = IosGreen,
  )

@Composable
fun signalCheckboxColors() =
  CheckboxDefaults.colors(checkedColor = SignalBlue, checkmarkColor = Color.White)

/** Shared confirmation gate for every destructive or sensitive action. */
@Composable
fun ConfirmDialog(
  title: String,
  text: String,
  confirmLabel: String,
  danger: Boolean = true,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(24.dp),
    title = { Text(title, fontWeight = FontWeight.Bold) },
    text = { Text(text) },
    confirmButton = {
      Button(
        onClick = {
          onConfirm()
          onDismiss()
        },
        shape = RoundedCornerShape(20.dp),
        colors =
          if (danger)
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.error,
              contentColor = MaterialTheme.colorScheme.onError,
            )
          else signalButtonColors(),
      ) {
        Text(confirmLabel)
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
  )
}

/** Round, soft-surface icon action used by the modern top bar. */
@Composable
fun RoundIconButton(icon: Int, description: String, onClick: () -> Unit) {
  FilledIconButton(
    onClick = onClick,
    colors =
      IconButtonDefaults.filledIconButtonColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
        contentColor = SignalBlue,
      ),
    modifier = Modifier.size(40.dp),
  ) {
    Icon(painterResource(icon), contentDescription = description, modifier = Modifier.size(21.dp))
  }
}

/** آنلاین / آخرین بازدید امروز ۱۴:۳۰ / دیروز / تاریخ, device timezone. */
/** Reaction palette; admins may restrict a group/channel to a subset,
 *  including the rude ones at the end. */
val ReactionPalette =
  listOf(
    "❤", "👍", "👎", "😂", "😮", "😢", "😡", "🔥", "🎉", "👏", "🙏", "😍",
    "🤔", "👀", "💯", "🫡", "😴", "🤯", "🥳", "😎", "🤝", "✌️", "🫶", "💔",
    "🖕", "🤬", "💩", "🤡", "🐷", "🍆", "🖕🏻", "👊",
  )

fun allowedReactions(chat: JSONObject?): List<String> {
  val raw = chat?.text("allowed_reactions").orEmpty()
  if (raw.isBlank()) return ReactionPalette
  val parsed =
    runCatching {
        val a = org.json.JSONArray(raw)
        (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
      }
      .getOrDefault(emptyList())
  return parsed.ifEmpty { ReactionPalette }
}

/** Infinite scroll: auto-load the next page near the end of a lazy list. */
@Composable
fun InfiniteScrollEffect(state: LazyListState, itemCount: Int, onLoadMore: () -> Unit) {
  val currentOnLoadMore by rememberUpdatedState(onLoadMore)
  val currentCount by rememberUpdatedState(itemCount)
  LaunchedEffect(state) {
    var wasNearEnd = false
    snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
      .collect { last ->
        val nearEnd = currentCount > 0 && last >= currentCount - 5
        if (nearEnd && !wasNearEnd) currentOnLoadMore()
        wasNearEnd = nearEnd
      }
  }
}

/**
 * @username is always physical-left and LTR, even inside the RTL layout:
 * the @ stays glued to the left edge and the name reads left-to-right.
 */
@Composable
fun UsernameText(
  username: String,
  color: Color = SignalBlue,
  style: TextStyle = MaterialTheme.typography.bodySmall,
) {
  if (username.isBlank()) return
  Text(
    "@$username",
    color = color,
    style = style.copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Left),
    textAlign = TextAlign.Left,
    modifier = Modifier.fillMaxWidth(),
  )
}

/** Telegram-style compact count: 999, 1k, 3.6k, 12k, 1.2M. */
fun compactCount(count: Long): String {
  fun scaled(value: Double, suffix: String): String {
    val text = if (value >= 100) "%.0f".format(java.util.Locale.US, value)
      else "%.1f".format(java.util.Locale.US, value).removeSuffix(".0")
    return text + suffix
  }
  return when {
    count < 1000 -> count.toString()
    count < 1_000_000 -> scaled(count / 1000.0, "k")
    else -> scaled(count / 1_000_000.0, "M")
  }
}

fun presenceLabel(online: Boolean, lastSeenRaw: String): String {
  if (online) return "آنلاین"
  val seen = parseServerTime(lastSeenRaw) ?: return "آفلاین"
  val minutes =
    java.time.Duration.between(seen, java.time.ZonedDateTime.now()).toMinutes()
  return when {
    minutes < 2 -> "آنلاین"
    minutes < 60 -> "آخرین بازدید $minutes دقیقه پیش"
    seen.toLocalDate() == LocalDate.now() -> "آخرین بازدید امروز ${timeLabel(lastSeenRaw)}"
    seen.toLocalDate() == LocalDate.now().minusDays(1) ->
      "آخرین بازدید دیروز ${timeLabel(lastSeenRaw)}"
    else -> "آخرین بازدید ${dateLabel(lastSeenRaw)}"
  }
}

/** Short human snippet of a message, for quotes and previews. */
fun messageSnippet(m: JSONObject): String {
  val text = m.text("body").ifBlank { m.text("caption") }
  if (text.isNotBlank()) return if (text.length > 240) text.take(240).trimEnd() + "…" else text
  return when (m.text("kind")) {
    "image" -> "🖼 عکس"
    "video" -> "🎬 ویدیو"
    "voice" -> "🎤 پیام صوتی"
    "music" -> "🎵 موسیقی"
    "document" -> "📄 فایل"
    "location" -> "📍 موقعیت مکانی"
    "poll" -> "📊 نظرسنجی"
    else -> "پیام"
  }
}

private val monthNames =
  listOf(
    "ژانویه", "فوریه", "مارس", "آوریل", "مه", "ژوئن",
    "ژوئیه", "اوت", "سپتامبر", "اکتبر", "نوامبر", "دسامبر",
  )

/** "2027-01-01T…" -> امروز / دیروز / ۱ ژانویهٔ ۲۰۲۷ */
fun dateLabel(raw: String): String {
  // Convert the UTC server timestamp to the device timezone first.
  val date = parseServerTime(raw)?.toLocalDate()
    ?: runCatching { LocalDate.parse(raw.take(10)) }.getOrNull() ?: return ""
  val today = LocalDate.now()
  return when (date) {
    today -> "امروز"
    today.minusDays(1) -> "دیروز"
    else -> "${date.dayOfMonth} ${monthNames[date.monthValue - 1]} ${date.year}"
  }
}

@Composable
fun DateSeparator(raw: String) {
  val label = dateLabel(raw)
  if (label.isBlank()) return
  Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = MaterialTheme.colorScheme.surfaceVariant,
      shadowElevation = 1.dp,
    ) {
      Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
      )
    }
  }
}


val reportCategories =
  listOf(
    "spam" to "اسپم و تبلیغات",
    "harassment" to "آزار و توهین",
    "sexual" to "محتوای جنسی",
    "violence" to "خشونت و تهدید",
    "scam" to "کلاهبرداری",
    "copyright" to "نقض کپی‌رایت",
    "other" to "سایر",
  )

fun reportCategoryLabel(key: String) =
  reportCategories.firstOrNull { it.first == key }?.second ?: "سایر"

/** Report form: pick a category and optionally write a custom message. */
@Composable
fun ReportDialog(
  title: String,
  onDismiss: () -> Unit,
  onSubmit: (String, String) -> Unit,
) {
  var category by remember { mutableStateOf("") }
  var reason by remember { mutableStateOf("") }
  val valid = category.isNotBlank() && (category != "other" || reason.isNotBlank())
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    title = { Text(title, fontWeight = FontWeight.Bold) },
    text = {
      Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Text(
          "دسته‌بندی گزارش را انتخاب کن؛ اگر خواستی پیام دلخواه هم بنویس.",
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium,
        )
        reportCategories.chunked(2).forEach { row ->
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (key, label) ->
              FilterChip(
                selected = category == key,
                onClick = { category = key },
                label = { Text(label) },
                colors = signalChipColors(),
                modifier = Modifier.weight(1f),
              )
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
          }
        }
        OutlinedTextField(
          value = reason,
          onValueChange = { reason = it },
          label = { Text(if (category == "other") "پیام دلخواه (الزامی)" else "پیام دلخواه (اختیاری)") },
          placeholder = { Text("توضیح بیشتری برای مدیران…") },
          minLines = 2,
          maxLines = 5,
          shape = RoundedCornerShape(18.dp),
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onSubmit(category, reason.trim()); onDismiss() },
        enabled = valid,
        shape = RoundedCornerShape(20.dp),
        colors = signalButtonColors(),
      ) { Text("ارسال گزارش") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
  )
}

/**
 * Fullscreen image viewer: pinch zoom + pan, double-tap to zoom, close and
 * download actions. Back press dismisses (Dialog default).
 */
@Composable
fun ImageViewerDialog(
  vm: MessengerViewModel,
  media: JSONObject,
  onDownload: (JSONObject) -> Unit,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  var scale by remember { mutableFloatStateOf(1f) }
  var offset by remember { mutableStateOf(Offset.Zero) }
  val state = rememberTransformableState { zoomChange, panChange, _ ->
    scale = (scale * zoomChange).coerceIn(1f, 6f)
    offset = if (scale > 1f) offset + panChange else Offset.Zero
  }
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
      val imageRequest =
        remember(media.optLong("id"), vm.api.store.token) {
          ImageRequest.Builder(context)
            .data(vm.api.mediaUrl(media.optLong("id")))
            .addHeader("Authorization", "Bearer " + vm.api.store.token)
            .memoryCacheKey("media-${media.optLong("id")}-full")
            .diskCacheKey("media-${media.optLong("id")}")
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
        }
      AsyncImage(
        imageRequest,
        contentDescription = media.text("name").ifBlank { "عکس" },
        contentScale = ContentScale.Fit,
        modifier =
          Modifier.fillMaxSize()
            .graphicsLayer(
              scaleX = scale,
              scaleY = scale,
              translationX = offset.x,
              translationY = offset.y,
            )
            .transformable(state),
      )
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        FilledIconButton(
          onClick = onDismiss,
          colors =
            IconButtonDefaults.filledIconButtonColors(
              containerColor = Color.White.copy(alpha = 0.16f),
              contentColor = Color.White,
            ),
        ) {
          Icon(painterResource(R.drawable.ic_close), contentDescription = "بستن")
        }
        if (media.text("name").isNotBlank())
          Text(
            media.text("name"),
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
          )
        FilledIconButton(
          onClick = { onDownload(media) },
          colors =
            IconButtonDefaults.filledIconButtonColors(
              containerColor = Color.White.copy(alpha = 0.16f),
              contentColor = Color.White,
            ),
        ) {
          Icon(painterResource(R.drawable.ic_download), contentDescription = "دانلود عکس")
        }
      }
    }
  }
}

/**
 * Normalizes one list entry (story viewer, reaction viewer, reader) into a
 * plain user object. Tolerates a flat publicUser, a nested
 * user/reactor/viewer/profile object, and flat user_id-style fields, so the
 * profile UI does not depend on which shape the server picked.
 */
fun profileUserOf(entry: JSONObject): JSONObject {
  val nested =
    entry.optJSONObject("user")
      ?: entry.optJSONObject("reactor")
      ?: entry.optJSONObject("viewer")
      ?: entry.optJSONObject("profile")
  if (nested != null) return nested
  if (entry.text("name").isNotBlank() || entry.text("username").isNotBlank()) return entry
  return obj(
    "id" to
      listOf(entry.optLong("user_id"), entry.optLong("reactor_id"), entry.optLong("viewer_id"))
        .firstOrNull { it > 0 },
    "name" to entry.text("user_name").ifBlank { entry.text("reactor_name") },
    "username" to entry.text("user_username").ifBlank { entry.text("reactor_username") },
    "avatar_id" to entry.optLong("user_avatar_id"),
    "bio" to entry.text("bio"),
    "badge" to entry.text("badge"),
    "online" to entry.optBoolean("online"),
    "last_seen_at" to entry.text("last_seen_at"),
  )
}

/**
 * A user's profile as a modal: avatar, name, @username, presence and bio,
 * with a message button that opens (or creates locally) the direct chat.
 * Used from the story-viewers and reaction-viewers lists, where navigating
 * away to a full profile screen would lose the list underneath. Fresh
 * details are fetched by username when available, so a sparse list entry
 * still shows the full bio/presence.
 */
@Composable
fun UserProfileDialog(vm: MessengerViewModel, user: JSONObject, onDismiss: () -> Unit) {
  var profile by remember(user.optLong("id"), user.text("username")) { mutableStateOf(user) }
  LaunchedEffect(user.text("username")) {
    val username = user.text("username")
    if (username.isNotBlank()) {
      val fresh =
        runCatching {
            vm.api.json(
              "GET",
              "/users/lookup?identity=" + android.net.Uri.encode(username),
            )
          }
          .getOrNull()
      if (fresh != null && (fresh.optLong("id") == user.optLong("id") || user.optLong("id") <= 0))
        profile = fresh
    }
  }
  val isSelf = profile.optLong("id") > 0 && profile.optLong("id") == vm.userId
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    title = { Text("پروفایل", fontWeight = FontWeight.Bold) },
    text = {
      Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Avatar(
          vm,
          profile.text("name").ifBlank { profile.text("username") },
          profile.optLong("avatar_id"),
          96,
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            profile.text("name").ifBlank { profile.text("username") },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
          )
          Badge(profile.text("badge"))
        }
        if (profile.text("username").isNotBlank())
          UsernameText(profile.text("username"), style = MaterialTheme.typography.bodyMedium)
        Text(
          presenceLabel(profile.optBoolean("online"), profile.text("last_seen_at")),
          color =
            if (profile.optBoolean("online")) Color(0xFF2E9E5B)
            else MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium,
        )
        Text(
          profile.text("bio").ifBlank { "بیویی ثبت نشده است." },
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          style = MaterialTheme.typography.bodyMedium,
          textAlign = TextAlign.Center,
        )
        if (profile.optLong("id") > 0)
          Text(
            "شناسهٔ کاربری: ${profile.optLong("id")}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
          )
        if (isSelf)
          Text(
            "این پروفایل توست.",
            color = SignalBlue,
            style = MaterialTheme.typography.bodyMedium,
          )
      }
    },
    confirmButton = {
      if (!isSelf)
        Button(
          onClick = {
            onDismiss()
            vm.openPendingDirect(profile)
          },
          shape = RoundedCornerShape(20.dp),
          colors = signalButtonColors(),
        ) {
          Text("پیام")
        }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )
}
