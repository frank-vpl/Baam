package org.baam.messenger

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun StoriesScreen(vm: MessengerViewModel) {
  var audience by remember { mutableStateOf("public") }
  var storyFilter by remember { mutableStateOf("all") }
  var caption by remember { mutableStateOf("") }
  var viewerAuthor by remember { mutableStateOf<Int?>(null) }
  var deleteStory by remember { mutableStateOf<JSONObject?>(null) }
  val contactIds = remember(vm.contacts) { vm.contacts.map { it.optLong("id") }.toSet() }
  val groups =
    remember(vm.storyList, storyFilter, contactIds) {
      vm.storyList.filter { story ->
        when (storyFilter) {
          "public" -> story.text("audience") == "public"
          "contacts" -> story.optLong("user_id") == vm.userId || story.optLong("user_id") in contactIds
          else -> true
        }
      }.groupBy { it.optLong("user_id") }.values.map { xs ->
        xs.sortedBy { it.optLong("id") }
      }
    }
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) vm.publishStory(uri, caption, audience) { caption = "" }
    }
  LaunchedEffect(Unit) { vm.loadStories(); vm.loadContacts() }
  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
    Spacer(Modifier.height(8.dp))
    Text("استوری‌ها", style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(10.dp))
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
      Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("all" to "همه", "public" to "عمومی", "contacts" to "فقط مخاطبان").forEach { (key, label) ->
          Surface(shape = RoundedCornerShape(12.dp), color = if (storyFilter == key) MaterialTheme.colorScheme.surface else Color.Transparent, shadowElevation = if (storyFilter == key) 2.dp else 0.dp, modifier = Modifier.weight(1f).clickable { storyFilter = key }) {
            Text(label, textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontWeight = if (storyFilter == key) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal, color = if (storyFilter == key) SignalBlue else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 9.dp))
          }
        }
      }
    }
    LazyRow(
      contentPadding = PaddingValues(vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      item {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier =
            Modifier.width(72.dp).clickable { picker.launch(arrayOf("image/*", "video/*")) },
        ) {
          Box(contentAlignment = Alignment.BottomEnd) {
            Avatar(
              vm,
              vm.me?.optJSONObject("user")?.text("name").orEmpty(),
              vm.me?.optJSONObject("user")?.optLong("avatar_id") ?: 0,
              64,
            )
            Surface(shape = CircleShape, color = SignalBlue, modifier = Modifier.size(22.dp)) {
              Icon(
                painterResource(R.drawable.ic_add),
                contentDescription = "استوری تازه",
                tint = Color.White,
                modifier = Modifier.padding(3.dp),
              )
            }
          }
          Spacer(Modifier.height(4.dp))
          Text("استوری تو", style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
      }
      items(groups.indices.toList(), key = { groups[it].first().optLong("user_id") }) { gi ->
        val story = groups[gi].last()
        val author = story.optJSONObject("author")
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier = Modifier.width(72.dp).clickable { viewerAuthor = gi },
        ) {
          Box(
            Modifier.size(66.dp)
              .clip(CircleShape)
              .border(2.5.dp, SignalBlue, CircleShape)
              .padding(3.dp)
          ) {
            Avatar(vm, author?.text("name").orEmpty(), author?.optLong("avatar_id") ?: 0, 58)
          }
          Spacer(Modifier.height(4.dp))
          Text(
            author?.text("name").orEmpty(),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (groups[gi].size > 1)
            Text(
              "${groups[gi].size} استوری",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
      }
    }
    if (groups.isEmpty())
      Text(
        "هنوز استوری‌ای نیست؛ با دکمهٔ + عکس، ویدیو یا متن منتشر کن.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 12.dp),
      )
    Field(caption, { caption = it }, "متن یا کپشن استوری")
    vm.uploads.forEach { upload ->
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
              "در حال آپلود استوری: ${upload.name}",
              style = MaterialTheme.typography.bodySmall,
              maxLines = 1,
              modifier = Modifier.weight(1f),
            )
            Text(
              "${(upload.progress * 100).toInt()}٪",
              style = MaterialTheme.typography.labelSmall,
              color = SignalBlue,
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
          Icon(
            painterResource(R.drawable.ic_close),
            contentDescription = "لغو آپلود استوری",
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FilterChip(
        audience == "public",
        { audience = "public" },
        label = { Text("عمومی") },
        colors = signalChipColors(),
      )
      FilterChip(
        audience == "contacts",
        { audience = "contacts" },
        label = { Text("مخاطبان من") },
        colors = signalChipColors(),
      )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(
        onClick = { picker.launch(arrayOf("image/*", "video/*")) },
        enabled = !vm.busy,
        modifier = Modifier.weight(1f),
      ) {
        Text("عکس یا ویدیو")
      }
      OutlinedButton(
        onClick = {
          vm.launch {
            vm.api.call(
              "POST",
              "/stories",
              obj("media_id" to 0, "caption" to caption, "audience" to audience),
            )
            vm.storyList = vm.api.list("/stories")
            caption = ""
            vm.error = "استوری متنی منتشر شد"
          }
        },
        enabled = !vm.busy && caption.isNotBlank(),
        modifier = Modifier.weight(1f),
      ) {
        Text("استوری متنی")
      }
    }
    Text(
      "روی آواتار هر نفر بزن تا استوری‌هایش مثل تلگرام و واتس‌اپ پشت سر هم پخش شوند.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(top = 12.dp),
    )
    LaunchedEffect(vm.storyList.size) {
      if (vm.storyList.size >= 30 && vm.storyList.size % 30 == 0) vm.loadStories(true)
    }
  }
  viewerAuthor?.let { start ->
    StoryViewer(
      vm,
      groups,
      start,
      onClose = { viewerAuthor = null },
      onDelete = { deleteStory = it },
    )
  }
  deleteStory?.let { story ->
    ConfirmDialog(
      title = "حذف استوری؟",
      text = "استوری تو برای همه حذف می‌شود و قابل بازگشت نیست.",
      confirmLabel = "حذف استوری",
      onDismiss = { deleteStory = null },
    ) {
      vm.launch {
        vm.api.call("DELETE", "/stories/${story.optLong("id")}")
        vm.error = "استوری حذف شد ✓"
        vm.storyList = vm.api.list("/stories")
        viewerAuthor = null
      }
    }
  }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun StoryViewer(
  vm: MessengerViewModel,
  groups: List<List<JSONObject>>,
  startAuthor: Int,
  onClose: () -> Unit,
  onDelete: (JSONObject) -> Unit,
) {
  var authorIdx by remember { mutableIntStateOf(startAuthor.coerceIn(0, groups.lastIndex)) }
  var storyIdx by remember { mutableIntStateOf(0) }
  var progress by remember { mutableFloatStateOf(0f) }
  var paused by remember { mutableStateOf(false) }
  var holdPaused by remember { mutableStateOf(false) }
  val effectivePaused = paused || holdPaused
  var showViewers by remember { mutableStateOf(false) }
  var viewers by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var viewersLoading by remember { mutableStateOf(false) }
  var viewersEnd by remember { mutableStateOf(false) }
  var viewersError by remember { mutableStateOf("") }
  var viewersRetry by remember { mutableIntStateOf(0) }
  var viewerProfile by remember { mutableStateOf<JSONObject?>(null) }
  var mediaLoaded by remember { mutableStateOf(false) }
  val stories = groups.getOrNull(authorIdx).orEmpty()
  val story = stories.getOrNull(storyIdx) ?: return
  val media = story.optJSONObject("media")
  val kind = story.text("kind").ifBlank { media?.text("kind").orEmpty() }
  fun next() {
    if (storyIdx < stories.lastIndex) storyIdx++
    else if (authorIdx < groups.lastIndex) {
      authorIdx++
      storyIdx = 0
    } else onClose()
  }
  fun previous() {
    if (storyIdx > 0) storyIdx--
    else if (authorIdx > 0) {
      authorIdx--
      storyIdx = groups[authorIdx].lastIndex
    }
  }
  LaunchedEffect(story.optLong("id")) {
    progress = 0f
    showViewers = false
    viewers = emptyList()
    viewersEnd = false
    viewersError = ""
    viewerProfile = null
    mediaLoaded = false
    if (story.optLong("user_id") != vm.userId)
      runCatching { vm.api.call("POST", "/stories/${story.optLong("id")}/view") }
  }
  LaunchedEffect(story.optLong("id"), effectivePaused, kind, mediaLoaded) {
    if (kind == "video") return@LaunchedEffect
    if (kind == "image" && media != null && !mediaLoaded) return@LaunchedEffect
    val totalMs = 5000L
    var elapsed = (progress * totalMs).toLong()
    while (!effectivePaused && elapsed < totalMs) {
      kotlinx.coroutines.delay(50)
      elapsed += 50
      progress = elapsed.toFloat() / totalMs
    }
    if (!effectivePaused && elapsed >= totalMs) next()
  }
  androidx.compose.ui.window.Dialog(
    onDismissRequest = onClose,
    properties =
      androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
      when {
        kind == "video" && media != null ->
          StoryVideo(vm, media, effectivePaused, { progress = it }) { if (!effectivePaused) next() }
        kind == "image" && media != null ->
          coil.compose.AsyncImage(
            coil.request.ImageRequest.Builder(androidx.compose.ui.platform.LocalContext.current)
              .data(vm.api.mediaUrl(media.optLong("id")))
              .addHeader("Authorization", "Bearer " + vm.api.store.token)
              .build(),
            contentDescription = story.text("caption"),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            onSuccess = { mediaLoaded = true },
            onError = { mediaLoaded = true },
            modifier = Modifier.fillMaxSize(),
          )
        else ->
          Box(
            Modifier.fillMaxSize()
              .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                  listOf(SignalBlue, Color(0xFF123B73))
                )
              )
              .padding(32.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              story.text("caption"),
              color = Color.White,
              style = MaterialTheme.typography.headlineMedium,
              textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
          }
      }
      // Tap zones: right = previous, left = next (RTL reading
      // direction). Holding the center pauses the story (progress
      // bar and video); releasing resumes from the same point.
      Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxHeight().clickable { next() })
        Box(
          Modifier.weight(2f).fillMaxHeight().pointerInput(story.optLong("id")) {
            detectTapGestures(
              onPress = {
                holdPaused = true
                try {
                  tryAwaitRelease()
                } finally {
                  holdPaused = false
                }
              }
            )
          }
        )
        Box(Modifier.weight(1f).fillMaxHeight().clickable { previous() })
      }
      Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          stories.indices.forEach { i ->
            LinearProgressIndicator(
              progress = {
                when {
                  i < storyIdx -> 1f
                  i == storyIdx -> progress
                  else -> 0f
                }
              },
              modifier = Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp)),
              color = Color.White,
              trackColor = Color.White.copy(alpha = 0.35f),
            )
          }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          val author = story.optJSONObject("author")
          Avatar(vm, author?.text("name").orEmpty(), author?.optLong("avatar_id") ?: 0, 40)
          Spacer(Modifier.width(10.dp))
          Column(Modifier.weight(1f)) {
            Text(author?.text("name").orEmpty(), color = Color.White)
            Text(
              story.text("created_at").take(16).replace('T', ' '),
              color = Color.White.copy(alpha = 0.75f),
              style = MaterialTheme.typography.labelSmall,
            )
          }
          TextButton(onClick = { paused = !paused }) {
            Text(if (paused) "ادامه" else "توقف", color = Color.White)
          }
          if (story.optLong("user_id") == vm.userId) {
            TextButton(onClick = { paused = true; showViewers = true }) {
              Icon(
                painterResource(R.drawable.ic_eye),
                contentDescription = "بینندگان استوری",
                tint = Color.White,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(4.dp))
              Text(compactCount(story.optLong("view_count")), color = Color.White)
            }
            TextButton(onClick = { onDelete(story) }) { Text("حذف", color = Color.White) }
          }
          FilledIconButton(
            onClick = onClose,
            colors =
              IconButtonDefaults.filledIconButtonColors(
                containerColor = Color.Black.copy(alpha = 0.45f),
                contentColor = Color.White,
              ),
          ) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "بستن استوری")
          }
        }
      }
      if (showViewers && story.optLong("user_id") == vm.userId) {
        val viewersListState = rememberLazyListState()
        val viewersScope = rememberCoroutineScope()
        fun loadViewers() {
          if (viewersLoading || viewersEnd) return
          viewersLoading = true
          viewersError = ""
          viewersScope.launch {
            try {
              val after = viewers.lastOrNull()?.let { profileUserOf(it).optLong("id") } ?: 0
              val cursor = if (after > 0) "after=$after&" else ""
              val more =
                vm.api.list("/stories/${story.optLong("id")}/viewers?${cursor}limit=50")
              val merged =
                (viewers + more).distinctBy { profileUserOf(it).optLong("id") }
              if (more.size < 50 || merged.size == viewers.size) viewersEnd = true
              viewers = merged
            } catch (e: Throwable) {
              viewersError = e.message ?: "بارگذاری بینندگان ناموفق بود"
            } finally {
              viewersLoading = false
            }
          }
        }
        LaunchedEffect(showViewers, viewersRetry) { loadViewers() }
        InfiniteScrollEffect(viewersListState, viewers.size + 1) { if (viewersError.isEmpty()) loadViewers() }
        AlertDialog(
          onDismissRequest = { showViewers = false; paused = false },
          shape = RoundedCornerShape(28.dp),
          title = { Text("بینندگان استوری") },
          text = {
            LazyColumn(
              state = viewersListState,
              modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              if (viewers.isEmpty() && !viewersLoading && viewersEnd && viewersError.isEmpty())
                item { Text("هنوز کسی این استوری را ندیده است.") }
              itemsIndexed(viewers, key = { i, e -> profileUserOf(e).optLong("id").takeIf { it > 0 } ?: (-i - 1L) }) { _, viewer ->
                val user = profileUserOf(viewer)
                Row(
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { viewerProfile = user }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                ) {
                  Avatar(
                    vm,
                    user.text("name").ifBlank { user.text("username") },
                    user.optLong("avatar_id"),
                    44,
                  )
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
                    }
                    UsernameText(
                      user.text("username"),
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                  }
                }
              }
              if (viewersLoading)
                item {
                  Row(
                    Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                  ) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = SignalBlue)
                  }
                }
              if (viewersError.isNotEmpty())
                item {
                  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(viewersError, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { viewersRetry++ }) { Text("تلاش دوباره") }
                  }
                }
            }
          },
          confirmButton = {
            TextButton(onClick = { showViewers = false; paused = false }) { Text("بستن") }
          },
        )
        // Tap a viewer -> their profile, over the still-open viewers list.
        viewerProfile?.let { user ->
          UserProfileDialog(vm, user) { viewerProfile = null }
        }
      }
      if (kind != "text" && story.text("caption").isNotBlank())
        Surface(
          color = Color.Black.copy(alpha = 0.55f),
          shape = RoundedCornerShape(16.dp),
          modifier = Modifier.align(Alignment.BottomCenter).padding(18.dp),
        ) {
          Text(
            story.text("caption"),
            color = Color.White,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
          )
        }
    }
  }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun StoryVideo(
  vm: MessengerViewModel,
  media: JSONObject,
  paused: Boolean,
  onProgress: (Float) -> Unit,
  onEnded: () -> Unit,
) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val mediaId = media.optLong("id")
  val player =
    remember(mediaId) {
      androidx.media3.exoplayer.ExoPlayer.Builder(context)
        .setMediaSourceFactory(
          androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context)
            .setDataSourceFactory(
              androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(vm.api.client)
                .setDefaultRequestProperties(
                  mapOf("Authorization" to "Bearer ${vm.api.store.token}")
                )
            )
        )
        .build()
        .apply {
          setMediaItem(
            androidx.media3.common.MediaItem.fromUri(vm.api.mediaUrl(mediaId))
          )
          prepare()
          playWhenReady = true
        }
    }
  DisposableEffect(player) { onDispose { player.release() } }
  LaunchedEffect(paused) { player.playWhenReady = !paused }
  LaunchedEffect(player) {
    while (true) {
      val d = player.duration
      if (d > 0) onProgress((player.currentPosition.toFloat() / d).coerceIn(0f, 1f))
      if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
        onEnded()
        break
      }
      kotlinx.coroutines.delay(200)
    }
  }
  androidx.compose.ui.viewinterop.AndroidView(
    factory = {
      androidx.media3.ui.PlayerView(it).apply {
        this.player = player
        useController = false
      }
    },
    update = { it.player = player },
    modifier = Modifier.fillMaxSize(),
  )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ChatInfoScreen(vm: MessengerViewModel, onBack: () -> Unit) {
  val c = vm.selected ?: return
  val cid = c.optLong("id")
  // Pending direct chat: exists only locally until the first message.
  val pending = c.optBoolean("pending_direct") || cid <= 0
  val forced = isForcedConversation(c)
  val kind = c.text("kind")
  val direct = kind == "direct"
  val isOwner = vm.userId > 0 && c.optLong("owner_id") == vm.userId
  val myPerms =
    remember(cid, c.text("my_permissions")) {
      runCatching { JSONObject(c.text("my_permissions").ifBlank { "{}" }) }
        .getOrDefault(JSONObject())
    }
  fun allowed(perm: String) = isOwner || myPerms.optBoolean(perm)
  var title by remember(cid) { mutableStateOf(c.text("title")) }
  var slug by remember(cid) { mutableStateOf(c.text("slug")) }
  var convBio by remember(cid) { mutableStateOf(c.text("bio")) }
  var isContact by remember(cid) { mutableStateOf(false) }
  var public by remember(cid) { mutableStateOf(c.text("visibility") == "public") }
  var members by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
  var showBans by remember(cid) { mutableStateOf(false) }
  var showMembers by remember(cid) { mutableStateOf(false) }
  var identity by remember { mutableStateOf("") }
  var deleteConfirm by remember(cid) { mutableStateOf(false) }
  var deleteConfirmFinal by remember(cid) { mutableStateOf(false) }
  var leaveConfirm by remember { mutableStateOf(false) }
  var clearConfirm by remember { mutableStateOf(false) }
  var deleteSelfConfirm by remember { mutableStateOf(false) }
  var deletePhotoConfirm by remember { mutableStateOf(false) }
  var blockConfirm by remember { mutableStateOf(false) }
  var removeContactConfirm by remember { mutableStateOf(false) }
  var reportConfirm by remember { mutableStateOf(false) }
  var blocked by remember { mutableStateOf(false) }
  var muted by remember { mutableStateOf(false) }
  var soundMuted by remember { mutableStateOf(false) }
  val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null)
        vm.launch {
          val media = vm.api.upload(uri, "avatar", "avatar")
          vm.selected =
            vm.api.json("PATCH", "/conversations/$cid", obj("avatar_id" to media.optLong("id")))
        }
    }
  LaunchedEffect(cid) {
    if (pending) return@LaunchedEffect
    vm.launch {
      if (direct) members = vm.api.list("/conversations/$cid/members")
      val mine = vm.api.json("GET", "/conversations/$cid")
      muted = mine.optJSONObject("member")?.optBoolean("muted") ?: false
      soundMuted = mine.optJSONObject("member")?.optBoolean("sound_muted") ?: false
      if (direct) {
        val peerId =
          members.firstOrNull { (it.optJSONObject("user")?.optLong("id") ?: 0) != vm.userId }
            ?.optJSONObject("user")?.optLong("id") ?: 0
        isContact = vm.api.list("/contacts").any { it.optLong("id") == peerId }
        blocked =
          vm.api.list("/blocks").any {
            it.optLong("UserID") == peerId || it.optLong("user_id") == peerId
          }
      }
    }
  }
  val peer =
    members.firstOrNull { (it.optJSONObject("user")?.optLong("id") ?: 0) != vm.userId }
      ?.optJSONObject("user")
      ?: if (pending)
        obj(
          "id" to c.optLong("peer_id"),
          "name" to c.text("pending_peer_name").ifBlank { c.text("title") },
          "username" to c.text("pending_peer_username"),
          "bio" to c.text("pending_peer_bio"),
          "badge" to c.text("pending_peer_badge"),
          "avatar_id" to c.optLong("pending_peer_avatar_id"),
          "online" to c.optBoolean("pending_peer_online"),
          "last_seen_at" to c.text("pending_peer_last_seen_at"),
        )
      else null
  if (showBans && !direct) {
    ConversationBanListScreen(vm, c) { showBans = false }
    return
  }
  if (showMembers && !direct) {
    ConversationMembersScreen(vm, c, allowed("manage_admins")) { showMembers = false }
    return
  }
  Column(Modifier.fillMaxSize()) {
    Header(if (direct) "اطلاعات کاربر" else "اطلاعات گفتگو", onBack)
    val infoState = rememberLazyListState()
    LazyColumn(
      state = infoState,
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      item {
        // Hero card
        Surface(
          shape = RoundedCornerShape(28.dp),
          color = MaterialTheme.colorScheme.surfaceVariant,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Avatar(
              vm,
              if (direct) peer?.text("name").orEmpty().ifBlank { c.text("title") } else c.text("title"),
              if (direct) peer?.optLong("avatar_id") ?: c.optLong("avatar_id") else c.optLong("avatar_id"),
              96,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(
                if (direct) peer?.text("name").orEmpty().ifBlank { c.text("title") } else c.text("title"),
                style = MaterialTheme.typography.headlineSmall,
              )
              Badge(if (direct) peer?.text("badge").orEmpty() else c.text("badge"))
            }
            when {
              direct && peer != null ->
                UsernameText(peer.text("username"), style = MaterialTheme.typography.bodyMedium)
              c.text("slug").isNotBlank() ->
                UsernameText(c.text("slug"), style = MaterialTheme.typography.bodyMedium)
              else ->
                Text(
                  if (kind == "channel") "کانال" else "گروه",
                  color = SignalBlue,
                  style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (direct && peer != null) {
              Text(
                presenceLabel(peer.optBoolean("online"), peer.text("last_seen_at")),
                color =
                  if (peer.optBoolean("online")) Color(0xFF2E9E5B)
                  else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
              )
              Text(
                peer.text("bio").ifBlank { "بیویی ثبت نشده است." },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.clickable(enabled = peer.text("bio").isNotBlank()) {
                  clipboard.setText(androidx.compose.ui.text.AnnotatedString(peer.text("bio")))
                  vm.error = "بیو کپی شد ✓"
                }.padding(horizontal = 12.dp, vertical = 4.dp),
              )
            }
            if (!direct && c.text("bio").isNotBlank())
              Text(
                c.text("bio"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.clickable {
                  clipboard.setText(androidx.compose.ui.text.AnnotatedString(c.text("bio")))
                  vm.error = "بیو کپی شد ✓"
                }.padding(horizontal = 12.dp, vertical = 4.dp),
              )
          }
        }
      }
      if (direct && peer != null) {
        item {
          Button(
            onClick = {
              if (isContact) {
                removeContactConfirm = true
              } else
                vm.launch {
                  vm.api.call("POST", "/contacts", obj("identity" to peer.text("username")))
                  isContact = true
                  vm.error = "به مخاطبان اضافه شد ✓"
                  vm.contacts = vm.api.list("/contacts")
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(26.dp),
            colors = if (isContact) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.error) else signalButtonColors(),
          ) { Text(if (isContact) "حذف از مخاطبان" else "افزودن به مخاطبان") }
        }
        item {
          Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
              InfoRow("آیدی", "@${peer.text("username")}") {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString("@${peer.text("username")}"))
                vm.error = "آیدی کپی شد ✓"
              }
              InfoRow("شناسهٔ کاربری", peer.optLong("id").toString()) {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(peer.optLong("id").toString()))
                vm.error = "شناسه کپی شد ✓"
              }
              if (peer.text("bio").isNotBlank()) InfoRow("بیو", peer.text("bio")) {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(peer.text("bio")))
                vm.error = "بیو کپی شد ✓"
              }
            }
          }
        }
      }
      if (!direct) {
        item {
          Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
              if (c.text("slug").isNotBlank())
                InfoRow("آیدی", "@${c.text("slug")}") {
                  clipboard.setText(androidx.compose.ui.text.AnnotatedString("@${c.text("slug")}"))
                  vm.error = "آیدی کپی شد ✓"
                }
              InfoRow("شناسه", cid.toString()) {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(cid.toString()))
                vm.error = "شناسه کپی شد ✓"
              }
              InfoRow("نوع", if (kind == "channel") "کانال" else "گروه")
            }
          }
        }
      }
      if (!direct && allowed("edit_info")) {
        item {
          val slugAvailability =
            rememberAvailability(vm, "conversation", slug, current = c.text("slug"))
          val slugError =
            if ((public || slug.isNotBlank()) && !isValidUsernameId(slug)) UsernameIdErrorFa
            else slugAvailability.error
          Field(title, { title = it }, "عنوان")
          Spacer(Modifier.height(10.dp))
          Field(convBio, { if (it.length <= 500) convBio = it }, "بیو")
          Spacer(Modifier.height(10.dp))
          Field(slug, { slug = it }, "آیدی عمومی", error = slugError)
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(public, { public = it }, colors = signalSwitchColors())
            Text("عمومی و قابل‌جستجو")
          }
          Button(
            onClick = {
              if (slugError != null || slugAvailability.checking)
                return@Button
              vm.launch {
                vm.selected =
                  vm.api.json(
                    "PATCH",
                    "/conversations/$cid",
                    obj(
                      "title" to title,
                      "bio" to convBio,
                      "slug" to normalizeUsernameId(slug),
                      "visibility" to if (public) "public" else "private",
                    ),
                  )
                vm.error = "اطلاعات با موفقیت ذخیره شد ✓"
              }
            },
            enabled = slugError == null && !slugAvailability.checking,
            shape = RoundedCornerShape(22.dp),
            colors = signalButtonColors(),
          ) {
            Text("ذخیره اطلاعات")
          }
          Spacer(Modifier.height(14.dp))
          Text("ری‌اکشن‌های مجاز", style = MaterialTheme.typography.titleSmall)
          Text(
            "اگر چیزی انتخاب نکنی همه مجازند. برای محدود کردن، فقط مجازها را انتخاب کن؛ ری‌اکشن‌های تند هم در فهرست هست.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          var allowedSel by
            remember(c.optLong("id")) {
              mutableStateOf(
                runCatching {
                    val a = org.json.JSONArray(c.text("allowed_reactions"))
                    (0 until a.length()).map { a.optString(it) }.toSet()
                  }
                  .getOrDefault(emptySet())
              )
            }
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(vertical = 8.dp),
          ) {
            ReactionPalette.forEach { emoji ->
              FilterChip(
                selected = emoji in allowedSel,
                onClick = {
                  allowedSel =
                    if (emoji in allowedSel) allowedSel - emoji else allowedSel + emoji
                },
                label = { Text(emoji) },
                colors = signalChipColors(),
              )
            }
          }
          Button(
            onClick = {
              vm.launch {
                vm.selected =
                  vm.api.json(
                    "PATCH",
                    "/conversations/$cid",
                    obj(
                      "allowed_reactions" to
                        org.json.JSONArray(allowedSel.toList()),
                    ),
                  )
                vm.error = "ری‌اکشن‌های مجاز ذخیره شد ✓"
              }
            },
            shape = RoundedCornerShape(22.dp),
            colors = signalButtonColors(),
          ) { Text("ذخیره ری‌اکشن‌های مجاز") }
          Row {
            TextButton(onClick = { picker.launch(arrayOf("image/*")) }) { Text("تغییر عکس") }
            TextButton(onClick = { deletePhotoConfirm = true }) { Text("حذف عکس") }
          }
        }
      }
      if (!direct && allowed("invite")) {
        item {
          Field(identity, { identity = it }, "دعوت با ایمیل یا آیدی")
          TextButton(
            onClick = {
              vm.launch {
                vm.api.call("POST", "/conversations/$cid/invite", obj("identity" to identity))
                vm.error = "دعوت با موفقیت ارسال شد ✓"
                identity = ""
              }
            }
          ) {
            Text("ارسال دعوت برای تأیید کاربر")
          }
        }
      }
      if (!pending) item {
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
            Switch(
              muted,
              { v ->
                vm.launch {
                  vm.api.call("PATCH", "/conversations/$cid/members/${vm.userId}", obj("muted" to v))
                  vm.error = if (v) "اعلان این گفتگو بی‌صدا شد ✓" else "اعلان این گفتگو فعال شد ✓"
                  muted = v
                  vm.chats =
                    vm.chats.map {
                      if (it.optLong("id") == cid) JSONObject(it.toString()).put("muted", v) else it
                    }
                }
              },
              colors = signalSwitchColors(),
            )
            Text("بی‌صدا کردن اعلان این گفتگو")
          }
        }
      }
      if (!pending) item {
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
            Switch(
              !soundMuted,
              { v ->
                vm.launch {
                  vm.api.call(
                    "PATCH",
                    "/conversations/$cid/members/${vm.userId}",
                    obj("sound_muted" to !v),
                  )
                  vm.error = if (v) "صدای این گفتگو فعال شد ✓" else "صدای این گفتگو خاموش شد ✓"
                  soundMuted = !v
                  vm.chats =
                    vm.chats.map {
                      if (it.optLong("id") == cid)
                        JSONObject(it.toString()).put("sound_muted", !v)
                      else it
                    }
                }
              },
              colors = signalSwitchColors(),
            )
            Text("صدای این گفتگو")
          }
        }
      }
      if (direct && peer != null) {
        item {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
              onClick = { blockConfirm = true },
              modifier = Modifier.fillMaxWidth().height(52.dp),
              shape = RoundedCornerShape(26.dp),
              colors =
                ButtonDefaults.outlinedButtonColors(
                  contentColor = MaterialTheme.colorScheme.error
                ),
            ) {
              Text(if (blocked) "رفع مسدودی کاربر" else "مسدود کردن کاربر")
            }
            if (!pending) {
              OutlinedButton(
                onClick = { clearConfirm = true },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
              ) { Text("پاک کردن تاریخچه برای من") }
              OutlinedButton(
                onClick = { deleteSelfConfirm = true },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
              ) { Text("حذف گفتگو برای من") }
            }
            OutlinedButton(
              onClick = { reportConfirm = true },
              modifier = Modifier.fillMaxWidth().height(52.dp),
              shape = RoundedCornerShape(26.dp),
            ) {
              Icon(painterResource(R.drawable.ic_flag), contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("گزارش کاربر")
            }
          }
        }
      }
      if (!direct && (allowed("remove_members") || allowed("manage_admins"))) {
        item {
          OutlinedButton(
            onClick = { showBans = true },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(26.dp),
          ) {
            Text("اعضای حذف‌شده و مسدود")
          }
        }
      }
      if (!direct) {
        item {
          OutlinedButton(
            onClick = { showMembers = true },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(26.dp),
          ) {
            val count = c.optLong("member_count")
            Text(if (count > 0) "اعضا و مدیران ($count)" else "اعضا و مدیران")
          }
        }
        item {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
              onClick = { clearConfirm = true },
              modifier = Modifier.fillMaxWidth().height(52.dp),
              shape = RoundedCornerShape(26.dp),
            ) { Text("پاک کردن تاریخچه برای من") }
            if (direct)
              OutlinedButton(
                onClick = { deleteSelfConfirm = true },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
              ) { Text("حذف گفتگو برای من") }
            if (!direct && forced) {
              Surface(
                shape = RoundedCornerShape(24.dp),
                color = SignalBlue.copy(alpha = 0.12f),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text(
                  "🔒 عضویت در این ${if (kind == "channel") "کانال" else "گروه"} اجباری است و امکان خروج از آن نیست.",
                  style = MaterialTheme.typography.bodyMedium,
                  color = SignalBlue,
                  modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
              }
              OutlinedButton(
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
              ) {
                Text("خروج از گفتگو ممکن نیست")
              }
            } else if (!direct && !isOwner)
              OutlinedButton(
                onClick = { leaveConfirm = true },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
              ) {
                Text("خروج از گفتگو")
              }
            if (!direct && isOwner)
              TextButton(onClick = { deleteConfirm = true }) {
                Text("حذف ${if (kind == "channel") "کانال" else "گروه"}")
              }
          }
        }
      }
    }
  }
  if (removeContactConfirm && peer != null)
    ConfirmDialog(
      title = "حذف از مخاطبان؟",
      text = "«${peer.text("name")}» از مخاطبان تو حذف می‌شود. گفتگو و پیام‌ها حذف نمی‌شوند.",
      confirmLabel = "حذف از مخاطبان",
      onDismiss = { removeContactConfirm = false },
    ) {
      vm.launch {
        vm.api.call("DELETE", "/contacts/${peer.optLong("id")}")
        isContact = false
        vm.error = "مخاطب حذف شد ✓"
        vm.contacts = vm.api.list("/contacts")
      }
    }
  if (blockConfirm && peer != null)
    ConfirmDialog(
      title = if (blocked) "رفع مسدودی؟" else "مسدود کردن کاربر؟",
      text =
        if (blocked) "«${peer.text("name")}» دوباره می‌تواند به تو پیام بدهد."
        else "«${peer.text("name")}» برای تو مسدود می‌شود و دیگر نمی‌تواند به تو پیام بدهد.",
      confirmLabel = if (blocked) "رفع مسدودی" else "مسدود کردن",
      onDismiss = { blockConfirm = false },
    ) {
      vm.launch {
        if (blocked) vm.api.call("DELETE", "/blocks/${peer.optLong("id")}")
        else vm.api.call("PUT", "/blocks/${peer.optLong("id")}")
        vm.error = if (blocked) "کاربر از مسدودی خارج شد ✓" else "کاربر مسدود شد ✓"
        blocked = !blocked
      }
    }
  if (reportConfirm && peer != null)
    ReportDialog(
      title = "گزارش «${peer.text("name")}»",
      onDismiss = { reportConfirm = false },
    ) { category, reason ->
      vm.launch {
        vm.api.call(
          "POST",
          "/reports",
          obj("target_type" to "user", "target_id" to peer.optLong("id"), "category" to category, "reason" to reason),
        )
        vm.error = "گزارش با موفقیت ارسال شد ✓"
      }
    }
  // Deleting a group/channel is destructive for every member, so the
  // manager/owner must confirm twice, in two sequential dialogs.
  val deleteKindLabel = if (kind == "channel") "کانال" else "گروه"
  if (deleteConfirm)
    ConfirmDialog(
      title = "حذف $deleteKindLabel؟",
      text =
        "«${c.text("title")}» برای همهٔ اعضا حذف می‌شود و همهٔ پیام‌ها و " +
          "فایل‌های این $deleteKindLabel برای همیشه پاک می‌شوند. " +
          "این کار قابل بازگشت نیست. ادامه می‌دهی؟",
      confirmLabel = "ادامهٔ حذف",
      onDismiss = { deleteConfirm = false },
    ) {
      deleteConfirm = false
      deleteConfirmFinal = true
    }
  if (deleteConfirmFinal)
    ConfirmDialog(
      title = "تأیید نهایی حذف $deleteKindLabel",
      text =
        "مطمئنی؟ با حذف «${c.text("title")}»، همهٔ پیام‌ها، عکس‌ها، " +
          "ویدیوها و فایل‌های این $deleteKindLabel برای همیشه حذف می‌شوند " +
          "و هیچ راهی برای برگرداندنشان نیست.",
      confirmLabel = "بله، برای همیشه حذف کن",
      onDismiss = { deleteConfirmFinal = false },
    ) {
      deleteConfirmFinal = false
      vm.launch {
        try {
          vm.api.call("DELETE", "/conversations/$cid")
        } catch (e: Throwable) {
          if (!vm.isNotFound(e)) throw e
        }
        vm.error = "$deleteKindLabel حذف شد ✓"
        vm.removeChatLocally(c)
        runCatching { vm.refreshLists() }
      }
    }
  if (clearConfirm)
    ConfirmDialog(
      title = "پاک کردن تاریخچه؟",
      text = "همهٔ پیام‌ها فقط برای تو پاک می‌شوند؛ دیگران همچنان آن‌ها را می‌بینند.",
      confirmLabel = "پاک کن",
      onDismiss = { clearConfirm = false },
    ) { vm.clearHistory(c) }
  if (deleteSelfConfirm)
    ConfirmDialog(
      title = "حذف گفتگو برای من؟",
      text = "گفتگو و تاریخچه‌اش فقط برای تو حذف می‌شود؛ طرف مقابل همچنان آن را دارد.",
      confirmLabel = "حذف کن",
      onDismiss = { deleteSelfConfirm = false },
    ) { vm.deleteChatSelf(c) }
  if (leaveConfirm)
    ConfirmDialog(
      title = "خروج از گفتگو؟",
      text = "از این گروه یا کانال خارج می‌شوی و دیگر پیام‌های تازه را نمی‌بینی.",
      confirmLabel = "خروج از گفتگو",
      onDismiss = { leaveConfirm = false },
    ) {
      vm.launch {
        try {
          vm.api.call("DELETE", "/conversations/$cid/members/${vm.userId}")
        } catch (e: Throwable) {
          if (!vm.isNotFound(e)) throw e
        }
        vm.error = "از گفتگو خارج شدی ✓"
        vm.removeChatLocally(c)
        runCatching { vm.refreshLists() }
      }
    }
  if (deletePhotoConfirm)
    ConfirmDialog(
      title = "حذف عکس گفتگو؟",
      text = "عکس این گروه یا کانال حذف می‌شود.",
      confirmLabel = "حذف عکس",
      onDismiss = { deletePhotoConfirm = false },
    ) {
      vm.launch {
        vm.selected = vm.api.json("PATCH", "/conversations/$cid", obj("avatar_id" to 0))
      }
    }
}

