package org.baam.messenger

import android.Manifest
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.io.File
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONObject

@Composable
fun ChatScreen(vm: MessengerViewModel, onBack: () -> Unit, onInfo: () -> Unit) {
  val context = LocalContext.current
  val list = rememberLazyListState()
  var draft by remember(vm.selected?.optLong("id")) { mutableStateOf("") }
  var chosen by remember { mutableStateOf<JSONObject?>(null) }
  var forward by remember { mutableStateOf<JSONObject?>(null) }
  var pendingDownload by remember { mutableStateOf<JSONObject?>(null) }
  var showPoll by remember { mutableStateOf(false) }
  var showPins by remember { mutableStateOf(false) }
  var showAttach by remember { mutableStateOf(false) }
  var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
  var voiceFile by remember { mutableStateOf<File?>(null) }
  val downloader =
    rememberLauncherForActivityResult(
      ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
      val media = pendingDownload
      if (uri != null && media != null) vm.launch { vm.api.download(media, uri) }
      pendingDownload = null
    }
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
      vm.addAttachments(it)
    }
  val audioPermission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) {
        runCatching {
            val file = File(context.cacheDir, "voice-${System.currentTimeMillis()}.aac")
            @Suppress("DEPRECATION") val r = MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(44100)
            r.setAudioEncodingBitRate(96000)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            voiceFile = file
            recorder = r
          }
          .onFailure { vm.error = "ضبط ویس آغاز نشد" }
      } else vm.error = "اجازه میکروفون داده نشد"
    }
  val locationPermission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { p ->
      if (p.values.any { it })
        captureLocation(context, { lat, lon -> vm.sendLocation(lat, lon) }, { vm.error = it })
      else vm.error = "اجازه موقعیت داده نشد"
    }
  DisposableEffect(Unit) {
    onDispose {
      recorder?.run {
        runCatching { stop() }
        release()
      }
      voiceFile?.delete()
    }
  }
  LaunchedEffect(vm.editing) {
    vm.editing?.let {
      draft = if (it.text("kind") == "text") it.text("body") else it.text("caption")
    }
  }
  LaunchedEffect(list, vm.messages.size, vm.hasOlder) {
    snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
      .collectLatest { i -> if (i >= vm.messages.size - 5 && vm.messages.isNotEmpty()) vm.older() }
  }
  fun toggleVoice() {
    if (recorder != null) {
      val r = recorder
      val f = voiceFile
      recorder = null
      voiceFile = null
      runCatching {
          r?.stop()
          r?.release()
          if (f != null)
            vm.launch {
              try {
                vm.attachments = listOf(vm.api.upload(Uri.fromFile(f), "voice"))
              } finally {
                f.delete()
              }
            }
        }
        .onFailure {
          f?.delete()
          vm.error = "ویس کوتاه یا نامعتبر"
        }
    } else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
  }
  val chat = vm.selected
  Column(Modifier.fillMaxSize().imePadding().background(MaterialTheme.colorScheme.background)) {
    Header(
      title = chat?.text("title").orEmpty().ifBlank { "گفتگو" },
      onBack = onBack,
      subtitle =
        when {
          vm.typing.isNotBlank() -> vm.typing
          chat?.text("kind") == "channel" -> "کانال · ${chat.text("slug")}"
          chat?.text("kind") == "group" -> "گروه · ${chat.text("slug")}"
          else -> if (vm.connected) "متصل" else "در حال اتصال…"
        },
      vm = vm,
      avatarName = chat?.text("title").orEmpty(),
      avatarId = chat?.optLong("avatar_id") ?: 0,
      onTitleClick = onInfo,
    ) {
      IconButton(onClick = onInfo) {
        Icon(painterResource(R.drawable.ic_info), contentDescription = "اطلاعات گفتگو")
      }
    }
    if (vm.pins.isNotEmpty())
      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().clickable { showPins = true },
      ) {
        Row(
          Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            painterResource(R.drawable.ic_pin),
            contentDescription = null,
            tint = SignalBlue,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(8.dp))
          Text(
            vm.pins.firstOrNull()?.let { it.text("body").ifBlank { it.text("caption") } }
              ?: "پیام سنجاق‌شده",
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            modifier = Modifier.weight(1f),
          )
          if (vm.pins.size > 1)
            Text("+${vm.pins.size - 1}", style = MaterialTheme.typography.labelMedium)
        }
      }
    LazyColumn(
      state = list,
      reverseLayout = true,
      modifier = Modifier.weight(1f).fillMaxWidth(),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      items(
        vm.messages.filter { it.optLong("id") > 0 }.distinctBy { it.optLong("id") },
        key = { it.optLong("id") },
      ) { m ->
        MessageBubble(
          vm,
          m,
          onActions = { chosen = m },
          onDownload = { media ->
            pendingDownload = media
            downloader.launch(media.text("name").ifBlank { "file" })
          },
        )
      }
      if (vm.loadingOlder)
        item {
          Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), color = SignalBlue)
          }
        }
    }
    val quoting = vm.editing ?: vm.reply
    if (quoting != null)
      Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(
          Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).background(SignalBlue))
          Spacer(Modifier.width(10.dp))
          Column(Modifier.weight(1f)) {
            Text(
              if (vm.editing != null) "ویرایش پیام" else "پاسخ به پیام",
              style = MaterialTheme.typography.labelMedium,
              color = SignalBlue,
              fontWeight = FontWeight.Bold,
            )
            Text(
              quoting.text("body").ifBlank { quoting.text("caption") }.take(100),
              style = MaterialTheme.typography.bodySmall,
              maxLines = 1,
            )
          }
          IconButton(
            onClick = {
              vm.reply = null
              vm.editing = null
            }
          ) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "لغو")
          }
        }
      }
    if (vm.attachments.isNotEmpty())
      Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        vm.attachments.forEach { f ->
          InputChip(
            selected = true,
            onClick = {
              vm.attachments = vm.attachments.filterNot { it.optLong("id") == f.optLong("id") }
            },
            label = { Text(f.text("name")) },
            trailingIcon = {
              Icon(
                painterResource(R.drawable.ic_close),
                contentDescription = "حذف پیوست",
                modifier = Modifier.size(16.dp),
              )
            },
          )
        }
      }
    if (showAttach)
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
      ) {
        AttachAction(R.drawable.ic_attach, "فایل / عکس", Color(0xFF7A4FA3)) {
          showAttach = false
          picker.launch(arrayOf("*/*"))
        }
        AttachAction(
          if (recorder == null) R.drawable.ic_mic else R.drawable.ic_stop,
          if (recorder == null) "ویس" else "پایان ضبط",
          Color(0xFFC2185B),
        ) {
          showAttach = false
          toggleVoice()
        }
        AttachAction(R.drawable.ic_location, "موقعیت", Color(0xFF00897B)) {
          showAttach = false
          locationPermission.launch(
            arrayOf(
              Manifest.permission.ACCESS_COARSE_LOCATION,
              Manifest.permission.ACCESS_FINE_LOCATION,
            )
          )
        }
        if (chat?.text("kind") == "channel" || chat?.text("kind") == "group")
          AttachAction(R.drawable.ic_poll, "نظرسنجی", Color(0xFFEF6C00)) {
            showAttach = false
            showPoll = true
          }
      }
    Row(
      Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
      verticalAlignment = Alignment.Bottom,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FilledIconButton(
        onClick = { showAttach = !showAttach },
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
          ),
        modifier = Modifier.size(48.dp),
      ) {
        Icon(
          painterResource(if (showAttach) R.drawable.ic_close else R.drawable.ic_add),
          contentDescription = "پیوست",
        )
      }
      TextField(
        value = draft,
        onValueChange = {
          draft = it
          vm.typing()
        },
        modifier = Modifier.weight(1f),
        placeholder = { Text(if (vm.attachments.isEmpty()) "پیام…" else "کپشن…") },
        shape = RoundedCornerShape(26.dp),
        maxLines = 5,
        colors =
          TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
          ),
      )
      val canSend = draft.isNotBlank() || vm.attachments.isNotEmpty()
      FilledIconButton(
        onClick = { if (canSend) vm.send(draft) { draft = "" } else toggleVoice() },
        enabled = !vm.busy,
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = if (recorder != null) Color(0xFFC62828) else SignalBlue,
            contentColor = Color.White,
          ),
        modifier = Modifier.size(48.dp),
      ) {
        when {
          recorder != null ->
            Icon(painterResource(R.drawable.ic_stop), contentDescription = "پایان ضبط")
          canSend ->
            Icon(
              painterResource(R.drawable.ic_send),
              contentDescription = "ارسال",
              modifier = Modifier.graphicsLayer(scaleX = -1f),
            )
          else -> Icon(painterResource(R.drawable.ic_mic), contentDescription = "ضبط ویس")
        }
      }
    }
  }
  chosen?.let { m ->
    MessageActions(
      vm,
      m,
      onDismiss = { chosen = null },
      onForward = {
        forward = m
        chosen = null
      },
    )
  }
  forward?.let { m ->
    AlertDialog(
      onDismissRequest = { forward = null },
      shape = RoundedCornerShape(28.dp),
      title = { Text("فوروارد به") },
      text = {
        LazyColumn {
          items(vm.chats, key = { it.optLong("id") }) { target ->
            Row(
              Modifier.fillMaxWidth()
                .clickable {
                  vm.forward(m, target)
                  forward = null
                }
                .padding(vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Avatar(vm, target.text("title"), target.optLong("avatar_id"), 44)
              Spacer(Modifier.width(12.dp))
              Text(target.text("title"), style = MaterialTheme.typography.titleMedium)
            }
          }
        }
      },
      confirmButton = { TextButton(onClick = { forward = null }) { Text("بستن") } },
    )
  }
  if (showPoll)
    PollDialog(onDismiss = { showPoll = false }) { q, options ->
      vm.poll(q, options)
      showPoll = false
    }
  if (showPins)
    AlertDialog(
      onDismissRequest = { showPins = false },
      shape = RoundedCornerShape(28.dp),
      title = { Text("پیام‌های سنجاق‌شده") },
      text = {
        LazyColumn {
          items(vm.pins, key = { it.optLong("id") }) { m ->
            Column(Modifier.padding(vertical = 6.dp)) {
              Text(m.text("body").ifBlank { m.text("caption") })
              TextButton(
                onClick = {
                  vm.messageAction(m, "unpin")
                  showPins = false
                }
              ) {
                Icon(painterResource(R.drawable.ic_pin), contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("برداشتن سنجاق")
              }
            }
          }
        }
      },
      confirmButton = { TextButton(onClick = { showPins = false }) { Text("بستن") } },
    )
}

@Composable
fun AttachAction(icon: Int, label: String, color: Color, onClick: () -> Unit) {
  Column(horizontalAlignment = Alignment.CenterHorizontally) {
    FilledIconButton(
      onClick = onClick,
      colors = IconButtonDefaults.filledIconButtonColors(containerColor = color, contentColor = Color.White),
      modifier = Modifier.size(56.dp),
    ) {
      Icon(painterResource(icon), contentDescription = label)
    }
    Spacer(Modifier.height(6.dp))
    Text(label, style = MaterialTheme.typography.labelMedium)
  }
}

@Composable
fun MessageBubble(
  vm: MessengerViewModel,
  m: JSONObject,
  onActions: () -> Unit,
  onDownload: (JSONObject) -> Unit,
) {
  val mine = m.optLong("sender_id") == vm.userId && vm.userId > 0
  val bubbleColor = if (mine) SignalBlue else MaterialTheme.colorScheme.secondaryContainer
  val contentColor = if (mine) Color.White else MaterialTheme.colorScheme.onSecondaryContainer
  val shape =
    if (mine)
      RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 4.dp, bottomStart = 20.dp)
    else
      RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 4.dp)
  Column(
    Modifier.fillMaxWidth(),
    horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
  ) {
    Surface(
      shape = shape,
      color = bubbleColor,
      contentColor = contentColor,
      modifier =
        Modifier.widthIn(max = 320.dp)
          .combinedClickable(onClick = onActions, onLongClick = onActions),
    ) {
      Column(
        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        val sender = m.optJSONObject("sender")
        if (!mine && sender != null)
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              sender.text("name"),
              style = MaterialTheme.typography.labelLarge,
              color = avatarColor(sender.text("name")),
              fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(6.dp))
            Badge(sender.text("badge"))
          }
        if (m.optBoolean("deleted")) {
          Text("پیام حذف شده", style = MaterialTheme.typography.bodyMedium, color = contentColor.copy(alpha = 0.75f))
        } else {
          if (!m.isNull("forward_id"))
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                painterResource(R.drawable.ic_share),
                contentDescription = null,
                tint = contentColor.copy(alpha = 0.75f),
                modifier = Modifier.size(14.dp),
              )
              Spacer(Modifier.width(4.dp))
              Text(
                "فوروارد شده",
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.75f),
              )
            }
          if (!m.isNull("reply_id"))
            Text(
              "پاسخ به پیام #${m.optLong("reply_id")}",
              style = MaterialTheme.typography.labelSmall,
              color = contentColor.copy(alpha = 0.75f),
            )
          when (m.text("kind")) {
            "location" -> {
              val context = LocalContext.current
              val loc = runCatching { JSONObject(m.text("body")) }.getOrNull()
              TextButton(
                onClick = {
                  loc?.let {
                    val lat = it.optDouble("latitude")
                    val lon = it.optDouble("longitude")
                    runCatching {
                        context.startActivity(
                          Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon"))
                        )
                      }
                      .onFailure { vm.error = "برنامه نقشه نصب نیست" }
                  }
                }
              ) {
                Icon(
                  painterResource(R.drawable.ic_location),
                  contentDescription = null,
                  tint = contentColor,
                )
                Spacer(Modifier.width(6.dp))
                Text("نمایش موقعیت روی نقشه", color = contentColor)
              }
            }
            "poll" -> {
              val p = m.optJSONObject("poll")
              if (p != null) {
                LinkedText(p.text("question"), vm::mention, contentColor)
                val options = p.optJSONArray("options")
                val counts = p.optJSONArray("counts")
                if (options != null)
                  for (i in 0 until options.length()) {
                    OutlinedButton(
                      onClick = { vm.vote(m, i) },
                      enabled = !p.optBoolean("closed"),
                      modifier = Modifier.fillMaxWidth(),
                      shape = RoundedCornerShape(14.dp),
                    ) {
                      if (p.optInt("choice", -1) == i) {
                        Icon(
                          painterResource(R.drawable.ic_done_all),
                          contentDescription = null,
                          modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                      }
                      Text(options.optString(i) + " · " + (counts?.optInt(i) ?: 0))
                    }
                  }
              }
            }
            else -> {
              if (m.text("body").isNotBlank()) LinkedText(m.text("body"), vm::mention, contentColor)
            }
          }
          m.optJSONArray("media")?.objects()?.forEach { media -> MediaTile(vm, media, onDownload) }
          if (m.text("caption").isNotBlank()) LinkedText(m.text("caption"), vm::mention, contentColor)
        }
        val reactions = m.optJSONArray("reactions")?.objects().orEmpty()
        if (reactions.isNotEmpty())
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            reactions.forEach { r ->
              Surface(
                shape = RoundedCornerShape(14.dp),
                color = contentColor.copy(alpha = 0.18f),
              ) {
                Text(
                  r.text("emoji") + " " + r.optInt("count"),
                  style = MaterialTheme.typography.labelMedium,
                  color = contentColor,
                  modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
              }
            }
          }
        Row(
          Modifier.align(Alignment.End),
          horizontalArrangement = Arrangement.spacedBy(5.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (m.optBoolean("edited"))
            Text(
              "ویرایش‌شده",
              style = MaterialTheme.typography.labelSmall,
              color = contentColor.copy(alpha = 0.75f),
            )
          val time = timeLabel(m.text("created_at"))
          if (time.isNotBlank())
            Text(
              time,
              style = MaterialTheme.typography.labelSmall,
              color = contentColor.copy(alpha = 0.75f),
            )
          if (mine)
            Icon(
              painterResource(R.drawable.ic_done_all),
              contentDescription = "ارسال شد",
              tint = contentColor.copy(alpha = 0.85f),
              modifier = Modifier.size(16.dp),
            )
        }
      }
    }
  }
}

