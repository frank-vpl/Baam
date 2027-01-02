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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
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
  // Telegram-style opening: land on the first unread message (just
  // after the last read one) when the chat has unread messages,
  // otherwise at the newest message (reverseLayout index 0).
  var openingUnread by remember(vm.selected?.optLong("id")) {
    mutableLongStateOf(
      if ((vm.selected?.optLong("read_id") ?: 0L) > 0L)
        vm.selected?.optLong("unread_count") ?: 0L
      else 0L
    )
  }
  var positioned by remember(vm.selected?.optLong("id")) { mutableStateOf(openingUnread == 0L) }
  LaunchedEffect(vm.selected?.optLong("id")) {
    if (openingUnread == 0L) list.scrollToItem(0)
  }
  var draft by remember(vm.selected?.optLong("id")) { mutableStateOf(TextFieldValue("")) }
  var chosen by remember { mutableStateOf<JSONObject?>(null) }
  var reactionViewersFor by remember { mutableStateOf<JSONObject?>(null) }
  var forward by remember { mutableStateOf<JSONObject?>(null) }
  var pendingDownload by remember { mutableStateOf<JSONObject?>(null) }
  var showPoll by remember { mutableStateOf(false) }
  var showPins by remember { mutableStateOf(false) }
  var showAttach by remember { mutableStateOf(false) }
  var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
  var voiceFile by remember { mutableStateOf<File?>(null) }
  var voicePreview by remember { mutableStateOf<File?>(null) }
  var recordStartedAt by remember { mutableLongStateOf(0L) }
  var recordElapsed by remember { mutableLongStateOf(0L) }
  LaunchedEffect(recorder) {
    if (recorder != null) {
      recordStartedAt = System.currentTimeMillis()
      while (true) {
        recordElapsed = System.currentTimeMillis() - recordStartedAt
        delay(200)
      }
    } else recordElapsed = 0L
  }
  val downloader =
    rememberLauncherForActivityResult(
      ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
      val media = pendingDownload
      if (uri != null && media != null) vm.startDownload(media, uri)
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
      draft = TextFieldValue(if (it.text("kind") == "text") it.text("body") else it.text("caption"))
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
          // Preview first: nothing is uploaded until the user sends it.
          if (f != null && f.length() > 0) voicePreview = f else f?.delete()
        }
        .onFailure {
          f?.delete()
          vm.error = "ویس کوتاه یا نامعتبر"
        }
    } else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
  }
  fun cancelRecording() {
    runCatching {
      recorder?.stop()
      recorder?.release()
    }
    recorder = null
    voiceFile?.delete()
    voiceFile = null
  }
  val chat = vm.selected
  Column(Modifier.fillMaxSize().imePadding().background(MaterialTheme.colorScheme.background)) {
    Header(
      title = chat?.text("title").orEmpty().ifBlank { "گفتگو" },
      onBack = onBack,
      subtitle =
        when {
          vm.typing.isNotBlank() -> vm.typing
          chat?.text("kind") == "channel" ->
            if (chat.optLong("member_count") > 0) "${compactCount(chat.optLong("member_count"))} عضو"
            else "کانال · ${chat.text("slug")}"
          chat?.text("kind") == "group" ->
            if (chat.optLong("member_count") > 0) "${compactCount(chat.optLong("member_count"))} عضو"
            else "گروه · ${chat.text("slug")}"
          else ->
            presenceLabel(
              chat?.optBoolean("peer_online") ?: false,
              chat?.text("peer_last_seen_at").orEmpty(),
            )
        },
      vm = vm,
      avatarName = chat?.text("title").orEmpty(),
      avatarId = chat?.optLong("avatar_id") ?: 0,
      onTitleClick = onInfo,
    ) {
      RoundIconButton(R.drawable.ic_info, "اطلاعات گفتگو", onInfo)
    }
    if (vm.pins.isNotEmpty())
      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier =
          Modifier.fillMaxWidth().clickable {
            vm.pins.firstOrNull()?.let { vm.jumpTo(it.optLong("id")) }
          },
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
            TextButton(onClick = { showPins = true }) {
              Text("همه (${vm.pins.size})", style = MaterialTheme.typography.labelMedium)
            }
        }
      }
    val visibleMessages =
      remember(vm.messages) {
        vm.messages.filter { it.optLong("id") > 0 }.distinctBy { it.optLong("id") }
      }
    val messagesById =
      remember(visibleMessages) { visibleMessages.associateBy { it.optLong("id") } }
    val messageDates =
      remember(visibleMessages) {
        visibleMessages.map { parseServerTime(it.text("created_at"))?.toLocalDate() }
      }
    val chatKind = chat?.text("kind").orEmpty()
    LaunchedEffect(vm.jumpTarget, visibleMessages.size) {
      val target = vm.jumpTarget
      if (target > 0) {
        val index = visibleMessages.indexOfFirst { it.optLong("id") == target }
        if (index >= 0) {
          list.animateScrollToItem(index)
          vm.highlightId = target
          delay(1600)
          if (vm.highlightId == target) vm.highlightId = 0L
          vm.jumpTarget = 0L
        }
      }
    }
    // reverseLayout: index 0 is the newest message at the bottom, so a
    // first-visible index above a few means the user scrolled up.
    val scrolledUp by
      remember {
        derivedStateOf {
          list.firstVisibleItemIndex > 2 ||
            (list.firstVisibleItemIndex > 0 && list.firstVisibleItemScrollOffset > 400)
        }
      }
    var newestSeenId by remember(vm.selected?.optLong("id")) { mutableLongStateOf(0L) }
    var dismissedThroughId by remember(vm.selected?.optLong("id")) { mutableLongStateOf(0L) }
    LaunchedEffect(scrolledUp, positioned, visibleMessages.firstOrNull()?.optLong("id")) {
      if (!scrolledUp) {
        newestSeenId = visibleMessages.firstOrNull()?.optLong("id") ?: 0L
        // Reaching the bottom by hand clears the badge for good:
        // remember how far the user has seen so a later recomposition
        // (media loading, list updates) cannot bring the count back.
        if (positioned) {
          openingUnread = 0L
          dismissedThroughId = maxOf(dismissedThroughId, newestSeenId)
        }
      }
    }
    LaunchedEffect(visibleMessages.size) {
      if (!positioned && visibleMessages.isNotEmpty()) {
        val readId = vm.selected?.optLong("read_id") ?: 0L
        // Reversed list: the first unread chronologically is the
        // highest index whose id is past the read cursor.
        val index = visibleMessages.indexOfLast { it.optLong("id") > readId }
        if (index >= 0) {
          list.scrollToItem(index)
          positioned = true
        } else if (visibleMessages.last().optLong("id") > readId) {
          vm.older()
        } else {
          positioned = true
        }
      }
    }
    val newestId = visibleMessages.firstOrNull()?.optLong("id") ?: 0L
    val newBelow =
      remember(
        visibleMessages,
        scrolledUp,
        newestSeenId,
        dismissedThroughId,
        openingUnread,
        vm.userId,
      ) {
        if (newestId in 1..dismissedThroughId) 0
        else {
          var count = openingUnread.toInt()
          if (scrolledUp && newestSeenId > 0) {
            val threshold = maxOf(newestSeenId, dismissedThroughId)
            // Newest-first: only the prefix past the threshold can count.
            for (message in visibleMessages) {
              if (message.optLong("id") <= threshold) break
              if (message.optLong("sender_id") != vm.userId) count++
            }
          }
          count
        }
      }
    val chatScope = rememberCoroutineScope()
    Box(Modifier.weight(1f).fillMaxWidth()) {
    LazyColumn(
      state = list,
      reverseLayout = true,
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      val visible = visibleMessages
      itemsIndexed(
        visible,
        key = { _, it -> it.optLong("id") },
        contentType = { _, it ->
          it.text("kind") + if ((it.optJSONArray("media")?.length() ?: 0) > 0) ":media" else ""
        },
      ) { index, m ->
        val older = visible.getOrNull(index + 1)
        // Explicit Column: with reverseLayout the LazyColumn would otherwise
        // stack an item's children bottom-to-top, putting the date separator
        // below the first message of the day instead of above it.
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          if (older == null || messageDates.getOrNull(index + 1) != messageDates.getOrNull(index))
            DateSeparator(m.text("created_at"))
          MessageBubble(
            vm,
            m,
            quoted = m.optLong("reply_id").takeIf { it > 0 }?.let { messagesById[it] },
            chatKind = chatKind,
            highlighted = vm.highlightId == m.optLong("id") && m.optLong("id") > 0,
            seenCount = m.optInt("seen_count"),
            views = m.optLong("views"),
            onActions = { chosen = m },
            onDownload = { media ->
              pendingDownload = media
              downloader.launch(media.text("name").ifBlank { "file" })
            },
          )
        }
      }
    }
    val unseenReactionCount =
      vm.selected?.optLong("id")?.takeIf { it > 0 }?.let { vm.unseenReactionCount(it) } ?: 0
    if (unseenReactionCount > 0)
      Box(
        Modifier.align(Alignment.BottomStart)
          .padding(start = 16.dp, bottom = if (scrolledUp) 76.dp else 16.dp)
      ) {
        FloatingActionButton(
          onClick = { vm.jumpToNextUnseenReaction() },
          containerColor = Color(0xFFE0245E),
          contentColor = Color.White,
          shape = CircleShape,
          modifier = Modifier.size(48.dp),
        ) {
          Text("@", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Surface(
          shape = CircleShape,
          color = SignalBlue,
          modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp),
        ) {
          Text(
            if (unseenReactionCount > 99) "۹۹+" else unseenReactionCount.toString(),
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
          )
        }
      }
    if (scrolledUp || openingUnread > 0)
      Box(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 16.dp)) {
        FloatingActionButton(
          onClick = {
            openingUnread = 0L
            positioned = true
            dismissedThroughId = maxOf(dismissedThroughId, newestId)
            newestSeenId = maxOf(newestSeenId, newestId)
            chatScope.launch { list.animateScrollToItem(0) }
          },
          containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
          contentColor = SignalBlue,
          shape = CircleShape,
          modifier = Modifier.size(48.dp),
        ) {
          Text("↓", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        if (newBelow > 0)
          Surface(
            shape = CircleShape,
            color = SignalBlue,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp),
          ) {
            Text(
              if (newBelow > 99) "۹۹+" else newBelow.toString(),
              color = Color.White,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
          }
      }
    }
    // Channels are broadcast-only: only the owner and members with the
    // "post" permission (server-provided can_post) get a composer.
    val canPost =
      chat?.text("kind") != "channel" ||
        chat.optBoolean("can_post") ||
        (vm.userId > 0 && chat.optLong("owner_id") == vm.userId)
    if (!canPost)
      Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(
          Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
        ) {
          Icon(
            painterResource(R.drawable.ic_info),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(8.dp))
          Text(
            "امکان ارسال پیام در این کانال نیست؛ فقط مدیران می‌توانند پیام بفرستند.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    val quoting = if (canPost) vm.editing ?: vm.reply else null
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
              if (vm.editing != null) "ویرایش پیام"
              else
                "پاسخ به " +
                  (quoting.optJSONObject("sender")?.text("name")?.ifBlank { null } ?: "پیام"),
              style = MaterialTheme.typography.labelMedium,
              color = SignalBlue,
              fontWeight = FontWeight.Bold,
            )
            Text(
              messageSnippet(quoting).take(100),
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
    if (canPost && vm.uploads.isNotEmpty())
      Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        vm.uploads.forEach { upload ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(
              painterResource(
                when (upload.kind) {
                  "image" -> R.drawable.ic_camera
                  "video" -> R.drawable.ic_play
                  "voice", "music" -> R.drawable.ic_mic
                  else -> R.drawable.ic_attach
                }
              ),
              contentDescription = null,
              tint = SignalBlue,
              modifier = Modifier.size(22.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(upload.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, modifier = Modifier.weight(1f))
                Text(
                  "${(upload.progress * 100).toInt()}٪",
                  style = MaterialTheme.typography.labelSmall,
                  color = SignalBlue,
                  fontWeight = FontWeight.Bold,
                )
              }
              LinearProgressIndicator(
                progress = { upload.progress },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = SignalBlue,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
              )
            }
            FilledIconButton(
              onClick = { vm.cancelUpload(upload.id) },
              colors =
                IconButtonDefaults.filledIconButtonColors(
                  containerColor = Color(0xFFC62828),
                  contentColor = Color.White,
                ),
              modifier = Modifier.size(38.dp),
            ) {
              Icon(painterResource(R.drawable.ic_close), contentDescription = "لغو آپلود", modifier = Modifier.size(18.dp))
            }
          }
        }
      }
    if (canPost && vm.pendingFiles.isNotEmpty())
      Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        vm.pendingFiles.forEach { f ->
          InputChip(
            selected = true,
            onClick = { vm.removePending(f) },
            label = { Text(f.name) },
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
    if (canPost && showAttach)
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
    if (canPost && recorder != null)
      RecordingBar(elapsedMs = recordElapsed, onCancel = { cancelRecording() }, onStop = { toggleVoice() })
    if (canPost && voicePreview != null)
      VoicePreviewBar(
        file = voicePreview!!,
        onCancel = {
          voicePreview?.delete()
          voicePreview = null
        },
        onSend = {
          val f = voicePreview!!
          voicePreview = null
          vm.addAttachments(listOf(Uri.fromFile(f)), forcedKind = "voice")
          vm.send(draft.text) { draft = TextFieldValue("") }
        },
      )
    if (canPost && draft.text.isNotEmpty()) {
      fun wrap(pre: String, post: String = pre) {
        val sel = draft.selection
        val t = draft.text
        val inner = if (sel.collapsed) "متن" else t.substring(sel.start, sel.end)
        val nt = t.substring(0, sel.start) + pre + inner + post + t.substring(sel.end)
        draft = TextFieldValue(nt, androidx.compose.ui.text.TextRange(sel.start + pre.length, sel.start + pre.length + inner.length))
      }
      Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        AssistChip(onClick = { wrap("**") }, label = { Text("B", fontWeight = FontWeight.Bold) })
        AssistChip(onClick = { wrap("__") }, label = { Text("I", fontStyle = FontStyle.Italic) })
        AssistChip(onClick = { wrap("`") }, label = { Text("mono", fontFamily = FontFamily.Monospace) })
        AssistChip(onClick = { wrap("~~") }, label = { Text("S", textDecoration = TextDecoration.LineThrough) })
        AssistChip(onClick = { wrap("||") }, label = { Text("اسپویلر") })
        AssistChip(
          onClick = {
            val sel = draft.selection
            val t = draft.text
            val inner = if (sel.collapsed) "متن" else t.substring(sel.start, sel.end)
            val nt = t.substring(0, sel.start) + "[" + inner + "](https://)" + t.substring(sel.end)
            draft = TextFieldValue(nt, androidx.compose.ui.text.TextRange(sel.start + inner.length + 3, sel.start + inner.length + 11))
          },
          label = { Text("لینک") },
        )
      }
    }
    if (canPost)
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
        placeholder = { Text(if (vm.pendingFiles.isEmpty()) "پیام…" else "کپشن…") },
        shape = RoundedCornerShape(26.dp),
        maxLines = 5,
        colors =
          TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
          ),
      )
      val canSend = (draft.text.isNotBlank() || vm.pendingFiles.isNotEmpty()) && vm.uploads.isEmpty()
      FilledIconButton(
        onClick = { if (canSend) vm.send(draft.text) { draft = TextFieldValue("") } else toggleVoice() },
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
      onShowReactionViewers = {
        reactionViewersFor = m
        chosen = null
      },
    )
  }
  reactionViewersFor?.let { m ->
    ReactionViewersDialog(vm, m) { reactionViewersFor = null }
  }
  forward?.let { m ->
    AlertDialog(
      onDismissRequest = { forward = null },
      shape = RoundedCornerShape(28.dp),
      title = { Text("فوروارد به") },
      text = {
        LazyColumn {
          items(
            vm.chats.filter {
              it.text("kind") != "channel" || it.optBoolean("can_post") ||
                (vm.userId > 0 && it.optLong("owner_id") == vm.userId)
            },
            key = { it.optLong("id") },
          ) { target ->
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
            Column(
              Modifier.padding(vertical = 6.dp).clickable {
                showPins = false
                vm.jumpTo(m.optLong("id"))
              }
            ) {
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
  vm: MessengerViewModel,
  m: JSONObject,
  quoted: JSONObject? = null,
  chatKind: String = "",
  highlighted: Boolean = false,
  seenCount: Int = m.optInt("seen_count"),
  views: Long = m.optLong("views"),
  onActions: () -> Unit,
  onDownload: (JSONObject) -> Unit,
) {
  val mine = m.optLong("sender_id") == vm.userId && vm.userId > 0
  // No per-bubble color animation state: dozens of visible bubbles used to
  // each own an Animatable even when nothing was highlighted.
  val bubbleColor =
    when {
      highlighted -> Color(0xFFFFB300)
      mine -> SignalBlue
      else -> MaterialTheme.colorScheme.secondaryContainer
    }
  val contentColor =
    if (highlighted) Color.Black
    else if (mine) Color.White
    else MaterialTheme.colorScheme.onSecondaryContainer
  val rtl =
    androidx.compose.ui.platform.LocalLayoutDirection.current ==
      androidx.compose.ui.unit.LayoutDirection.Rtl
  // Own messages on the right, others on the left (in RTL that is
  // Start/End respectively; in LTR it is the reverse).
  val ownAlignment = if (rtl) Alignment.Start else Alignment.End
  val otherAlignment = if (rtl) Alignment.End else Alignment.Start
  val shape =
    if (mine)
      RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 20.dp, bottomStart = 5.dp)
    else
      RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 5.dp, bottomStart = 20.dp)
  val reactions = remember(m) { m.optJSONArray("reactions")?.objects().orEmpty() }
  val mediaItems = remember(m) { m.optJSONArray("media")?.objects().orEmpty() }
  val sender = remember(m) { m.optJSONObject("sender") }
  val body = remember(m) { m.text("body") }
  val caption = remember(m) { m.text("caption") }
  val kind = remember(m) { m.text("kind") }
  val myReaction = vm.myReactionOn(m)
  val haptics = LocalHapticFeedback.current
  val density = LocalDensity.current
  var heartTick by remember(m.optLong("id")) { mutableIntStateOf(0) }
  var showSeenBy by remember(m.optLong("id")) { mutableStateOf(false) }
  var senderProfile by remember(m.optLong("id")) { mutableStateOf<JSONObject?>(null) }
  var showReactionViewers by remember(m.optLong("id")) { mutableStateOf(false) }
  val heartScale = remember { Animatable(0f) }
  LaunchedEffect(heartTick) {
    if (heartTick > 0) {
      heartScale.snapTo(0.3f)
      heartScale.animateTo(1.25f, tween(160))
      delay(220)
      heartScale.animateTo(0f, tween(200))
    }
  }
  // Swipe-to-reply inward from the bubble's own side, regardless of layout
  // direction: own messages sit on the right and swipe left, other people's
  // sit on the left and swipe right. The reply icon is revealed at the edge
  // the bubble moves away from, haptic fires once the threshold is crossed,
  // and release sets the reply.
  val swipeSign = if (mine) -1f else 1f
  // Start is the physical right in RTL and the physical left in LTR, so the
  // icon's edge (right for own, left for others) is Start exactly when
  // `mine` and `rtl` agree.
  val replyIconAlignment =
    if (mine == rtl) Alignment.CenterStart else Alignment.CenterEnd
  var dragX by remember(m.optLong("id")) { mutableFloatStateOf(0f) }
  var dragArmed by remember(m.optLong("id")) { mutableStateOf(false) }
  val thresholdPx = with(density) { 64.dp.toPx() }
  val maxDragPx = with(density) { 96.dp.toPx() }
  Box(Modifier.fillMaxWidth()) {
    // Always composed; alpha is read in graphicsLayer (draw phase), so a
    // swipe does not recompose the whole (possibly huge) bubble per frame.
    Box(
        Modifier.align(replyIconAlignment)
          .padding(horizontal = 6.dp)
          .size(38.dp)
          .graphicsLayer { alpha = (dragX / thresholdPx).coerceIn(0f, 1f) }
          .clip(CircleShape)
          .background(SignalBlue),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          painterResource(R.drawable.ic_reply),
          contentDescription = null,
          tint = Color.White,
          // The drawable's arrow points left; mirror it for other people's
          // messages so it points right, along their swipe direction.
          modifier = Modifier.size(20.dp).graphicsLayer(scaleX = if (mine) 1f else -1f),
        )
      }
    Column(
      Modifier.fillMaxWidth()
        .offset { IntOffset((swipeSign * dragX).roundToInt(), 0) }
        .pointerInput(m.optLong("id"), mine) {
          detectHorizontalDragGestures(
            onDragEnd = {
              if (dragArmed) {
                vm.reply = m
                vm.editing = null
              }
              dragX = 0f
              dragArmed = false
            },
            onDragCancel = {
              dragX = 0f
              dragArmed = false
            },
          ) { change, amount ->
            val next = (dragX + swipeSign * amount).coerceIn(0f, maxDragPx)
            if (next != dragX) change.consume()
            dragX = next
            val armed = dragX >= thresholdPx
            if (armed && !dragArmed) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            dragArmed = armed
          }
        },
      horizontalAlignment = if (mine) ownAlignment else otherAlignment,
    ) {
      // Bubble and its reaction chips share one column capped at the
      // bubble's max width: the bubble stays on its own side and the
      // chips align to the bubble's inner corner below it.
      Column(
        Modifier.widthIn(max = 320.dp),
        horizontalAlignment = if (mine) ownAlignment else otherAlignment,
      ) {
        Box {
          Surface(
            shape = shape,
            color = bubbleColor,
            contentColor = contentColor,
            shadowElevation = 0.dp,
            tonalElevation = 0.dp,
            modifier =
              Modifier.widthIn(max = 320.dp)
                .combinedClickable(
                  onClick = {},
                  onDoubleClick = {
                    if (!m.optBoolean("deleted")) {
                      heartTick++
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                      vm.toggleHeart(m)
                    }
                  },
                  onLongClick = onActions,
                ),
          ) {
            Column(
              Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              if (!mine && sender != null)
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  modifier = Modifier.clickable { senderProfile = sender },
                ) {
                  Avatar(vm, sender.text("name"), sender.optLong("avatar_id"), 24)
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
                Text(
                  "پیام حذف‌شده",
                  style = MaterialTheme.typography.bodyMedium,
                  color = contentColor.copy(alpha = 0.75f),
                )
              } else {
                if (!m.isNull("forward_id"))
                  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(
                      painterResource(R.drawable.ic_share),
                      contentDescription = null,
                      tint = contentColor.copy(alpha = 0.75f),
                      modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                      "فورواردشده",
                      style = MaterialTheme.typography.labelSmall,
                      color = contentColor.copy(alpha = 0.75f),
                    )
                  }
                if (!m.isNull("reply_id")) {
                  Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = contentColor.copy(alpha = 0.14f),
                    modifier =
                      Modifier.fillMaxWidth().clickable { vm.jumpTo(m.optLong("reply_id")) },
                  ) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                      Box(
                        Modifier.width(3.dp)
                          .height(34.dp)
                          .clip(RoundedCornerShape(2.dp))
                          .background(if (mine) Color.White else SignalBlue)
                      )
                      Spacer(Modifier.width(8.dp))
                      Column {
                        Text(
                          quoted?.optJSONObject("sender")?.text("name")?.ifBlank { null }
                            ?: "پیام پاسخ‌داده‌شده",
                          style = MaterialTheme.typography.labelMedium,
                          color = if (mine) Color.White else SignalBlue,
                          fontWeight = FontWeight.Bold,
                          maxLines = 1,
                        )
                        val snippet = quoted?.let { messageSnippet(it) } ?: "…"
                        Text(
                          snippet,
                          style =
                            MaterialTheme.typography.bodySmall.copy(
                              textAlign = TextAlign.Start,
                              textDirection =
                                if (lineIsRtl(snippet.lineSequence().firstOrNull().orEmpty()))
                                  androidx.compose.ui.text.style.TextDirection.Rtl
                                else androidx.compose.ui.text.style.TextDirection.Ltr,
                            ),
                          color = contentColor.copy(alpha = 0.85f),
                          maxLines = 2,
                          modifier = Modifier.fillMaxWidth(),
                        )
                      }
                    }
                  }
                }
                when (kind) {
                  "location" -> LocationCard(vm, m, contentColor)
                  "poll" -> PollCard(vm, m, contentColor)
                  else -> {
                    if (body.isNotBlank())
                      LinkedText(
                        body,
                        vm::mention,
                        contentColor,
                        onActions,
                        modifier =
                          Modifier.align(
                            if (lineIsRtl(body.lineSequence().firstOrNull().orEmpty()))
                              Alignment.Start
                            else Alignment.End
                          ),
                      )
                  }
                }
                mediaItems.forEach { media ->
                  MediaTile(vm, media, onDownload, contentColor)
                }
                if (caption.isNotBlank())
                  LinkedText(
                    caption,
                    vm::mention,
                    contentColor,
                    onActions,
                    modifier =
                      Modifier.align(
                        if (lineIsRtl(caption.lineSequence().firstOrNull().orEmpty()))
                          Alignment.Start
                        else Alignment.End
                      ),
                  )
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
                val time = remember(m) { timeLabel(m.text("created_at")) }
                if (time.isNotBlank())
                  Text(
                    time,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.75f),
                  )
                if (chatKind == "channel")
                  Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                  ) {
                    Icon(
                      painterResource(R.drawable.ic_eye),
                      contentDescription = "بازدید",
                      tint = contentColor.copy(alpha = 0.75f),
                      modifier = Modifier.size(15.dp),
                    )
                    Text(
                      compactCount(views),
                      style = MaterialTheme.typography.labelSmall,
                      color = contentColor.copy(alpha = 0.75f),
                    )
                  }
                if (chatKind == "group" && !mine && seenCount > 0)
                  Row(
                    Modifier.clickable { showSeenBy = true },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                  ) {
                    Icon(
                      painterResource(R.drawable.ic_eye),
                      contentDescription = "سین‌شده توسط",
                      tint = contentColor.copy(alpha = 0.75f),
                      modifier = Modifier.size(15.dp),
                    )
                    Text(
                      compactCount(seenCount.toLong()),
                      style = MaterialTheme.typography.labelSmall,
                      color = contentColor.copy(alpha = 0.75f),
                    )
                  }
                if (mine && chatKind != "channel") {
                  if (seenCount > 0)
                    Row(
                      Modifier.clickable { showSeenBy = true },
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                      Icon(
                        painterResource(R.drawable.ic_eye),
                        contentDescription = "دیده‌شده",
                        tint = Color(0xFF8CE8FF),
                        modifier = Modifier.size(15.dp),
                      )
                      Text(
                        seenCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF8CE8FF),
                        fontWeight = FontWeight.Bold,
                      )
                    }
                  Icon(
                    painterResource(R.drawable.ic_done_all),
                    contentDescription = if (seenCount > 0) "سین شد" else "ارسال شد، هنوز سین نشده",
                    tint =
                      if (seenCount > 0) Color(0xFF8CE8FF) else contentColor.copy(alpha = 0.5f),
                    modifier = Modifier.size(16.dp),
                  )
                }
              }
            }
          }
          Icon(
            painterResource(R.drawable.ic_heart),
            contentDescription = null,
            tint = Color(0xFFE0245E),
            modifier =
              Modifier.align(Alignment.Center)
                .size(72.dp)
                .graphicsLayer {
                  scaleX = heartScale.value
                  scaleY = heartScale.value
                  alpha = if (heartScale.value > 0f) 1f else 0f
                },
          )
        }
        // Reaction chips sit in normal flow below the bubble (same
        // corner as before), so they can never cover the time /
        // seen ticks inside it, for own or other messages alike.
        if (reactions.isNotEmpty())
          Row(
            Modifier.align(if (mine) Alignment.End else Alignment.Start)
              .padding(top = 4.dp)
              .padding(horizontal = 10.dp)
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            reactions.forEach { r ->
              val isMine =
                r.optBoolean("mine") ||
                  myReaction == (if (r.text("emoji") == "❤️") "❤" else r.text("emoji"))
              Surface(
                shape = RoundedCornerShape(14.dp),
                color =
                  if (isMine) SignalBlue else MaterialTheme.colorScheme.surfaceContainerHigh,
                shadowElevation = 3.dp,
                modifier =
                  Modifier.combinedClickable(
                    // Tap keeps toggling my reaction; in a group, long-press
                    // opens who reacted (also in the message actions).
                    onClick = { vm.reactEmoji(m, r.text("emoji")) },
                    onLongClick = {
                      if (chatKind == "group") {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        showReactionViewers = true
                      }
                    },
                  ),
              ) {
                Text(
                  r.text("emoji") + " " + compactCount(r.optLong("count")),
                  style = MaterialTheme.typography.labelMedium,
                  color = if (isMine) Color.White else MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                )
              }
            }
          }
      }
    }
  }
  senderProfile?.let { user -> UserProfileDialog(vm, user) { senderProfile = null } }
  if (showSeenBy) SeenByDialog(vm, m, seenCount) { showSeenBy = false }
  if (showReactionViewers)
    ReactionViewersDialog(vm, m) { showReactionViewers = false }
}