@Composable
fun InfoRow(label: String, value: String, onClick: (() -> Unit)? = null) {
  Row(
    Modifier.fillMaxWidth()
      .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
      .padding(vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      label,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(110.dp),
    )
    Text(
      value,
      style =
        if (value.startsWith("@"))
          MaterialTheme.typography.bodyMedium.copy(
            textDirection = androidx.compose.ui.text.style.TextDirection.Ltr,
            textAlign = androidx.compose.ui.text.style.TextAlign.Left,
          )
        else MaterialTheme.typography.bodyMedium,
      textAlign =
        if (value.startsWith("@")) androidx.compose.ui.text.style.TextAlign.Left else null,
      modifier = Modifier.weight(1f),
    )
    if (onClick != null)
      Icon(
        painterResource(R.drawable.ic_copy),
        contentDescription = "کپی",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(18.dp),
      )
  }
}

@Composable
fun MemberDialog(
  vm: MessengerViewModel,
  c: JSONObject,
  entry: JSONObject,
  onDismiss: () -> Unit,
  onChanged: () -> Unit,
) {
  val member = entry.optJSONObject("member") ?: JSONObject()
  val user = entry.optJSONObject("user") ?: JSONObject()
  val rights = remember {
    runCatching { JSONObject(member.text("permissions")) }.getOrDefault(JSONObject())
  }
  var state by remember {
    mutableStateOf(rights.keys().asSequence().filter { rights.optBoolean(it) }.toSet())
  }
  var confirm by remember { mutableStateOf<String?>(null) }
  val isOwner = vm.userId > 0 && c.optLong("owner_id") == vm.userId
  val myPerms =
    remember(c.optLong("id")) {
      runCatching { JSONObject(c.text("my_permissions").ifBlank { "{}" }) }
        .getOrDefault(JSONObject())
    }
  fun allowed(perm: String) = isOwner || myPerms.optBoolean(perm)
  val names =
    listOf(
      "post" to "ارسال در کانال",
      "edit_info" to "ویرایش اطلاعات و عکس",
      "invite" to "دعوت کاربران",
      "manage_admins" to "مدیریت مدیران",
      "delete_messages" to "حذف پیام دیگران",
      "pin" to "سنجاق پیام",
      "poll" to "نظرسنجی",
      "remove_members" to "حذف اعضا",
    )
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(user.text("name")) },
    text = {
      Column {
        if (allowed("manage_admins"))
        names.forEach { (key, label) ->
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(state.contains(key), { v -> state = if (v) state + key else state - key }, colors = signalCheckboxColors())
            Text(label)
          }
        }
        if (allowed("remove_members"))
          TextButton(onClick = { confirm = "remove" }) { Text("حذف از گفتگو") }
        TextButton(onClick = { confirm = "block" }) { Text("مسدود کردن کاربر برای من") }
        if (c.optLong("owner_id") == vm.userId)
          TextButton(onClick = { confirm = "transfer" }) {
            Text("انتقال مالکیت به این کاربر")
          }
      }
    },
    confirmButton = {
      if (allowed("manage_admins"))
        TextButton(onClick = { confirm = "permissions" }) { Text("ذخیره دسترسی‌ها") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
  )
  when (confirm) {
    "remove" ->
      ConfirmDialog(
        title = "حذف و مسدود کردن عضو؟",
        text =
          "«${user.text("name")}» از این گفتگو حذف و مسدود می‌شود و تا وقتی رفع مسدودی نشود، " +
            "نمی‌تواند دوباره عضو شود یا پیام بفرستد. رفع مسدودی از فهرست «اعضای حذف‌شده و مسدود» ممکن است.",
        confirmLabel = "حذف و مسدود کردن",
        onDismiss = { confirm = null },
      ) {
        vm.launch {
          vm.api.call(
            "DELETE",
            "/conversations/${c.optLong("id")}/members/${user.optLong("id")}",
          )
          vm.error = "عضو حذف و مسدود شد ✓"
          onChanged()
        }
      }
    "block" ->
      ConfirmDialog(
        title = "مسدود کردن کاربر؟",
        text = "«${user.text("name")}» برای تو مسدود می‌شود و دیگر نمی‌تواند به تو پیام بدهد.",
        confirmLabel = "مسدود کردن",
        onDismiss = { confirm = null },
      ) {
        vm.launch {
          vm.api.call("PUT", "/blocks/${user.optLong("id")}")
          vm.error = "کاربر مسدود شد ✓"
          onChanged()
        }
      }
    "transfer" ->
      ConfirmDialog(
        title = "انتقال مالکیت؟",
        text =
          "مالکیت این گفتگو به «${user.text("name")}» منتقل می‌شود و تو دیگر مالک نخواهی بود. این کار به‌سادگی قابل بازگشت نیست.",
        confirmLabel = "انتقال مالکیت",
        onDismiss = { confirm = null },
      ) {
        vm.launch {
          vm.api.call(
            "POST",
            "/conversations/${c.optLong("id")}/transfer",
            obj("user_id" to user.optLong("id")),
          )
          vm.selected =
            vm.api
              .json("GET", "/conversations/${c.optLong("id")}")
              .optJSONObject("conversation") ?: JSONObject()
          onChanged()
        }
      }
    "permissions" ->
      ConfirmDialog(
        title = "ذخیره دسترسی‌ها؟",
        text = "دسترسی‌های «${user.text("name")}» در این گفتگو تغییر می‌کند.",
        confirmLabel = "ذخیره دسترسی‌ها",
        danger = false,
        onDismiss = { confirm = null },
      ) {
        vm.launch {
          val p = JSONObject()
          state.forEach { p.put(it, true) }
          vm.api.call(
            "PATCH",
            "/conversations/${c.optLong("id")}/members/${user.optLong("id")}",
            obj("permissions" to p),
          )
          onChanged()
        }
      }
  }
}