@Composable
fun LinkedText(text: String, onMention: (String) -> Unit, color: Color = MaterialTheme.colorScheme.onSurface) {
  val primary = if (color == Color.White) Color(0xFFBBD3FF) else SignalBlue
  val annotated =
    remember(text, primary) {
      buildAnnotatedString {
        var pos = 0
        Regex("@[a-z][a-z0-9_]{2,31}").findAll(text).forEach { m ->
          append(text.substring(pos, m.range.first))
          pushStringAnnotation("mention", m.value.drop(1))
          withStyle(SpanStyle(color = primary, fontWeight = FontWeight.SemiBold)) { append(m.value) }
          pop()
          pos = m.range.last + 1
        }
        append(text.substring(pos))
      }
    }
  @Suppress("DEPRECATION")
  ClickableText(
    annotated,
    style = MaterialTheme.typography.bodyLarge.copy(color = color),
    onClick = { offset ->
      annotated.getStringAnnotations("mention", offset, offset).firstOrNull()?.let {
        onMention(it.item)
      }
    },
  )
}

@Composable
fun MediaTile(vm: MessengerViewModel, media: JSONObject, onDownload: (JSONObject) -> Unit) {
  val context = LocalContext.current
  var playing by remember(media.optLong("id")) { mutableStateOf(false) }
  if (media.optBoolean("removed")) {
    Text("فایل طبق سیاست نگهداری حذف شده", style = MaterialTheme.typography.bodySmall)
    return
  }
  val mediaId = media.optLong("id")
  if ((media.text("kind") == "image" || media.text("kind") == "avatar") && mediaId > 0)
    AsyncImage(
      ImageRequest.Builder(context)
        .data(vm.api.mediaUrl(mediaId))
        .addHeader("Authorization", "Bearer " + vm.api.store.token)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCachePolicy(CachePolicy.DISABLED)
        .build(),
      contentDescription = media.text("name"),
      modifier =
        Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 280.dp).clip(RoundedCornerShape(14.dp)),
    )
  else if (media.text("kind") in listOf("video", "voice", "music")) {
    if (playing && mediaId > 0) InlinePlayer(vm, media)
    else
      FilledTonalButton(onClick = { playing = true }, shape = RoundedCornerShape(20.dp)) {
        Icon(painterResource(R.drawable.ic_play), contentDescription = null)
        Spacer(Modifier.width(6.dp))
        Text("پخش · ${media.text("name")}", maxLines = 1)
      }
  } else if (media.text("name").isNotBlank()) Text(media.text("name"))
  TextButton(onClick = { onDownload(media) }) {
    Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(16.dp))
    Spacer(Modifier.width(6.dp))
    Text("دانلود · ${(media.optLong("size") / 1024).coerceAtLeast(1)} KB")
  }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun InlinePlayer(vm: MessengerViewModel, media: JSONObject) {
  val context = LocalContext.current
  val mediaId = media.optLong("id")
  val player =
    remember(mediaId) {
      ExoPlayer.Builder(context)
        .setMediaSourceFactory(
          DefaultMediaSourceFactory(context)
            .setDataSourceFactory(
              OkHttpDataSource.Factory(vm.api.client)
                .setDefaultRequestProperties(
                  mapOf("Authorization" to "Bearer ${vm.api.store.token}")
                )
            )
        )
        .build()
        .apply {
          if (mediaId > 0) setMediaItem(MediaItem.fromUri(vm.api.mediaUrl(mediaId)))
          prepare()
          playWhenReady = true
        }
    }
  DisposableEffect(player) { onDispose { player.release() } }
  AndroidView(
    factory = {
      PlayerView(it).apply {
        this.player = player
        useController = true
      }
    },
    update = { it.player = player },
    modifier =
      Modifier.fillMaxWidth()
        .height(if (media.text("kind") == "video") 220.dp else 90.dp)
        .clip(RoundedCornerShape(14.dp)),
  )
}