/**
 * Who has seen a message: cursor pagination (after=user id) with a lazy
 * infinite-scroll list, exactly like reaction viewers. The embedded
 * seen_by seed is only a placeholder; the first server page replaces it,
 * so an empty seed still fetches and a capped seed never truncates the
 * list. Loading, end-of-list, error and retry are explicit.
 */
@Composable
fun SeenByDialog(vm: MessengerViewModel, m: JSONObject, total: Int, onDismiss: () -> Unit) {
  val pageSize = 50
  var entries by
    remember(m.optLong("id")) {
      mutableStateOf(
        m.optJSONArray("seen_by")?.objects().orEmpty().distinctBy { it.optLong("id") }
      )
    }
  var loading by remember(m.optLong("id")) { mutableStateOf(false) }
  var end by remember(m.optLong("id")) { mutableStateOf(false) }
  var error by remember(m.optLong("id")) { mutableStateOf("") }
  var fetched by remember(m.optLong("id")) { mutableStateOf(false) }
  var cursor by remember(m.optLong("id")) { mutableLongStateOf(0L) }
  var profileUser by remember(m.optLong("id")) { mutableStateOf<JSONObject?>(null) }
  val scope = rememberCoroutineScope()
  val listState = rememberLazyListState()
  fun loadMore() {
    if (loading || end) return
    loading = true
    error = ""
    scope.launch {
      try {
        val after = cursor
        val cursorParam = if (after > 0) "after=$after&" else ""
        val more = vm.api.list("/messages/${m.optLong("id")}/seen?${cursorParam}limit=$pageSize")
        val merged =
          if (!fetched) more.distinctBy { it.optLong("id") }
          else (entries + more).distinctBy { it.optLong("id") }
        fetched = true
        val nextCursor = more.lastOrNull()?.optLong("id") ?: after
        if (more.size < pageSize || nextCursor <= after) end = true else cursor = nextCursor
        entries = merged
      } catch (e: Throwable) {
        error = e.message ?: "بارگذاری بینندگان ناموفق بود"
      } finally {
        loading = false
      }
    }
  }
  LaunchedEffect(m.optLong("id")) { loadMore() }
  InfiniteScrollEffect(listState, entries.size + 1) { if (error.isEmpty()) loadMore() }
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    title = {
      Text(
        if (total > 0) "سین‌شده توسط (${compactCount(total.toLong())})" else "سین‌شده توسط",
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        if (entries.isEmpty() && !loading && error.isEmpty())
          item { Text("هنوز کسی این پیام را ندیده است.") }
        itemsIndexed(
          entries,
          key = { i, e -> e.optLong("id").takeIf { it > 0 } ?: (-i - 1L) },
        ) { _, reader ->
          Row(
            Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(16.dp))
              .clickable { profileUser = reader }
              .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Avatar(vm, reader.text("name"), reader.optLong("avatar_id"), 44)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  reader.text("name").ifBlank { reader.text("username") },
                  style = MaterialTheme.typography.titleSmall,
                  maxLines = 1,
                )
                Badge(reader.text("badge"))
                if (reader.optLong("id") == vm.userId && vm.userId > 0)
                  Text(
                    "تو",
                    style = MaterialTheme.typography.labelSmall,
                    color = SignalBlue,
                    fontWeight = FontWeight.Bold,
                  )
              }
              UsernameText(
                reader.text("username"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
        if (loading)
          item {
            Row(
              Modifier.fillMaxWidth().padding(vertical = 12.dp),
              horizontalArrangement = Arrangement.Center,
            ) {
              CircularProgressIndicator(Modifier.size(26.dp), color = SignalBlue)
            }
          }
        if (error.isNotEmpty())
          item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(error, color = MaterialTheme.colorScheme.error)
              TextButton(onClick = { loadMore() }) { Text("تلاش دوباره") }
            }
          }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )
  profileUser?.let { user -> UserProfileDialog(vm, user) { profileUser = null } }
}