/**
 * Group/channel members on their own page (opened from a button in the
 * info page, so the info actions stay reachable): cursor pagination
 * (GET /conversations/{id}/members?limit=30&after={lastUserId}) with
 * infinite scroll, owner/admin labels and the manage dialog.
 */
@Composable
fun ConversationMembersScreen(
  vm: MessengerViewModel,
  c: JSONObject,
  canManage: Boolean,
  onBack: () -> Unit,
) {
  val cid = c.optLong("id")
  val pageSize = 30
  var members by remember(cid) { mutableStateOf<List<JSONObject>>(emptyList()) }
  var loading by remember(cid) { mutableStateOf(false) }
  var loaded by remember(cid) { mutableStateOf(false) }
  var end by remember(cid) { mutableStateOf(false) }
  var loadError by remember(cid) { mutableStateOf("") }
  var selectedMember by remember(cid) { mutableStateOf<JSONObject?>(null) }

  fun loadMore() {
    if (loading || end) return
    loading = true
    loadError = ""
    vm.launch {
      try {
        val cursor = members.lastOrNull()?.optJSONObject("user")?.optLong("id") ?: 0
        val path =
          "/conversations/$cid/members?limit=$pageSize" +
            if (cursor > 0) "&after=$cursor" else ""
        val next = vm.api.list(path)
        members =
          (members + next).distinctBy { it.optJSONObject("user")?.optLong("id") ?: 0 }
        if (next.size < pageSize) end = true
        loaded = true
      } catch (e: Throwable) {
        loadError = e.message ?: "بارگذاری فهرست اعضا انجام نشد"
      } finally {
        loading = false
      }
    }
  }

  LaunchedEffect(cid) { loadMore() }
  val listState = rememberLazyListState()
  InfiniteScrollEffect(listState, members.size + 2) { loadMore() }

  Column(Modifier.fillMaxSize()) {
    Header("اعضا و مدیران", onBack, subtitle = c.text("title"))
    LazyColumn(
      state = listState,
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      if (loadError.isNotBlank()) {
        item {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(loadError, color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = { loadMore() }) { Text("تلاش دوباره") }
          }
        }
      }
      if (loaded && members.isEmpty() && loadError.isBlank()) {
        item { Text("عضوی پیدا نشد.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
      items(members, key = { it.optJSONObject("user")?.optLong("id") ?: 0 }) { entry ->
        val user = entry.optJSONObject("user") ?: JSONObject()
        val memberPerms =
          runCatching { JSONObject(entry.optJSONObject("member")?.text("permissions") ?: "{}") }
            .getOrDefault(JSONObject())
        val isMemberOwner = user.optLong("id") == c.optLong("owner_id")
        val isAdminMember =
          isMemberOwner || memberPerms.keys().asSequence().any { memberPerms.optBoolean(it) }
        ListItem(
          headlineContent = {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(user.text("name"))
              Badge(user.text("badge"))
            }
          },
          supportingContent = {
            Column {
              UsernameText(user.text("username"), color = MaterialTheme.colorScheme.onSurfaceVariant)
              if (isMemberOwner || isAdminMember)
                Text(if (isMemberOwner) "مالک" else "مدیر", style = MaterialTheme.typography.bodySmall)
            }
          },
          leadingContent = { Avatar(vm, user.text("name"), user.optLong("avatar_id")) },
          trailingContent = {
            if (canManage && user.optLong("id") != vm.userId && !isMemberOwner)
              TextButton(onClick = { selectedMember = entry }) { Text("مدیریت") }
          },
        )
      }
      if (loading) {
        item {
          Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(28.dp))
          }
        }
      }
    }
  }
  selectedMember?.let { entry ->
    MemberDialog(
      vm,
      c,
      entry,
      onDismiss = { selectedMember = null },
      onChanged = {
        members = emptyList()
        end = false
        loaded = false
        selectedMember = null
        loadMore()
      },
    )
  }
}