@Composable
fun ActionRow(icon: Int, label: String, danger: Boolean = false, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 13.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      painterResource(icon),
      contentDescription = null,
      tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(22.dp),
    )
    Spacer(Modifier.width(16.dp))
    Text(
      label,
      style = MaterialTheme.typography.bodyLarge,
      color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
fun MessageActions(
  vm: MessengerViewModel,
  m: JSONObject,
  onDismiss: () -> Unit,
  onForward: () -> Unit,
) {
  val clipboard = LocalClipboardManager.current
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    title = {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text("پیام", modifier = Modifier.weight(1f))
        FilledIconButton(
          onClick = {
            vm.messageAction(m, "react")
            onDismiss()
          },
          colors =
            IconButtonDefaults.filledIconButtonColors(
              containerColor = Color(0xFFFCE4EC),
              contentColor = Color(0xFFC2185B),
            ),
        ) {
          Icon(painterResource(R.drawable.ic_heart), contentDescription = "پسندیدن")
        }
      }
    },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        ActionRow(R.drawable.ic_reply, "پاسخ") {
          vm.reply = m
          vm.editing = null
          onDismiss()
        }
        ActionRow(R.drawable.ic_share, "فوروارد") { onForward() }
        if (m.text("body").isNotBlank())
          ActionRow(R.drawable.ic_copy, "کپی متن") {
            clipboard.setText(AnnotatedString(m.text("body")))
            onDismiss()
          }
        if (m.text("caption").isNotBlank())
          ActionRow(R.drawable.ic_copy, "کپی کپشن") {
            clipboard.setText(AnnotatedString(m.text("caption")))
            onDismiss()
          }
        if (m.optLong("sender_id") == vm.userId && vm.userId > 0)
          ActionRow(R.drawable.ic_edit, "ویرایش") {
            vm.editing = m
            vm.reply = null
            onDismiss()
          }
        ActionRow(R.drawable.ic_pin, "سنجاق") {
          vm.messageAction(m, "pin")
          onDismiss()
        }
        ActionRow(R.drawable.ic_flag, "گزارش") {
          vm.messageAction(m, "report")
          onDismiss()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ActionRow(R.drawable.ic_delete, "حذف برای من", danger = true) {
          vm.messageAction(m, "self")
          onDismiss()
        }
        ActionRow(R.drawable.ic_delete, "حذف برای همه", danger = true) {
          vm.messageAction(m, "all")
          onDismiss()
        }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )
}