/**
 * Who reacted to a group message: emoji + profile per person, cursor
 * pagination with infinite scroll, tap a person to open their profile.
 *
 * Assumed API contract (same shape as /messages/{id}/seen and
 * /stories/{id}/viewers):
 *   GET /messages/{id}/reactions?after={lastUserId}&limit=50
 *   -> [ { "emoji": "🔥", "user": {publicUser} }, ... ] ordered by user id,
 *      a short page (< limit) means the end. Flat entries
 *      ({id, name, username, avatar_id, ..., emoji}) and a nested
 *      "reactor" object are also accepted by [profileUserOf].
 */
@Composable
fun ReactionViewersDialog(vm: MessengerViewModel, m: JSONObject, onDismiss: () -> Unit) {
  val pageSize = 50
  var entries by remember(m.optLong("id")) { mutableStateOf<List<JSONObject>>(emptyList()) }
  var loading by remember(m.optLong("id")) { mutableStateOf(false) }
  var end by remember(m.optLong("id")) { mutableStateOf(false) }
  var error by remember(m.optLong("id")) { mutableStateOf("") }
  var profileUser by remember(m.optLong("id")) { mutableStateOf<JSONObject?>(null) }
  val scope = rememberCoroutineScope()
  val listState = rememberLazyListState()
  val total =
    m.optJSONArray("reactions")?.objects().orEmpty().sumOf { it.optLong("count") }
  fun loadMore() {
    if (loading || end) return
    loading = true
    error = ""
    scope.launch {
      try {
        val after = entries.lastOrNull()?.let { profileUserOf(it).optLong("id") } ?: 0
        val cursor = if (after > 0) "after=$after&" else ""
        val more = vm.api.list("/messages/${m.optLong("id")}/reactions?${cursor}limit=$pageSize")
        val merged =
          (entries + more).distinctBy { profileUserOf(it).optLong("id") }
        // A short page is the end; so is a page that adds nobody new
        // (guards against a server ignoring the cursor looping forever).
        if (more.size < pageSize || merged.size == entries.size) end = true
        entries = merged
      } catch (e: Throwable) {
        error = e.message ?: "بارگذاری ری‌اکشن‌ها ناموفق بود"
      } finally {
        loading = false
      }
    }
  }
  LaunchedEffect(m.optLong("id")) { loadMore() }
  InfiniteScrollEffect(listState, entries.size + 1) { if (error.isEmpty()) loadMore() }
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    title = {
      Text(
        if (total > 0) "ری‌اکشن‌ها (${compactCount(total)})" else "ری‌اکشن‌ها",
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        if (entries.isEmpty() && !loading && error.isEmpty())
          item { Text("هنوز کسی به این پیام ری‌اکشن نداده است.") }
        itemsIndexed(entries, key = { i, e -> profileUserOf(e).optLong("id").takeIf { it > 0 } ?: (-i - 1L) }) { _, entry ->
          val user = profileUserOf(entry)
          Row(
            Modifier.fillMaxWidth()
              .clip(RoundedCornerShape(16.dp))
              .clickable { profileUser = user }
              .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Avatar(vm, user.text("name").ifBlank { user.text("username") }, user.optLong("avatar_id"), 44)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
              ) {
                Text(
                  user.text("name").ifBlank { user.text("username") },
                  style = MaterialTheme.typography.titleSmall,
                  maxLines = 1,
                )
                Badge(user.text("badge"))
                if (user.optLong("id") == vm.userId && vm.userId > 0)
                  Text(
                    "تو",
                    style = MaterialTheme.typography.labelSmall,
                    color = SignalBlue,
                    fontWeight = FontWeight.Bold,
                  )
              }
              UsernameText(
                user.text("username"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Text(
              entry.text("emoji").ifBlank { entry.optJSONObject("reaction")?.text("emoji").orEmpty() },
              style = MaterialTheme.typography.titleLarge,
            )
          }
        }
        if (loading)
          item {
            Row(
              Modifier.fillMaxWidth().padding(vertical = 12.dp),
              horizontalArrangement = Arrangement.Center,
            ) {
              CircularProgressIndicator(Modifier.size(26.dp), color = SignalBlue)
            }
          }
        if (error.isNotEmpty())
          item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(error, color = MaterialTheme.colorScheme.error)
              TextButton(onClick = { loadMore() }) { Text("تلاش دوباره") }
            }
          }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )
  profileUser?.let { user ->
    UserProfileDialog(vm, user) { profileUser = null }
  }
}

