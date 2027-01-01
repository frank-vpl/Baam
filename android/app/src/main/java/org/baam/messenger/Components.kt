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


/**
 * Debounced username/slug availability check. Returns the inline Persian
 * "already taken" error, or null when free / unchanged / not yet valid.
 */
@Composable
fun rememberAvailability(
  vm: MessengerViewModel,
  kind: String,
  value: String,
  current: String = "",
  server: String? = null,
): String? {
  var taken by remember(kind) { mutableStateOf<String?>(null) }
  val v = value.trim().lowercase()
  LaunchedEffect(v, server) {
    taken = null
    if (v.isEmpty() || v == current.trim().lowercase()) return@LaunchedEffect
    if (!Regex("^[a-z][a-z0-9_]{2,31}$").matches(v)) return@LaunchedEffect
    kotlinx.coroutines.delay(500)
    val available =
      runCatching { vm.api.availability(kind, v, server) }.getOrNull() ?: return@LaunchedEffect
    if (!available) taken = "این آیدی قبلاً گرفته شده است"
  }
  return taken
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
  LaunchedEffect(state, itemCount) {
    snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
      .collect { last ->
        if (itemCount > 0 && last >= itemCount - 5) onLoadMore()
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
  if (text.isNotBlank()) return text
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
      AsyncImage(
        ImageRequest.Builder(context)
          .data(vm.api.mediaUrl(media.optLong("id")))
          .addHeader("Authorization", "Bearer " + vm.api.store.token)
          .diskCachePolicy(CachePolicy.DISABLED)
          .memoryCachePolicy(CachePolicy.DISABLED)
          .build(),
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