@Composable
fun PollDialog(onDismiss: () -> Unit, onCreate: (String, List<String>) -> Unit) {
  var question by remember { mutableStateOf("") }
  var options by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    title = { Text("نظرسنجی") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Field(question, { question = it }, "پرسش")
        Field(options, { options = it }, "هر گزینه در یک خط", singleLine = false)
      }
    },
    confirmButton = {
      Button(
        onClick = { onCreate(question, options.lines().filter { it.isNotBlank() }) },
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(containerColor = SignalBlue),
      ) {
        Text("انتشار")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } },
  )
}

@Suppress("MissingPermission", "DEPRECATION")
fun captureLocation(
  context: Context,
  onLocation: (Double, Double) -> Unit,
  onError: (String) -> Unit,
) {
  val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
  val provider =
    if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
      LocationManager.NETWORK_PROVIDER
    else if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER
    else {
      onError("مکان‌یابی دستگاه خاموش است")
      return
    }
  val last = manager.getLastKnownLocation(provider)
  if (last != null && System.currentTimeMillis() - last.time < 60000) {
    onLocation(last.latitude, last.longitude)
    return
  }
  var finished = false
  val listener =
    object : LocationListener {
      override fun onLocationChanged(location: Location) {
        if (!finished) {
          finished = true
          manager.removeUpdates(this)
          onLocation(location.latitude, location.longitude)
        }
      }

      override fun onProviderEnabled(provider: String) {}

      override fun onProviderDisabled(provider: String) {}

      override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }
  runCatching {
      manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
      Handler(Looper.getMainLooper())
        .postDelayed(
          {
            if (!finished) {
              finished = true
              manager.removeUpdates(listener)
              onError("موقعیت دریافت نشد؛ دوباره تلاش کنید")
            }
          },
          25000,
        )
    }
    .onFailure { onError("اجازه یا سرویس مکان‌یابی در دسترس نیست") }
}