@Composable
fun LocationCard(vm: MessengerViewModel, m: JSONObject, contentColor: Color) {
  val context = LocalContext.current
  val loc = runCatching { JSONObject(m.text("body")) }.getOrNull()
  val lat = loc?.optDouble("latitude") ?: 0.0
  val lon = loc?.optDouble("longitude") ?: 0.0
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = contentColor.copy(alpha = 0.12f),
    modifier =
      Modifier.width(240.dp).clickable {
        runCatching {
            context.startActivity(
              Intent(Intent.ACTION_VIEW, Uri.parse("geo:$lat,$lon?q=$lat,$lon"))
            )
          }
          .onFailure { vm.error = "برنامهٔ نقشه نصب نیست" }
      },
  ) {
    Column {
      // Stylised map preview: soft streets grid + pin, no external tiles.
      Box(
        Modifier.fillMaxWidth()
          .height(110.dp)
          .background(Color(0xFFDCE9D8)),
        contentAlignment = Alignment.Center,
      ) {
        Canvas(Modifier.fillMaxSize()) {
          val street = Color.White.copy(alpha = 0.85f)
          val park = Color(0xFFB7D8AE)
          drawCircle(park, radius = size.minDimension * 0.32f, center = Offset(size.width * 0.18f, size.height * 0.25f))
          drawCircle(park, radius = size.minDimension * 0.22f, center = Offset(size.width * 0.85f, size.height * 0.8f))
          for (i in 1..3) {
            drawLine(street, Offset(0f, size.height * i / 4f), Offset(size.width, size.height * (i / 4f + 0.12f)), strokeWidth = 10f)
            drawLine(street, Offset(size.width * i / 4f, 0f), Offset(size.width * (i / 4f - 0.1f), size.height), strokeWidth = 8f)
          }
          drawLine(Color(0xFF9CC3E5), Offset(0f, size.height * 0.85f), Offset(size.width, size.height * 0.55f), strokeWidth = 14f)
        }
        Icon(
          painterResource(R.drawable.ic_location),
          contentDescription = null,
          tint = Color(0xFFD32F2F),
          modifier = Modifier.size(40.dp),
        )
      }
      Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
        Text(
          "موقعیت مکانی",
          style = MaterialTheme.typography.titleSmall,
          color = contentColor,
          fontWeight = FontWeight.Bold,
        )
        Text(
          "%.5f ، %.5f".format(lat, lon),
          style = MaterialTheme.typography.bodySmall,
          color = contentColor.copy(alpha = 0.8f),
        )
        Text(
          "برای باز کردن در نقشه بزن",
          style = MaterialTheme.typography.labelSmall,
          color = contentColor.copy(alpha = 0.7f),
        )
      }
    }
  }
}