/**
 * Removed-member (ban) list for a group/channel.
 *
 * Server contract used by this screen:
 *   GET    /conversations/{id}/bans?limit=30[&before={lastBanId}]
 *          -> [{"ban": {...}, "user": {...}}, ...], newest first.
 *             Flat rows ({"id"/"user_id": ..., "user": {...}}) are also
 *             accepted so a shape tweak on the server cannot blank the page.
 *   DELETE /conversations/{id}/bans/{userId}  -> unban.
 * Removing a member (DELETE .../members/{userId}) is what creates a ban;
 * a banned user cannot re-join or post until unbanned here.
 */
private fun banEntryUser(entry: JSONObject): JSONObject =
  entry.optJSONObject("user") ?: entry.optJSONObject("banned_user") ?: entry

private fun banEntryUserId(entry: JSONObject): Long {
  val user = banEntryUser(entry)
  return listOf(
    user.optLong("id"),
    entry.optLong("user_id"),
    entry.optLong("banned_user_id"),
    entry.optJSONObject("ban")?.optLong("user_id") ?: 0,
  ).firstOrNull { it > 0 } ?: 0
}

private fun banEntryCursor(entry: JSONObject): Long {
  val ban = entry.optJSONObject("ban")
  return listOf(
    ban?.optLong("id") ?: 0,
    // A flat row's own id is the ban id only when it also carries user_id;
    // otherwise the row itself is the user and its id is the user id.
    if (entry.has("user_id") || entry.has("banned_user_id")) entry.optLong("id") else 0,
    banEntryUserId(entry),
  ).firstOrNull { it > 0 } ?: 0
}

