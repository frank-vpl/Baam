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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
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
  Column(Modifier.fillMaxSize().imePadding()) {
    Header(vm.selected?.text("title").orEmpty(), onBack) {
      TextButton(onClick = onInfo) { Text("اطلاعات") }
    }
    if (vm.typing.isNotBlank())
      Text(
        vm.typing,
        modifier = Modifier.padding(horizontal = 20.dp),
        style = MaterialTheme.typography.labelSmall,
      )
    Row {
      if (vm.pins.isNotEmpty())
        TextButton(onClick = { showPins = true }) { Text("سنجاق‌ها · ${vm.pins.size}") }
      if (vm.selected?.text("kind") == "channel")
        TextButton(onClick = { showPoll = true }) { Text("نظرسنجی تازه") }
    }
    LazyColumn(
      state = list,
      reverseLayout = true,
      modifier = Modifier.weight(1f).fillMaxWidth(),
      contentPadding = PaddingValues(12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      items(vm.messages, key = { it.getLong("id") }) { m ->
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
      if (vm.loadingOlder) item { CircularProgressIndicator(Modifier.size(24.dp)) }
    }
    if (vm.reply != null || vm.editing != null)
      Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(
            (if (vm.editing != null) "ویرایش: " else "پاسخ به: ") +
              (vm.editing ?: vm.reply)!!.text("body").take(100),
            modifier = Modifier.weight(1f),
          )
          TextButton(
            onClick = {
              vm.reply = null
              vm.editing = null
            }
          ) {
            Text("لغو")
          }
        }
      }
    if (vm.attachments.isNotEmpty())
      Row(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)) {
        vm.attachments.forEach { f ->
          InputChip(
            selected = true,
            onClick = {
              vm.attachments = vm.attachments.filterNot { it.optLong("id") == f.optLong("id") }
            },
            label = { Text(f.text("name") + " ×") },
          )
        }
      }
    Row(
      Modifier.fillMaxWidth().padding(10.dp),
      verticalAlignment = Alignment.Bottom,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedTextField(
        draft,
        {
          draft = it
          vm.typing()
        },
        modifier = Modifier.weight(1f),
        placeholder = { Text(if (vm.attachments.isEmpty()) "پیام…" else "کپشن…") },
        shape = RoundedCornerShape(24.dp),
        maxLines = 5,
      )
      Button(
        onClick = { vm.send(draft) { draft = "" } },
        enabled = !vm.busy && (draft.isNotBlank() || vm.attachments.isNotEmpty()),
      ) {
        Text("ارسال")
      }
    }
    Row(
      Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp)
    ) {
      TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !vm.busy) {
        Text("پیوست / ۴ تصویر")
      }
      TextButton(
        onClick = {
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
      ) {
        Text(if (recorder == null) "ضبط ویس" else "پایان ضبط")
      }
      TextButton(
        onClick = {
          locationPermission.launch(
            arrayOf(
              Manifest.permission.ACCESS_COARSE_LOCATION,
              Manifest.permission.ACCESS_FINE_LOCATION,
            )
          )
        }
      ) {
        Text("موقعیت")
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
      title = { Text("فوروارد به") },
      text = {
        LazyColumn {
          items(vm.chats) { chat ->
            TextButton(
              onClick = {
                vm.forward(m, chat)
                forward = null
              }
            ) {
              Text(chat.text("title"))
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
      title = { Text("پیام‌های سنجاق‌شده") },
      text = {
        LazyColumn {
          items(vm.pins) { m ->
            Column {
              Text(m.text("body").ifBlank { m.text("caption") })
              TextButton(
                onClick = {
                  vm.messageAction(m, "unpin")
                  showPins = false
                }
              ) {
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
fun MessageBubble(
  vm: MessengerViewModel,
  m: JSONObject,
  onActions: () -> Unit,
  onDownload: (JSONObject) -> Unit,
) {
  val mine = m.optLong("sender_id") == vm.userId
  val color =
    if (mine) MaterialTheme.colorScheme.primaryContainer
    else MaterialTheme.colorScheme.surfaceContainerHigh
  Column(
    Modifier.fillMaxWidth(),
    horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
  ) {
    Surface(
      shape = RoundedCornerShape(22.dp),
      color = color,
      modifier =
        Modifier.widthIn(max = 340.dp)
          .combinedClickable(onClick = onActions, onLongClick = onActions),
    ) {
      Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val sender = m.optJSONObject("sender")
        if (!mine && sender != null)
          Row {
            Text(sender.text("name"), style = MaterialTheme.typography.labelMedium)
            Badge(sender.text("badge"))
          }
        if (m.optBoolean("deleted")) {
          Text("پیام حذف شده", style = MaterialTheme.typography.bodySmall)
          return@Column
        }
        if (!m.isNull("forward_id"))
          Text("فوروارد شده", style = MaterialTheme.typography.labelSmall)
        if (!m.isNull("reply_id"))
          Text(
            "پاسخ به پیام #${m.optLong("reply_id")}",
            style = MaterialTheme.typography.labelSmall,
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
              Text("نمایش موقعیت روی نقشه")
            }
          }
          "poll" -> {
            val p = m.optJSONObject("poll")
            if (p != null) {
              LinkedText(p.text("question"), vm::mention)
              val options = p.optJSONArray("options")
              val counts = p.optJSONArray("counts")
              if (options != null)
                for (i in 0 until options.length()) {
                  OutlinedButton(
                    onClick = { vm.vote(m, i) },
                    enabled = !p.optBoolean("closed"),
                    modifier = Modifier.fillMaxWidth(),
                  ) {
                    Text(
                      options.getString(i) +
                        " · " +
                        (counts?.optInt(i) ?: 0) +
                        (if (p.optInt("choice", -1) == i) " ✓" else "")
                    )
                  }
                }
            }
          }
          else -> {
            if (m.text("body").isNotBlank()) LinkedText(m.text("body"), vm::mention)
          }
        }
        m.optJSONArray("media")?.objects()?.forEach { media -> MediaTile(vm, media, onDownload) }
        if (m.text("caption").isNotBlank()) LinkedText(m.text("caption"), vm::mention)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (m.optBoolean("edited"))
            Text("ویرایش‌شده", style = MaterialTheme.typography.labelSmall)
          Text(
            m.text("created_at").take(16).replace('T', ' '),
            style = MaterialTheme.typography.labelSmall,
          )
          m.optJSONArray("reactions")?.objects()?.forEach {
            Text(
              it.text("emoji") + " " + it.optInt("count"),
              style = MaterialTheme.typography.labelSmall,
            )
          }
        }
      }
    }
  }
}

@Composable
fun LinkedText(text: String, onMention: (String) -> Unit) {
  val primary = MaterialTheme.colorScheme.primary
  val annotated =
    remember(text, primary) {
      buildAnnotatedString {
        var pos = 0
        Regex("@[a-z][a-z0-9_]{2,31}").findAll(text).forEach { m ->
          append(text.substring(pos, m.range.first))
          pushStringAnnotation("mention", m.value.drop(1))
          withStyle(SpanStyle(color = primary)) { append(m.value) }
          pop()
          pos = m.range.last + 1
        }
        append(text.substring(pos))
      }
    }
  @Suppress("DEPRECATION")
  ClickableText(
    annotated,
    style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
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
  if (media.text("kind") == "image" || media.text("kind") == "avatar")
    AsyncImage(
      ImageRequest.Builder(context)
        .data(vm.api.mediaUrl(media.getLong("id")))
        .addHeader("Authorization", "Bearer " + vm.api.store.token)
        .diskCachePolicy(CachePolicy.DISABLED)
        .memoryCachePolicy(CachePolicy.DISABLED)
        .build(),
      contentDescription = media.text("name"),
      modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 280.dp),
    )
  else if (media.text("kind") in listOf("video", "voice", "music")) {
    if (playing) InlinePlayer(vm, media)
    else FilledTonalButton(onClick = { playing = true }) { Text("پخش · ${media.text("name")}") }
  } else Text(media.text("name"))
  TextButton(onClick = { onDownload(media) }) {
    Text("دانلود · ${(media.optLong("size")/1024).coerceAtLeast(1)} KB")
  }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun InlinePlayer(vm: MessengerViewModel, media: JSONObject) {
  val context = LocalContext.current
  val player =
    remember(media.optLong("id")) {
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
          setMediaItem(MediaItem.fromUri(vm.api.mediaUrl(media.getLong("id"))))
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
    modifier = Modifier.fillMaxWidth().height(if (media.text("kind") == "video") 220.dp else 90.dp),
  )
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
    title = { Text("پیام") },
    text = {
      Column {
        TextButton(
          onClick = {
            vm.reply = m
            vm.editing = null
            onDismiss()
          }
        ) {
          Text("پاسخ")
        }
        TextButton(onClick = onForward) { Text("فوروارد") }
        TextButton(
          onClick = {
            clipboard.setText(AnnotatedString(m.text("body")))
            onDismiss()
          }
        ) {
          Text("کپی متن")
        }
        if (m.text("caption").isNotBlank())
          TextButton(
            onClick = {
              clipboard.setText(AnnotatedString(m.text("caption")))
              onDismiss()
            }
          ) {
            Text("کپی کپشن")
          }
        if (m.optLong("sender_id") == vm.userId)
          TextButton(
            onClick = {
              vm.editing = m
              vm.reply = null
              onDismiss()
            }
          ) {
            Text("ویرایش")
          }
        Row {
          TextButton(
            onClick = {
              vm.messageAction(m, "pin")
              onDismiss()
            }
          ) {
            Text("سنجاق")
          }
          TextButton(
            onClick = {
              vm.messageAction(m, "react")
              onDismiss()
            }
          ) {
            Text("❤")
          }
          TextButton(
            onClick = {
              vm.messageAction(m, "report")
              onDismiss()
            }
          ) {
            Text("گزارش")
          }
        }
        TextButton(
          onClick = {
            vm.messageAction(m, "self")
            onDismiss()
          }
        ) {
          Text("حذف برای من")
        }
        TextButton(
          onClick = {
            vm.messageAction(m, "all")
            onDismiss()
          }
        ) {
          Text("حذف برای همه")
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
    title = { Text("نظرسنجی") },
    text = {
      Column {
        Field(question, { question = it }, "پرسش")
        Field(options, { options = it }, "هر گزینه در یک خط", singleLine = false)
      }
    },
    confirmButton = {
      TextButton(onClick = { onCreate(question, options.lines().filter { it.isNotBlank() }) }) {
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