@Composable
fun PollCard(vm: MessengerViewModel, m: JSONObject, contentColor: Color) {
  val p = m.optJSONObject("poll") ?: return
  LinkedText(p.text("question"), vm::mention, contentColor, wide = true)
  val options = p.optJSONArray("options") ?: return
  val counts = p.optJSONArray("counts")
  val total = (0 until options.length()).sumOf { counts?.optInt(it) ?: 0 }
  val choice = p.optInt("choice", -1)
  for (i in 0 until options.length()) {
    val count = counts?.optInt(i) ?: 0
    val percent = if (total > 0) count * 100 / total else 0
    Surface(
      shape = RoundedCornerShape(14.dp),
      color = contentColor.copy(alpha = 0.10f),
      modifier =
        Modifier.fillMaxWidth().clickable(enabled = !p.optBoolean("closed")) { vm.vote(m, i) },
    ) {
      Column {
        Row(
          Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (choice == i) {
            Icon(
              painterResource(R.drawable.ic_done_all),
              contentDescription = "رأی تو",
              tint = contentColor,
              modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.width(6.dp))
          }
          Text(
            options.optString(i),
            style =
              MaterialTheme.typography.bodyMedium.copy(
                textAlign = TextAlign.Start,
                textDirection =
                  if (lineIsRtl(options.optString(i))) androidx.compose.ui.text.style.TextDirection.Rtl
                  else androidx.compose.ui.text.style.TextDirection.Ltr,
              ),
            color = contentColor,
            modifier = Modifier.weight(1f),
          )
          Text(
            "$percent٪ · $count",
            style = MaterialTheme.typography.labelMedium,
            color = contentColor.copy(alpha = 0.85f),
            fontWeight = FontWeight.Bold,
          )
        }
        LinearProgressIndicator(
          progress = { percent / 100f },
          modifier =
            Modifier.fillMaxWidth()
              .padding(horizontal = 12.dp)
              .padding(bottom = 10.dp)
              .height(6.dp)
              .clip(RoundedCornerShape(3.dp)),
          color = if (choice == i) SignalBlue else contentColor.copy(alpha = 0.65f),
          trackColor = contentColor.copy(alpha = 0.18f),
        )
      }
    }
  }
  Text(
    if (p.optBoolean("closed")) "نظرسنجی بسته شده است" else "$total رأی",
    style = MaterialTheme.typography.labelSmall,
    color = contentColor.copy(alpha = 0.75f),
  )
}

private val linkPattern =
  java.util.regex.Pattern.compile(
    """(https?://[^\s<>\[\](){}"']+|www\.[^\s<>\[\](){}"']+|[a-z0-9][a-z0-9.-]*\.(com|ir|net|org|io|app|dev|me|co|info|xyz|online|site|tv|gg|link|pro|ai|cloud|tech|store|blog|news|live|chat|social|world|today|agency|center|company|digital|email|group|host|in|us|uk|de|fr|ru|cn|jp|kr|tr|ae|sa|qa|kw|om|bh|iq|af|pk)(/[^\s<>\[\](){}"']*)?)""",
    java.util.regex.Pattern.CASE_INSENSITIVE,
  )
private val mentionPattern =
  java.util.regex.Pattern.compile("""@[A-Za-z][A-Za-z0-9_]{2,31}""")
private val markdownLinkPattern =
  java.util.regex.Pattern.compile(
    """\[([^\]]+)\]\((https?://[^)\s]+|www\.[^)\s]+|[a-z0-9.-]+\.[a-z]{2,}[^)\s]*)\)""",
    java.util.regex.Pattern.CASE_INSENSITIVE,
  )

/**
 * Direction of one line by its first strong character, skipping emoji,
 * markdown markers, punctuation and spaces:
 * Persian/Arabic/Hebrew -> RTL (right), English/numbers/links -> LTR
 * (left). So "😀 سلام" is right-aligned and "😀 hello" left-aligned.
 * A line with no strong character (emoji/punctuation only) follows the
 * app's RTL direction.
 */
private fun lineIsRtl(line: String): Boolean {
  for (ch in line) {
    when {
      (ch in '\u0590'..'\u05FF' ||
        ch in '\u0600'..'\u06FF' ||
        ch in '\u0750'..'\u077F' ||
        ch in '\u08A0'..'\u08FF' ||
        ch in '\uFB50'..'\uFDFF' ||
        ch in '\uFE70'..'\uFEFF') && (ch.isLetter() || ch.isDigit()) -> return true
      ch.isLetter() || ch in '0'..'9' -> return false
      else -> continue
    }
  }
  return true
}

/**
 * Single-pass rich-text parser.
 *
 * The old implementation copied `text.substring(i)` and re-ran link,
 * mention and seven marker searches over the whole remainder for every
 * token: quadratic on a long, link-heavy message, repeated whenever the
 * LazyColumn disposed and recreated the bubble. This scans the original
 * string once with anchored matchers, only attempts link/mention matching
 * at a word boundary (so fragments inside ss:// config tokens are not
 * linkified), remembers markers with no closing pair instead of rescanning
 * for them, and caps formatting nesting.
 */
private fun androidx.compose.ui.text.AnnotatedString.Builder.appendRich(
  text: String,
  primary: Color,
  monoBg: Color,
  revealedSpoilers: Set<Int> = emptySet(),
  spoilerBase: Int = 0,
  start: Int = 0,
  end: Int = text.length,
  depth: Int = 0,
) {
  if (start >= end) return
  if (depth > 6) {
    append(text.substring(start, end))
    return
  }
  val deadMarkers = HashSet<String>()
  fun findClose(marker: String, from: Int): Int {
    if (marker in deadMarkers) return -1
    val found = text.indexOf(marker, from)
    if (found < 0 || found + marker.length > end) {
      deadMarkers += marker
      return -1
    }
    return found
  }
  fun boundary(at: Int): Boolean =
    at == start || text[at - 1].isWhitespace() || text[at - 1] in "([{\"'«<"
  var i = start
  while (i < end) {
    // Markdown / formatting markers.
    val marker =
      when {
        text.startsWith("```", i) -> "```"
        text.startsWith("||", i) -> "||"
        text.startsWith("**", i) -> "**"
        text.startsWith("__", i) -> "__"
        text.startsWith("~~", i) -> "~~"
        text[i] == '`' -> "`"
        else -> null
      }
    if (marker != null) {
      val close = findClose(marker, i + marker.length)
      if (close > i + marker.length) {
        when (marker) {
          "```" ->
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = monoBg)) {
              append(text.substring(i + 3, close).trim('\n'))
            }
          "`" -> {
            pushStringAnnotation("mono", text.substring(i + 1, close))
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = monoBg)) {
              append(text.substring(i + 1, close))
            }
            pop()
          }
          "||" -> {
            val key = spoilerBase + i
            pushStringAnnotation("spoiler", key.toString())
            if (key in revealedSpoilers)
              withStyle(SpanStyle(background = monoBg.copy(alpha = 0.55f))) {
                appendRich(text, primary, monoBg, revealedSpoilers, spoilerBase, i + 2, close, depth + 1)
              }
            else
              withStyle(
                SpanStyle(background = monoBg.copy(alpha = 0.95f), color = Color.Transparent)
              ) {
                append("▒".repeat((close - i - 2).coerceIn(3, 24)))
              }
            pop()
          }
          else -> {
            val style =
              when (marker) {
                "**" -> SpanStyle(fontWeight = FontWeight.Bold)
                "__" -> SpanStyle(fontStyle = FontStyle.Italic)
                else -> SpanStyle(textDecoration = TextDecoration.LineThrough)
              }
            withStyle(style) {
              appendRich(
                text, primary, monoBg, revealedSpoilers, spoilerBase,
                i + marker.length, close, depth + 1,
              )
            }
          }
        }
        i = close + marker.length
        continue
      }
      // Unmatched marker: emit it literally and move on (no rescans).
      append(marker)
      i += marker.length
      continue
    }
    if (text[i] == '[') {
      val matcher = markdownLinkPattern.matcher(text).region(i, end)
      if (matcher.lookingAt()) {
        val url = matcher.group(2)
        pushStringAnnotation("url", if (url.startsWith("http", true)) url else "https://$url")
        withStyle(SpanStyle(color = primary, textDecoration = TextDecoration.Underline)) {
          appendRich(
            text, primary, monoBg, revealedSpoilers, spoilerBase,
            matcher.start(1), matcher.end(1), depth + 1,
          )
        }
        pop()
        i = matcher.end()
        continue
      }
      append('[')
      i++
      continue
    }
    // Link / mention only at a word boundary.
    if (boundary(i) && (text[i] == '@' || text[i].isLetterOrDigit())) {
      if (text[i] == '@') {
        val matcher = mentionPattern.matcher(text).region(i, end)
        if (matcher.lookingAt()) {
          val value = matcher.group()
          pushStringAnnotation("mention", value.drop(1).lowercase())
          withStyle(SpanStyle(color = primary, fontWeight = FontWeight.SemiBold)) {
            append(value)
          }
          pop()
          i = matcher.end()
          continue
        }
      } else {
        // Cheap gate: a link needs a dot or scheme in this token. Scanning
        // the token once here also gives the plain-run length on failure.
        var tokenEnd = i
        var hasDot = false
        while (tokenEnd < end && !text[tokenEnd].isWhitespace()) {
          if (text[tokenEnd] == '.') hasDot = true
          tokenEnd++
        }
        if (hasDot) {
          val matcher = linkPattern.matcher(text).region(i, end)
          if (matcher.lookingAt()) {
            var value = matcher.group()
            while (value.isNotEmpty() && value.last() in ".,;:!?؟،؛)]}»")
              value = value.dropLast(1)
            if (value.isNotEmpty()) {
              pushStringAnnotation(
                "url",
                if (value.startsWith("http", true)) value else "https://$value",
              )
              withStyle(SpanStyle(color = primary, textDecoration = TextDecoration.Underline)) {
                append(value)
              }
              pop()
              i += value.length
              continue
            }
          }
        }
        // Plain word: consume it in one append, but stop before an inner
        // formatting marker so a**b** still formats.
        var wordEnd = i + 1
        while (
          wordEnd < tokenEnd &&
            text[wordEnd] !in "`*_~|[" &&
            !(text[wordEnd] == '|' )
        ) wordEnd++
        append(text.substring(i, wordEnd))
        i = wordEnd
        continue
      }
    }
    // Plain run until the next possible token start.
    var j = i + 1
    while (j < end) {
      val ch = text[j]
      if (ch in "`*_~|[" || ch == '\n') break
      if (
        (ch == '@' || ch.isLetterOrDigit()) &&
          (text[j - 1].isWhitespace() || text[j - 1] in "([{\"'«<")
      ) break
      j++
    }
    append(text.substring(i, j))
    i = j
  }
}