@Composable
fun ConversationBanListScreen(vm: MessengerViewModel, c: JSONObject, onBack: () -> Unit) {
  val cid = c.optLong("id")
  val kindLabel = if (c.text("kind") == "channel") "کانال" else "گروه"
  val pageSize = 30
  var bans by remember(cid) { mutableStateOf<List<JSONObject>>(emptyList()) }
  var loading by remember(cid) { mutableStateOf(false) }
  var loaded by remember(cid) { mutableStateOf(false) }
  var end by remember(cid) { mutableStateOf(false) }
  var loadError by remember(cid) { mutableStateOf("") }
  var unbanTarget by remember(cid) { mutableStateOf<JSONObject?>(null) }
  var unbanningId by remember(cid) { mutableStateOf(0L) }

  fun loadMore() {
    if (loading || end) return
    loading = true
    loadError = ""
    vm.launch {
      try {
        val cursor = bans.lastOrNull()?.let { banEntryCursor(it) } ?: 0
        val path =
          "/conversations/$cid/bans?limit=$pageSize" +
            if (cursor > 0) "&before=$cursor" else ""
        val next = vm.api.list(path)
        bans =
          (bans + next).distinctBy { entry ->
            banEntryUserId(entry).takeIf { it > 0 } ?: entry.hashCode().toLong()
          }
        if (next.size < pageSize) end = true
        loaded = true
      } catch (e: Throwable) {
        loadError = e.message ?: "بارگذاری فهرست اعضای حذف‌شده انجام نشد"
      } finally {
        loading = false
      }
    }
  }

  LaunchedEffect(cid) { loadMore() }
  val listState = rememberLazyListState()
  InfiniteScrollEffect(listState, bans.size + 2) { loadMore() }

  Column(Modifier.fillMaxSize()) {
    Header("اعضای حذف‌شده و مسدود", onBack, subtitle = c.text("title"))
    LazyColumn(
      state = listState,
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      item {
        Text(
          "این کاربران از این $kindLabel حذف و مسدود شده‌اند و تا وقتی رفع مسدودی نشوند، " +
            "نمی‌توانند دوباره عضو شوند یا پیام بفرستند.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (loaded && bans.isEmpty() && loadError.isBlank()) {
        item {
          Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              "هیچ کاربر حذف‌شده یا مسدودی در این $kindLabel نیست.",
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
            )
          }
        }
      }
      items(
        bans,
        key = { entry -> banEntryUserId(entry).takeIf { it > 0 } ?: entry.hashCode().toLong() },
      ) { entry ->
        val user = banEntryUser(entry)
        val userId = banEntryUserId(entry)
        val name = user.text("name").ifBlank { "کاربر حذف‌شده" }
        val bannedAt =
          entry.optJSONObject("ban")?.text("created_at").orEmpty()
            .ifBlank { entry.text("banned_at") }
            .ifBlank { entry.text("created_at") }
        val reason =
          entry.optJSONObject("ban")?.text("reason").orEmpty().ifBlank { entry.text("reason") }
        ListItem(
          headlineContent = {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Text(name)
              Badge(user.text("badge"))
            }
          },
          supportingContent = {
            Column {
              UsernameText(
                user.text("username"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              if (bannedAt.isNotBlank())
                Text(
                  "حذف‌شده در ${bannedAt.take(10)}",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              if (reason.isNotBlank())
                Text(
                  reason,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
          },
          leadingContent = { Avatar(vm, name, user.optLong("avatar_id")) },
          trailingContent = {
            TextButton(
              onClick = { unbanTarget = entry },
              enabled = userId > 0 && unbanningId == 0L,
            ) {
              Text(if (unbanningId == userId) "در حال رفع مسدودی…" else "رفع مسدودی")
            }
          },
        )
      }
      if (loading) {
        item {
          Row(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
          ) {
            CircularProgressIndicator(Modifier.size(28.dp))
          }
        }
      }
      if (loadError.isNotBlank()) {
        item {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(loadError, color = MaterialTheme.colorScheme.error)
            OutlinedButton(
              onClick = { loadMore() },
              modifier = Modifier.fillMaxWidth().height(48.dp),
              shape = RoundedCornerShape(24.dp),
            ) {
              Text("تلاش دوباره")
            }
          }
        }
      }
    }
  }

  unbanTarget?.let { entry ->
    val user = banEntryUser(entry)
    val userId = banEntryUserId(entry)
    val name = user.text("name").ifBlank { "این کاربر" }
    ConfirmDialog(
      title = "رفع مسدودی؟",
      text =
        "مسدودی «$name» در این $kindLabel برداشته می‌شود و دوباره می‌تواند عضو شود و پیام بفرستد. " +
          "با رفع مسدودی، خودکار به $kindLabel برنمی‌گردد.",
      confirmLabel = "رفع مسدودی",
      danger = false,
      onDismiss = { unbanTarget = null },
    ) {
      unbanTarget = null
      unbanningId = userId
      vm.launch {
        try {
          vm.api.call("DELETE", "/conversations/$cid/bans/$userId")
          bans = bans.filter { banEntryUserId(it) != userId }
          vm.error = "مسدودی «$name» برداشته شد ✓"
        } catch (e: Throwable) {
          vm.error = e.message ?: "رفع مسدودی انجام نشد"
        } finally {
          unbanningId = 0
        }
      }
    }
  }
}