// Bounded process-wide cache: a long message scrolled off-screen and back
// must not be re-parsed. Spoiler-revealed variants are not cached.
private data class RichTextKey(val text: String, val primary: Color, val monoBg: Color, val spoilerBase: Int)

private val richTextCache =
  object : LinkedHashMap<RichTextKey, AnnotatedString>(96, 0.75f, true) {
    override fun removeEldestEntry(
      eldest: MutableMap.MutableEntry<RichTextKey, AnnotatedString>?
    ): Boolean = size > 96
  }

private fun cachedRichText(
  text: String,
  primary: Color,
  monoBg: Color,
  revealedSpoilers: Set<Int>,
  spoilerBase: Int,
): AnnotatedString {
  if (revealedSpoilers.isNotEmpty() || text.length < 80)
    return buildAnnotatedString { appendRich(text, primary, monoBg, revealedSpoilers, spoilerBase) }
  val key = RichTextKey(text, primary, monoBg, spoilerBase)
  synchronized(richTextCache) { richTextCache[key]?.let { return it } }
  val built = buildAnnotatedString { appendRich(text, primary, monoBg, revealedSpoilers, spoilerBase) }
  synchronized(richTextCache) { richTextCache[key] = built }
  return built
}

private data class TextLineGroup(val text: String, val rtl: Boolean, val base: Int)

@Composable
fun LinkedText(text: String, onMention: (String) -> Unit, color: Color = MaterialTheme.colorScheme.onSurface, onLongClick: () -> Unit = {}, wide: Boolean = false, modifier: Modifier = Modifier) {
  val primary = if (color == Color.White) Color(0xFFBBD3FF) else SignalBlue
  val monoBg = color.copy(alpha = 0.18f)
  var revealedSpoilers by remember(text) { mutableStateOf<Set<Int>>(emptySet()) }
  // Very long messages start collapsed: measuring/laying out thousands of
  // characters (often dozens of config links) inside a scrolling list is
  // the visible jank. The full text is one tap away and copy/actions in
  // the message menu always use the complete body.
  val collapsible = !wide && text.length > 1400
  var expanded by remember(text) { mutableStateOf(false) }
  val displayText =
    remember(text, collapsible, expanded) {
      if (!collapsible || expanded) text
      else {
        val cut = text.lastIndexOf('\n', 1200).takeIf { it > 700 }
          ?: text.lastIndexOf(' ', 1200).takeIf { it > 700 }
          ?: 1200
        text.substring(0, cut).trimEnd() + "…"
      }
    }
  // Consecutive lines with the same direction share one Text/layout/pointer
  // handler instead of one composition per line.
  val groups =
    remember(displayText) {
      val out = mutableListOf<TextLineGroup>()
      var base = 0
      for (line in displayText.split("\n")) {
        val rtl = lineIsRtl(line)
        val last = out.lastOrNull()
        if (last != null && last.rtl == rtl)
          out[out.lastIndex] = last.copy(text = last.text + "\n" + line)
        else out += TextLineGroup(line, rtl, base)
        base += line.length + 1
      }
      out
    }
  val useIntrinsic = !wide && displayText.length <= 280 && groups.size <= 4
  Column(modifier.then(if (useIntrinsic) Modifier.width(IntrinsicSize.Max) else Modifier.fillMaxWidth())) {
    groups.forEach { group ->
      key(group.base) {
        LinkedTextGroup(
          group = group,
          primary = primary,
          monoBg = monoBg,
          color = color,
          revealedSpoilers = revealedSpoilers,
          onToggleSpoiler = { key ->
            revealedSpoilers =
              if (key in revealedSpoilers) revealedSpoilers - key else revealedSpoilers + key
          },
          onMention = onMention,
          onLongClick = onLongClick,
        )
      }
    }
    if (collapsible)
      TextButton(onClick = { expanded = !expanded }) {
        Text(if (expanded) "نمایش کمتر" else "نمایش کامل پیام", fontWeight = FontWeight.Bold)
      }
  }
}

@Composable
private fun LinkedTextGroup(
  group: TextLineGroup,
  primary: Color,
  monoBg: Color,
  color: Color,
  revealedSpoilers: Set<Int>,
  onToggleSpoiler: (Int) -> Unit,
  onMention: (String) -> Unit,
  onLongClick: () -> Unit,
) {
  val context = LocalContext.current
  val annotated =
    remember(group, primary, monoBg, revealedSpoilers) {
      cachedRichText(group.text, primary, monoBg, revealedSpoilers, group.base)
    }
  val currentAnnotated by rememberUpdatedState(annotated)
  val currentToggle by rememberUpdatedState(onToggleSpoiler)
  val currentOnMention by rememberUpdatedState(onMention)
  val currentOnLongClick by rememberUpdatedState(onLongClick)
  CompositionLocalProvider(
    androidx.compose.ui.platform.LocalLayoutDirection provides
      if (group.rtl) androidx.compose.ui.unit.LayoutDirection.Rtl
      else androidx.compose.ui.unit.LayoutDirection.Ltr
  ) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
      // Plain holder, not snapshot state: writing layout results must not
      // recompose the text that produced them.
      val layoutHolder =
        remember(group.text) { arrayOfNulls<androidx.compose.ui.text.TextLayoutResult>(1) }
      Text(
        annotated,
        style =
          MaterialTheme.typography.bodyLarge.copy(
            color = color,
            textAlign = TextAlign.Start,
            textDirection =
              if (group.rtl) androidx.compose.ui.text.style.TextDirection.Rtl
              else androidx.compose.ui.text.style.TextDirection.Ltr,
          ),
        onTextLayout = { layoutHolder[0] = it },
        modifier = Modifier.pointerInput(group.text) {
          detectTapGestures(
            onLongPress = { currentOnLongClick() },
            onTap = { pos ->
              val offset = layoutHolder[0]?.getOffsetForPosition(pos) ?: return@detectTapGestures
              val current = currentAnnotated
              current.getStringAnnotations("spoiler", offset, offset).firstOrNull()?.let {
                currentToggle(it.item.toIntOrNull() ?: -1)
              }
                ?: current.getStringAnnotations("mono", offset, offset).firstOrNull()?.let {
                  val clipboard =
                    context.getSystemService(android.content.ClipboardManager::class.java)
                  clipboard?.setPrimaryClip(
                    android.content.ClipData.newPlainText("mono", it.item)
                  )
                  android.widget.Toast.makeText(context, "کپی شد ✓", android.widget.Toast.LENGTH_SHORT)
                    .show()
                }
                ?: current.getStringAnnotations("url", offset, offset).firstOrNull()?.let {
                  runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.item)))
                  }
                }
                ?: current.getStringAnnotations("mention", offset, offset).firstOrNull()?.let {
                  currentOnMention(it.item)
                }
            },
          )
        },
      )
    }
  }
}

@Composable
fun MediaTile(
  vm: MessengerViewModel,
  media: JSONObject,
  onDownload: (JSONObject) -> Unit,
  contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
  val context = LocalContext.current
  var playing by remember(media.optLong("id")) { mutableStateOf(false) }
  var viewing by remember(media.optLong("id")) { mutableStateOf(false) }
  if (media.optBoolean("removed")) {
    Text("فایل طبق سیاست نگهداری حذف‌شده است", style = MaterialTheme.typography.bodySmall, color = contentColor)
    return
  }
  val mediaId = media.optLong("id")
  when {
    (media.text("kind") == "image" || media.text("kind") == "avatar") && mediaId > 0 -> {
      val imageRequest =
        remember(mediaId, vm.api.store.token) {
          ImageRequest.Builder(context)
            .data(vm.api.mediaUrl(mediaId))
            .addHeader("Authorization", "Bearer " + vm.api.store.token)
            .size(780, 900)
            .memoryCacheKey("media-$mediaId-780")
            .diskCacheKey("media-$mediaId")
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .crossfade(false)
            .build()
        }
      AsyncImage(
        imageRequest,
        contentDescription = media.text("name"),
        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        modifier =
          Modifier.width(260.dp)
            .heightIn(min = 140.dp, max = 300.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable { viewing = true },
      )
      if (viewing)
        ImageViewerDialog(vm, media, onDownload) { viewing = false }
    }
    media.text("kind") == "voice" || media.text("kind") == "music" ->
      VoicePlayer(vm, media, contentColor)
    media.text("kind") == "video" -> {
      if (playing && mediaId > 0) InlinePlayer(vm, media)
      else
        Box(
          Modifier.width(260.dp)
            .height(170.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.Black.copy(alpha = 0.82f))
            .clickable { playing = true },
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(shape = CircleShape, color = SignalBlue, modifier = Modifier.size(58.dp)) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  painterResource(R.drawable.ic_play),
                  contentDescription = "پخش ویدیو",
                  tint = Color.White,
                  modifier = Modifier.size(30.dp),
                )
              }
            }
            Spacer(Modifier.height(8.dp))
            Text(
              media.text("name").ifBlank { "ویدیو" },
              color = Color.White,
              style = MaterialTheme.typography.bodySmall,
              maxLines = 1,
              modifier = Modifier.padding(horizontal = 14.dp),
            )
          }
        }
    }
    media.text("name").isNotBlank() ->
      // File card
      Surface(
        shape = RoundedCornerShape(16.dp),
        color = contentColor.copy(alpha = 0.12f),
        modifier = Modifier.width(250.dp).clickable { onDownload(media) },
      ) {
        Row(
          Modifier.padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Surface(shape = CircleShape, color = SignalBlue, modifier = Modifier.size(46.dp)) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                painterResource(R.drawable.ic_attach),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
              )
            }
          }
          Column(Modifier.weight(1f)) {
            Text(
              media.text("name"),
              style = MaterialTheme.typography.bodyMedium,
              color = contentColor,
              fontWeight = FontWeight.SemiBold,
              maxLines = 2,
            )
            Text(
              fileSizeLabel(media.optLong("size")) + " · برای دانلود بزن",
              style = MaterialTheme.typography.bodySmall,
              color = contentColor.copy(alpha = 0.75f),
            )
          }
          Icon(
            painterResource(R.drawable.ic_download),
            contentDescription = "دانلود فایل",
            tint = contentColor,
            modifier = Modifier.size(20.dp),
          )
        }
      }
  }
  val progress = vm.downloads[mediaId]
  if (progress != null) {
    Row(
      Modifier.padding(vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
          progress = { progress },
          modifier = Modifier.size(40.dp),
          color = contentColor,
          trackColor = contentColor.copy(alpha = 0.25f),
          strokeWidth = 4.dp,
        )
        Text(
          "${(progress * 100).toInt()}٪",
          style = MaterialTheme.typography.labelSmall,
          color = contentColor,
        )
      }
      LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)),
        color = contentColor,
        trackColor = contentColor.copy(alpha = 0.25f),
      )
      FilledIconButton(
        onClick = { vm.cancelDownload(mediaId) },
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = Color(0xFFC62828),
            contentColor = Color.White,
          ),
        modifier = Modifier.size(38.dp),
      ) {
        Icon(
          painterResource(R.drawable.ic_close),
          contentDescription = "لغو دانلود",
          modifier = Modifier.size(18.dp),
        )
      }
    }
  } else if (media.text("kind") != "document")
    TextButton(onClick = { onDownload(media) }) {
      Icon(
        painterResource(R.drawable.ic_download),
        contentDescription = null,
        tint = contentColor.copy(alpha = 0.85f),
        modifier = Modifier.size(16.dp),
      )
      Spacer(Modifier.width(6.dp))
      Text("دانلود · ${fileSizeLabel(media.optLong("size"))}", color = contentColor.copy(alpha = 0.85f))
    }
}

fun fileSizeLabel(size: Long): String =
  when {
    size >= 1024 * 1024 -> "%.1f MB".format(size / 1048576.0)
    size >= 1024 -> "${size / 1024} KB"
    else -> "$size B"
  }

fun durationLabel(ms: Long): String {
  if (ms <= 0) return "۰:۰۰"
  val total = ms / 1000
  return "%d:%02d".format(total / 60, total % 60)
}

/** Voice/music player backed by the app-wide player (keeps playing outside the chat). */
@Composable
fun VoicePlayer(vm: MessengerViewModel, media: JSONObject, contentColor: Color) {
  val context = LocalContext.current
  val mediaId = media.optLong("id")
  val current = AudioPlayback.mediaId == mediaId
  val isPlaying = current && AudioPlayback.isPlaying
  val position = if (current) AudioPlayback.position else 0L
  val duration = if (current) AudioPlayback.duration else 0L
  val progress = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
  Column(Modifier.width(270.dp).padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      FilledIconButton(
        onClick = { AudioPlayback.toggle(context, vm, media) },
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = if (contentColor == Color.White) Color.White else SignalBlue,
            contentColor = if (contentColor == Color.White) SignalBlue else Color.White,
          ),
        modifier = Modifier.size(48.dp),
      ) {
        Icon(
          painterResource(if (isPlaying) R.drawable.ic_stop else R.drawable.ic_play),
          contentDescription = if (isPlaying) "توقف" else "پخش ویس",
        )
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        CompositionLocalProvider(
          androidx.compose.ui.platform.LocalLayoutDirection provides
            androidx.compose.ui.unit.LayoutDirection.Ltr
        ) {
          Row(
            Modifier.fillMaxWidth().height(30.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.5.dp),
          ) {
            val bars = 28
            for (i in 0 until bars) {
              val seed = ((mediaId * 31 + i * 17) % 23).toInt()
              val height = 6 + (seed * seed % 24)
              Box(
                Modifier.width(3.dp)
                  .height(height.dp)
                  .clip(RoundedCornerShape(2.dp))
                  .background(
                    if (i.toFloat() / bars <= progress) contentColor
                    else contentColor.copy(alpha = 0.35f)
                  )
              )
            }
          }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          CompositionLocalProvider(
            androidx.compose.ui.platform.LocalLayoutDirection provides
              androidx.compose.ui.unit.LayoutDirection.Ltr
          ) {
            Text(
              durationLabel(if (isPlaying || position > 0) position else duration) +
                if (duration > 0) " / " + durationLabel(duration) else "",
              style = MaterialTheme.typography.labelSmall,
              color = contentColor.copy(alpha = 0.85f),
            )
          }
          Text(
            if (media.text("kind") == "music") media.text("name").ifBlank { "موسیقی" } else "پیام صوتی",
            style = MaterialTheme.typography.labelSmall,
            color = contentColor.copy(alpha = 0.7f),
            maxLines = 1,
          )
        }
      }
    }
    CompositionLocalProvider(
      androidx.compose.ui.platform.LocalLayoutDirection provides
        androidx.compose.ui.unit.LayoutDirection.Ltr
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(
          onClick = { if (current) AudioPlayback.seekBy(-10_000) },
          enabled = current,
          contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        ) { Text("-10s", color = contentColor) }
        Slider(
          value = progress,
          onValueChange = { if (current) AudioPlayback.seekToFraction(it) },
          enabled = current && duration > 0,
          modifier = Modifier.weight(1f).height(28.dp),
          colors =
            SliderDefaults.colors(
              thumbColor = contentColor,
              activeTrackColor = contentColor,
              inactiveTrackColor = contentColor.copy(alpha = 0.3f),
            ),
        )
        TextButton(
          onClick = { if (current) AudioPlayback.seekBy(10_000) },
          enabled = current,
          contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        ) { Text("+10s", color = contentColor) }
      }
    }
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
  var fullscreen by remember(mediaId) { mutableStateOf(false) }
  val isVideo = media.text("kind") == "video"
  if (fullscreen && isVideo) {
    androidx.compose.ui.window.Dialog(
      onDismissRequest = { fullscreen = false },
      properties =
        androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
      Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
          factory = {
            PlayerView(it).apply {
              this.player = player
              useController = true
              setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            }
          },
          update = { it.player = player },
          modifier = Modifier.fillMaxSize(),
        )
        FilledIconButton(
          onClick = { fullscreen = false },
          colors =
            IconButtonDefaults.filledIconButtonColors(
              containerColor = Color.Black.copy(alpha = 0.55f),
              contentColor = Color.White,
            ),
          modifier = Modifier.align(Alignment.TopStart).padding(14.dp).size(44.dp),
        ) {
          Icon(painterResource(R.drawable.ic_close), contentDescription = "خروج از تمام‌صفحه")
        }
        Text(
          media.text("name").ifBlank { "ویدیو" },
          color = Color.White,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 1,
          modifier = Modifier.align(Alignment.TopCenter).padding(top = 22.dp, start = 70.dp, end = 70.dp),
        )
      }
    }
  } else {
    Box {
      AndroidView(
        factory = {
          PlayerView(it).apply {
            this.player = player
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
          }
        },
        update = { it.player = player },
        modifier =
          Modifier.fillMaxWidth()
            .height(if (isVideo) 220.dp else 90.dp)
            .clip(RoundedCornerShape(14.dp)),
      )
      if (isVideo)
        FilledIconButton(
          onClick = { fullscreen = true },
          colors =
            IconButtonDefaults.filledIconButtonColors(
              containerColor = Color.Black.copy(alpha = 0.55f),
              contentColor = Color.White,
            ),
          modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(38.dp),
        ) {
          Icon(
            painterResource(R.drawable.ic_explore),
            contentDescription = "تمام‌صفحه",
            modifier = Modifier.size(20.dp),
          )
        }
    }
  }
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

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun MessageActions(
  vm: MessengerViewModel,
  m: JSONObject,
  onDismiss: () -> Unit,
  onForward: () -> Unit,
  onShowReactionViewers: () -> Unit = {},
) {
  val clipboard = LocalClipboardManager.current
  var confirm by remember { mutableStateOf<String?>(null) }
  val chat = vm.selected
  val mine = m.optLong("sender_id") == vm.userId && vm.userId > 0
  val myPerms =
    remember(chat?.optLong("id")) {
      runCatching { JSONObject(chat?.text("my_permissions")?.ifBlank { "{}" } ?: "{}") }
        .getOrDefault(JSONObject())
    }
  val isOwner = vm.userId > 0 && chat?.optLong("owner_id") == vm.userId
  fun allowed(perm: String) =
    chat?.text("kind") == "direct" || isOwner || myPerms.optBoolean(perm)
  AlertDialog(
    onDismissRequest = onDismiss,
    shape = RoundedCornerShape(28.dp),
    title = {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
        // Multi-emoji reaction picker (admin-restricted set when set).
        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp, top = 2.dp),
        ) {
          allowedReactions(chat).forEach { emoji ->
            val selected =
              vm.myReactionOn(m) == (if (emoji == "❤️") "❤" else emoji)
            Surface(
              shape = RoundedCornerShape(999.dp),
              color = if (selected) SignalBlue else MaterialTheme.colorScheme.surfaceContainerHigh,
              shadowElevation = if (selected) 6.dp else 2.dp,
              modifier =
                Modifier.clickable {
                  vm.reactEmoji(m, emoji)
                  onDismiss()
                },
            ) {
              Text(
                emoji,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
              )
            }
          }
        }
        if (
          chat?.text("kind") != "channel" || chat.optBoolean("can_post") || isOwner
        )
        ActionRow(R.drawable.ic_reply, "پاسخ") {
          vm.reply = m
          vm.editing = null
          onDismiss()
        }
        ActionRow(R.drawable.ic_share, "فوروارد") { onForward() }
        if (
          chat?.text("kind") == "group" &&
            m.optJSONArray("reactions")?.objects().orEmpty().isNotEmpty()
        )
          ActionRow(R.drawable.ic_eye, "چه کسانی ری‌اکشن دادند؟") { onShowReactionViewers() }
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
        val editHours =
          if (chat?.text("kind") == "direct")
            vm.me?.optJSONObject("limits")?.optInt("edit_private_hours", 24) ?: 24
          else vm.me?.optJSONObject("limits")?.optInt("edit_group_hours", 48) ?: 48
        val editAdmin =
          chat?.text("kind") != "direct" &&
            (isOwner || myPerms.optBoolean("delete_messages") ||
              myPerms.optBoolean("manage_admins") || myPerms.optBoolean("edit_info"))
        val createdAt = parseServerTime(m.text("created_at"))
        val canEdit =
          editAdmin || editHours == 0 || createdAt == null ||
            java.time.Duration.between(createdAt, java.time.ZonedDateTime.now()).toHours() < editHours
        if (m.optLong("sender_id") == vm.userId && vm.userId > 0 && canEdit)
          ActionRow(R.drawable.ic_edit, "ویرایش") {
            vm.editing = m
            vm.reply = null
            onDismiss()
          }
        if (allowed("pin")) {
          val pinned = vm.pins.any { it.optLong("id") == m.optLong("id") }
          ActionRow(R.drawable.ic_pin, if (pinned) "برداشتن سنجاق" else "سنجاق کردن") {
            vm.messageAction(m, if (pinned) "unpin" else "pin")
            onDismiss()
          }
        }
        if (!mine) ActionRow(R.drawable.ic_flag, "گزارش") { confirm = "report" }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (chat?.text("kind") != "channel")
          ActionRow(R.drawable.ic_delete, "حذف برای من", danger = true) { confirm = "self" }
        if (mine || allowed("delete_messages"))
          ActionRow(R.drawable.ic_delete, "حذف برای همه", danger = true) { confirm = "all" }
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )

  when (confirm) {
    "self" ->
      ConfirmDialog(
        title = "حذف برای من؟",
        text = "این پیام فقط از دستگاه تو حذف می‌شود و دیگران همچنان آن را می‌بینند.",
        confirmLabel = "حذف برای من",
        onDismiss = { confirm = null },
      ) {
        vm.messageAction(m, "self")
        onDismiss()
      }
    "all" ->
      ConfirmDialog(
        title = "حذف برای همه؟",
        text = "این پیام برای همهٔ اعضای گفتگو حذف می‌شود و قابل بازگشت نیست.",
        confirmLabel = "حذف برای همه",
        onDismiss = { confirm = null },
      ) {
        vm.messageAction(m, "all")
        onDismiss()
      }
    "report" ->
      ReportDialog(
        title = "گزارش این پیام",
        onDismiss = { confirm = null },
      ) { category, reason ->
        vm.messageAction(m, "report", category, reason)
        onDismiss()
      }
  }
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
        colors = signalButtonColors(),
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

/** Recording bar: pulsing red dot, animated waveform, elapsed time, cancel/stop. */
@Composable
fun RecordingBar(elapsedMs: Long, onCancel: () -> Unit, onStop: () -> Unit) {
  val pulse = remember { Animatable(0.35f) }
  LaunchedEffect(Unit) {
    while (true) {
      pulse.animateTo(1f, tween(450))
      pulse.animateTo(0.35f, tween(450))
    }
  }
  Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
    Row(
      Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Box(
        Modifier.size(14.dp)
          .clip(CircleShape)
          .background(Color(0xFFC62828).copy(alpha = pulse.value))
      )
      Text(
        durationLabel(elapsedMs),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
      )
      Row(
        Modifier.weight(1f).height(30.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        val tick = (elapsedMs / 200).toInt()
        for (i in 0 until 24) {
          val seed = ((i * 17 + tick * 7) % 23)
          Box(
            Modifier.width(3.dp)
              .height((6 + seed).dp)
              .clip(RoundedCornerShape(2.dp))
              .background(Color(0xFFC62828).copy(alpha = 0.75f))
          )
        }
      }
      TextButton(onClick = onCancel) { Text("لغو", color = Color(0xFFC62828)) }
      FilledIconButton(
        onClick = onStop,
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = Color(0xFFC62828),
            contentColor = Color.White,
          ),
        modifier = Modifier.size(46.dp),
      ) {
        Icon(painterResource(R.drawable.ic_stop), contentDescription = "پایان ضبط و پیش‌نمایش")
      }
    }
  }
}

/** Voice preview: play/pause locally, then send (upload starts only then) or cancel. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VoicePreviewBar(file: File, onCancel: () -> Unit, onSend: () -> Unit) {
  val context = LocalContext.current
  var player by remember(file) { mutableStateOf<ExoPlayer?>(null) }
  var playing by remember(file) { mutableStateOf(false) }
  var position by remember(file) { mutableLongStateOf(0L) }
  var duration by remember(file) { mutableLongStateOf(0L) }
  DisposableEffect(file) { onDispose { player?.release() } }
  LaunchedEffect(player, playing) {
    while (player != null) {
      position = player?.currentPosition ?: 0L
      duration = player?.duration?.takeIf { it > 0 } ?: duration
      if (player?.playbackState == androidx.media3.common.Player.STATE_ENDED) {
        playing = false
        position = 0L
        player?.seekTo(0)
        player?.pause()
      }
      delay(200)
    }
  }
  Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
    Row(
      Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      FilledIconButton(
        onClick = {
          val existing = player
          if (existing == null) {
            player =
              ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                prepare()
                playWhenReady = true
              }
            playing = true
          } else if (playing) {
            existing.pause()
            playing = false
          } else {
            existing.play()
            playing = true
          }
        },
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = SignalBlue,
            contentColor = Color.White,
          ),
        modifier = Modifier.size(46.dp),
      ) {
        Icon(
          painterResource(if (playing) R.drawable.ic_stop else R.drawable.ic_play),
          contentDescription = if (playing) "توقف پیش‌نمایش" else "پخش پیش‌نمایش",
        )
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("پیش‌نمایش ویس", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        LinearProgressIndicator(
          progress = {
            if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
          },
          modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)),
          color = SignalBlue,
          trackColor = MaterialTheme.colorScheme.surface,
        )
        Text(
          durationLabel(if (playing || position > 0) position else duration),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      TextButton(
        onClick = {
          player?.release()
          player = null
          onCancel()
        }
      ) {
        Text("لغو", color = Color(0xFFC62828))
      }
      FilledIconButton(
        onClick = {
          player?.release()
          player = null
          onSend()
        },
        colors =
          IconButtonDefaults.filledIconButtonColors(
            containerColor = SignalBlue,
            contentColor = Color.White,
          ),
        modifier = Modifier.size(46.dp),
      ) {
        Icon(
          painterResource(R.drawable.ic_send),
          contentDescription = "ارسال ویس",
          modifier = Modifier.graphicsLayer(scaleX = -1f),
        )
      }
    }
  }
}
