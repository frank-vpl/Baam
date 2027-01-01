package org.baam.messenger

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject

class MessengerViewModel(app: Application) : AndroidViewModel(app) {
  val api = Api(app)
  var me by mutableStateOf<JSONObject?>(null)
  // True only while a saved session is being restored at startup, so the
  // login screen never flashes before we know whether the user is signed in.
  var booting by mutableStateOf(api.store.token.isNotEmpty())
  var chats by mutableStateOf<List<JSONObject>>(emptyList())
  private var selectedValue by mutableStateOf<JSONObject?>(null)
  var selected: JSONObject?
    get() = selectedValue
    set(value) {
      if (value?.optLong("id") != selectedValue?.optLong("id")) {
        messages = emptyList()
        pendingFiles = emptyList()
        pins = emptyList()
        reply = null
        editing = null
        typing = ""
        hasOlder = true
        highlightId = 0L
        jumpTarget = 0L
      }
      selectedValue = value
    }

  var messages by mutableStateOf<List<JSONObject>>(emptyList())
  data class PendingFile(val uri: Uri, val name: String, val kind: String)
  // Selected files stay local only; nothing is uploaded (or saved on the
  // server) until the user actually presses send.
  var pendingFiles by mutableStateOf<List<PendingFile>>(emptyList())
  var invitations by mutableStateOf<List<JSONObject>>(emptyList())
  var storyList by mutableStateOf<List<JSONObject>>(emptyList())
  var explore by mutableStateOf<List<JSONObject>>(emptyList())
  var contacts by mutableStateOf<List<JSONObject>>(emptyList())
  var searchResults by mutableStateOf<List<JSONObject>>(emptyList())
  var pins by mutableStateOf<List<JSONObject>>(emptyList())
  var error by mutableStateOf("")
  var busy by mutableStateOf(false)
  var connected by mutableStateOf(false)
  var hasOlder by mutableStateOf(true)
  var loadingOlder by mutableStateOf(false)
  var reply by mutableStateOf<JSONObject?>(null)
  var editing by mutableStateOf<JSONObject?>(null)
  var typing by mutableStateOf("")
  var liked by mutableStateOf(api.store.liked)
  var highlightId by mutableLongStateOf(0L)
  var jumpTarget by mutableLongStateOf(0L)
  var downloads by mutableStateOf<Map<Long, Float>>(emptyMap())
  data class UploadItem(val id: String, val name: String, val kind: String, val progress: Float)
  var uploads by mutableStateOf<List<UploadItem>>(emptyList())
  private val uploadJobs = mutableMapOf<String, Job>()
  private val downloadJobs = mutableMapOf<Long, Job>()
  private var socket: WebSocket? = null
  private var retry: Job? = null
  private var reconnectDelay = 1000L
  // Generation guard: callbacks from a cancelled/old socket must never
  // touch the state of the current one (that caused a reconnect loop where
  // every operation flipped the header to "در حال اتصال…").
  private var socketGeneration = 0
  private var disconnectGrace: Job? = null
  private val pendingSends = mutableMapOf<Long, Pair<String, String>>()
  val userId: Long
    get() = me?.optJSONObject("user")?.optLong("id") ?: 0

  val isAdmin: Boolean
    get() {
      val p =
        runCatching { JSONObject(me?.optJSONObject("role")?.text("permissions") ?: "{}") }
          .getOrDefault(JSONObject())
      return p.optBoolean("*") ||
        p.keys().asSequence().any { it.startsWith("admin.") && p.optBoolean(it) }
    }

  private var busyCount = 0
  // Infinite-scroll end/loading guards (server page size is 30).
  private val pageLoading = mutableSetOf<String>()
  private val pageEnded = mutableSetOf<String>()
  private fun pageGate(key: String, more: Boolean): Boolean {
    if (!more) {
      pageEnded.remove(key)
      return true
    }
    if (key in pageEnded || key in pageLoading) return false
    pageLoading.add(key)
    return true
  }
  private fun pageDone(key: String, received: Int) {
    pageLoading.remove(key)
    if (received < 30) pageEnded.add(key)
  }

  // Every user action runs through here: nothing an action does (missing JSON
  // fields, a conversation switched mid-flight, a websocket refresh racing
  // the action) may crash the app. Failures surface as a snackbar instead.
  fun launch(block: suspend () -> Unit) {
    viewModelScope.launch {
      busyCount++
      busy = true
      try {
        block()
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Throwable) {
        error = e.message ?: "خطا"
      } finally {
        busyCount = (busyCount - 1).coerceAtLeast(0)
        busy = busyCount > 0
        if (api.store.token.isEmpty()) me = null
      }
    }
  }

  init {
    if (api.store.token.isNotEmpty())
      launch {
        try {
          signedIn()
        } finally {
          booting = false
        }
      }
  }

  fun login(email: String, password: String, name: String, username: String, register: Boolean) =
    launch {
      val body = obj("email" to email, "password" to password)
      if (register) {
        body.put("name", name)
        body.put("username", username)
      }
      val result = api.json("POST", if (register) "/auth/register" else "/auth/login", body)
      api.store.token = result.text("token").ifBlank { error("پاسخ ورود نامعتبر است") }
      signedIn()
    }

  private suspend fun signedIn() {
    me = api.json("GET", "/me").also { api.store.userId = it.optLong("id") }
    refreshLists()
    connect()
    scheduleInbox(api.context)
    registerPush(api)
  }

  /** Zero a chat's unread badge locally, immediately (realtime read state). */
  fun clearUnread(cid: Long) {
    if (cid <= 0) return
    chats =
      chats.map { c ->
        if (c.optLong("id") != cid || c.optInt("unread_count") == 0) c
        else JSONObject(c.toString()).put("unread_count", 0)
      }
  }

  suspend fun refreshLists() {
    chats = api.list("/conversations")
    invitations = api.list("/invitations")
  }

  fun reload() = launch {
    refreshLists()
    if (selected != null) refreshMessages()
  }

  fun togglePinChat(chat: JSONObject) = launch {
    val cid = chat.optLong("id").takeIf { it > 0 } ?: return@launch
    val pinned = !chat.optBoolean("pinned")
    api.call("PUT", "/conversations/$cid/pin", obj("pinned" to pinned))
    refreshLists()
    error = if (pinned) "گفتگو سنجاق شد ✓" else "سنجاق گفتگو برداشته شد ✓"
  }

  /** One-sided clear: history disappears only for me. */
  fun clearHistory(chat: JSONObject) = launch {
    val cid = chat.optLong("id").takeIf { it > 0 } ?: return@launch
    api.call("POST", "/conversations/$cid/clear")
    if (selected?.optLong("id") == cid) {
      messages = emptyList()
      pins = emptyList()
    }
    refreshLists()
    error = "تاریخچه برای تو پاک شد ✓"
  }

  /** One-sided private-chat delete: peer keeps the chat and history. */
  fun deleteChatSelf(chat: JSONObject) = launch {
    val cid = chat.optLong("id").takeIf { it > 0 } ?: return@launch
    api.call("DELETE", "/conversations/$cid?scope=self")
    if (selected?.optLong("id") == cid) {
      selected = null
      messages = emptyList()
    }
    refreshLists()
    error = "گفتگو برای تو حذف شد ✓"
  }

  fun loadMoreChats() {
    if (!pageGate("chats", true)) return
    launch {
      try {
        val before = chats.lastOrNull()?.optLong("id")?.takeIf { it > 0 } ?: return@launch
        val next = api.list("/conversations?before=$before")
        chats = (chats + next).filter { it.optLong("id") > 0 }.distinctBy { it.optLong("id") }
        pageDone("chats", next.size)
      } finally {
        pageLoading.remove("chats")
      }
    }
  }

  fun logout() = launch {
    runCatching { api.call("DELETE", "/devices/${api.store.device}") }
    runCatching { api.call("POST", "/auth/logout") }
    socketGeneration++
    socket?.close(1000, "logout")
    retry?.cancel()
    disconnectGrace?.cancel()
    api.store.token = ""
    me = null
    selected = null
    messages = emptyList()
    chats = emptyList()
    pendingFiles = emptyList()
    connected = false
  }

  fun openChat(chat: JSONObject) = launch {
    clearUnread(chat.optLong("id"))
    selected = chat
    reply = null
    editing = null
    pendingFiles = emptyList()
    refreshMessages()
    val cid = chat.optLong("id")
    if (cid > 0)
      pins = runCatching { api.list("/conversations/$cid/pins") }.getOrDefault(emptyList())
  }

  suspend fun refreshMessages() {
    val cid = selected?.optLong("id")?.takeIf { it > 0 } ?: return
    val loaded =
      api.list("/conversations/$cid/messages").filter { it.optLong("id") > 0 }
        .filter { it.optLong("id") > 0 }.distinctBy { it.optLong("id") }
    if (selected?.optLong("id") != cid) return
    messages = loaded
    hasOlder = loaded.size == 30
    val newest = loaded.firstOrNull()?.optLong("id") ?: 0
    if (newest > 0) {
      clearUnread(cid)
      runCatching { api.call("POST", "/conversations/$cid/read", obj("message_id" to newest)) }
      // Re-sync the list so the badge cannot resurrect from a stale fetch.
      runCatching { refreshLists() }
      clearUnread(cid)
    }
  }

  fun older() {
    if (loadingOlder || !hasOlder || messages.isEmpty()) return
    loadingOlder = true
    viewModelScope.launch {
      try {
        val cid = selected?.optLong("id")?.takeIf { it > 0 } ?: return@launch
        val before = messages.lastOrNull()?.optLong("id")?.takeIf { it > 0 } ?: return@launch
        val more = api.list("/conversations/$cid/messages?before=$before")
        if (selected?.optLong("id") == cid) {
          messages =
            (messages + more).filter { it.optLong("id") > 0 }.filter { it.optLong("id") > 0 }.distinctBy { it.optLong("id") }
          hasOlder = more.size == 30
        }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Throwable) {
        error = e.message ?: "خطا"
      } finally {
        loadingOlder = false
      }
    }
  }

  /** Jump to a quoted/pinned message, loading the pages around it if needed. */
  fun jumpTo(messageId: Long) {
    if (messageId <= 0) return
    if (messages.any { it.optLong("id") == messageId }) {
      jumpTarget = messageId
      return
    }
    launch {
      val cid = selected?.optLong("id")?.takeIf { it > 0 } ?: return@launch
      val olderPage =
        api.list("/conversations/$cid/messages?before=${messageId + 1}&limit=100")
      if (olderPage.none { it.optLong("id") == messageId }) {
        error = "پیام اصلی پیدا نشد"
        return@launch
      }
      val newerPage = api.list("/conversations/$cid/messages?after=$messageId&limit=100")
      if (selected?.optLong("id") != cid) return@launch
      messages =
        (messages + olderPage + newerPage)
          .filter { it.optLong("id") > 0 }
          .distinctBy { it.optLong("id") }
          .sortedByDescending { it.optLong("id") }
      hasOlder = olderPage.size >= 100
      jumpTarget = messageId
    }
  }

  /** Telegram-style download: live progress, cancellable, partial file removed. */
  fun startDownload(media: JSONObject, destination: Uri) {
    val id = media.optLong("id")
    if (id <= 0 || downloadJobs.containsKey(id)) return
    downloads = downloads + (id to 0f)
    val job =
      viewModelScope.launch {
        try {
          api.download(media, destination) { p -> downloads = downloads + (id to p) }
          error = "دانلود کامل شد ✓"
        } catch (e: kotlinx.coroutines.CancellationException) {
          runCatching {
            android.provider.DocumentsContract.deleteDocument(
              api.context.contentResolver,
              destination,
            )
          }
          error = "دانلود لغو شد"
          throw e
        } catch (e: Throwable) {
          error = e.message ?: "دانلود ناموفق بود"
        } finally {
          downloads = downloads - id
          downloadJobs.remove(id)
        }
      }
    downloadJobs[id] = job
  }

  fun cancelDownload(mediaId: Long) {
    downloadJobs[mediaId]?.cancel()
  }

  fun addAttachments(uris: List<Uri>, forcedKind: String? = null) {
    for (uri in uris) {
      val mime = api.context.contentResolver.getType(uri).orEmpty()
      val kind =
        forcedKind
          ?: when {
            mime.startsWith("image/") -> "image"
            mime.startsWith("video/") -> "video"
            mime.startsWith("audio/") -> "music"
            else -> "document"
          }
      if (pendingFiles.isNotEmpty() &&
          (kind != "image" || pendingFiles.first().kind != "image")) {
        error = "هر پیام یک فایل یا حداکثر چهار تصویر دارد"
        return
      }
      if (kind == "image" && pendingFiles.size >= 4) {
        error = "حداکثر چهار تصویر"
        return
      }
      pendingFiles = pendingFiles + PendingFile(uri, displayName(uri), kind)
    }
  }

  fun removePending(file: PendingFile) {
    pendingFiles = pendingFiles.filterNot { it == file }
  }

  fun cancelUpload(uploadId: String) {
    uploadJobs[uploadId]?.cancel()
  }

  fun displayName(uri: Uri): String {
    if (uri.scheme == "file") return java.io.File(uri.path ?: "").name.ifBlank { "فایل" }
    return runCatching {
        api.context.contentResolver
          .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
          ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
      }
      .getOrNull()
      ?.ifBlank { null } ?: "فایل"
  }

  /**
   * Uploads selected files only now, at send time, with progress rows.
   * Cancelling an upload aborts the send and deletes anything already
   * uploaded for this message, so nothing is saved on the server.
   */
  private suspend fun uploadPending(cid: Long): List<JSONObject> {
    val files = pendingFiles.toList()
    if (files.isEmpty()) return emptyList()
    val uploaded = mutableListOf<JSONObject>()
    try {
      for (file in files) {
        val uploadId = UUID.randomUUID().toString()
        uploads = uploads + UploadItem(uploadId, file.name, file.kind, 0f)
        val job = kotlinx.coroutines.currentCoroutineContext()[Job]
        if (job != null) uploadJobs[uploadId] = job
        try {
          uploaded +=
            api.upload(file.uri, file.kind, uploadId = uploadId) { progress ->
              uploads =
                uploads.map { if (it.id == uploadId) it.copy(progress = progress) else it }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
          kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            runCatching { api.call("DELETE", "/media/by-upload/$uploadId") }
            uploaded.forEach {
              runCatching { api.call("DELETE", "/media/${it.optLong("id")}") }
            }
          }
          pendingFiles = pendingFiles.filterNot { it == file }
          error = "آپلود لغو شد؛ چیزی روی سرور ذخیره نشد"
          throw e
        } finally {
          uploads = uploads.filterNot { it.id == uploadId }
          uploadJobs.remove(uploadId)
        }
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Throwable) {
      uploaded.forEach { runCatching { api.call("DELETE", "/media/${it.optLong("id")}") } }
      throw e
    }
    return uploaded
  }

  fun send(text: String, onDone: () -> Unit) = launch {
    val cid = selected?.optLong("id") ?: return@launch
    val edit = editing
    if (edit != null) {
      api.call(
        "PATCH",
        "/messages/${edit.optLong("id")}",
        obj(
          "body" to if (edit.text("kind") == "text") text else edit.text("body"),
          "caption" to if (edit.text("kind") == "text") "" else text,
        ),
      )
      if (selected?.optLong("id") == cid) editing = null
    } else {
      val media = uploadPending(cid)
      val payload =
        obj(
          "kind" to if (media.isEmpty()) "text" else media.first().text("kind"),
          "body" to if (media.isEmpty()) text else "",
          "caption" to if (media.isEmpty()) "" else text,
          "media_ids" to JSONArray(media.map { it.optLong("id") }.filter { it > 0 }),
        )
      reply?.let { payload.put("reply_id", it.optLong("id")) }
      val signature = payload.toString()
      val previous = pendingSends[cid]
      val requestID =
        if (previous?.first == signature) previous.second else UUID.randomUUID().toString()
      pendingSends[cid] = signature to requestID
      payload.put("client_id", requestID)
      api.call("POST", "/conversations/$cid/messages", payload)
      if (pendingSends[cid]?.second == requestID) pendingSends.remove(cid)
      if (selected?.optLong("id") == cid) {
        reply = null
        pendingFiles = emptyList()
      }
    }
    onDone()
    if (selected?.optLong("id") == cid) refreshMessages()
    refreshLists()
  }

  fun sendLocation(lat: Double, lon: Double) = launch {
    val cid = selected?.optLong("id")?.takeIf { it > 0 } ?: return@launch
    api.call(
      "POST",
      "/conversations/$cid/messages",
      obj(
        "client_id" to UUID.randomUUID().toString(),
        "kind" to "location",
        "body" to obj("latitude" to lat, "longitude" to lon).toString(),
      ),
    )
    if (selected?.optLong("id") == cid) refreshMessages()
    refreshLists()
  }

  fun messageAction(m: JSONObject, action: String, category: String = "other", reason: String = "") = launch {
    val mid = m.optLong("id")
    if (mid <= 0) return@launch
    val cid = selected?.optLong("id") ?: 0
    when (action) {
      "self",
      "all" -> {
        api.call("DELETE", "/messages/$mid?scope=$action")
        // Update locally: a full refresh racing the websocket (or a
        // conversation switch) is what used to take the app down here.
        messages = messages.filterNot { it.optLong("id") == mid }
        pins = pins.filterNot { it.optLong("id") == mid }
        if (reply?.optLong("id") == mid) reply = null
        if (editing?.optLong("id") == mid) editing = null
      }
      "pin" -> {
        api.call("PUT", "/messages/$mid/pin", obj("pinned" to true))
        if (pins.none { it.optLong("id") == mid }) pins = pins + m
      }
      "unpin" -> {
        api.call("PUT", "/messages/$mid/pin", obj("pinned" to false))
        pins = pins.filterNot { it.optLong("id") == mid }
      }
      "react" -> toggleHeart(m)
      "report" -> {
        api.call(
          "POST",
          "/reports",
          obj("target_type" to "message", "target_id" to mid, "category" to category, "reason" to reason),
        )
        error = "گزارش با موفقیت ارسال شد ✓"
      }
    }
    // Best-effort pin sync only; never let it fail the action itself.
    if (cid > 0 && (action == "pin" || action == "unpin") && selected?.optLong("id") == cid)
      runCatching { pins = api.list("/conversations/$cid/pins") }
  }

  private fun adjustReaction(mid: Long, emoji: String, delta: Int) {
    messages =
      messages.map { msg ->
        if (msg.optLong("id") != mid) msg
        else
          runCatching {
              val copy = JSONObject(msg.toString())
              val reactions =
                copy.optJSONArray("reactions")?.objects()?.toMutableList() ?: mutableListOf()
              val entry = reactions.firstOrNull { it.text("emoji") == emoji }
              if (entry == null) {
                if (delta > 0) reactions.add(obj("emoji" to emoji, "count" to delta))
              } else {
                val next = entry.optInt("count") + delta
                if (next <= 0) reactions.remove(entry) else entry.put("count", next)
              }
              copy.put("reactions", JSONArray(reactions))
              copy
            }
            .getOrDefault(msg)
      }
  }

  /** Telegram-style heart toggle: like, tap again to unlike. */
  fun toggleHeart(m: JSONObject) = launch {
    val mid = m.optLong("id")
    if (mid <= 0) return@launch
    if (mid in liked) {
      // Empty emoji clears my reaction on the server.
      api.call("PUT", "/messages/$mid/reaction", obj("emoji" to ""))
      liked = liked - mid
      api.store.liked = liked
      adjustReaction(mid, "❤", -1)
    } else {
      api.call("PUT", "/messages/$mid/reaction", obj("emoji" to "❤"))
      liked = liked + mid
      api.store.liked = liked
      adjustReaction(mid, "❤", +1)
    }
  }

  /** Tap on a reaction chip: mine toggles off, others' adds my reaction. */
  fun reactEmoji(m: JSONObject, emoji: String) {
    if (emoji == "❤" || emoji == "❤️") toggleHeart(m)
    else
      launch {
        val mid = m.optLong("id")
        if (mid <= 0) return@launch
        val wasLiked = mid in liked
        api.call("PUT", "/messages/$mid/reaction", obj("emoji" to emoji))
        if (wasLiked) {
          liked = liked - mid
          api.store.liked = liked
          adjustReaction(mid, "❤", -1)
        }
        adjustReaction(mid, emoji, +1)
      }
  }

  fun forward(m: JSONObject, target: JSONObject) = launch {
    val targetId = target.optLong("id")
    if (targetId <= 0 || m.optLong("id") <= 0) return@launch
    api.call(
      "POST",
      "/conversations/$targetId/messages",
      obj("client_id" to UUID.randomUUID().toString(), "forward_id" to m.optLong("id")),
    )
    if (selected?.optLong("id") == targetId) refreshMessages()
  }

  fun create(kind: String, title: String, slug: String, visibility: String, identity: String) =
    launch {
      val chat =
        api.json(
          "POST",
          "/conversations",
          obj(
            "kind" to kind,
            "title" to title,
            "slug" to slug,
            "visibility" to visibility,
            "identity" to identity,
          ),
        )
      refreshLists()
      selected = chat
      refreshMessages()
    }

  fun join(slug: String) = launch {
    val chat = api.json("POST", "/conversations/join", obj("slug" to slug))
    refreshLists()
    selected = chat
    refreshMessages()
  }

  fun search(q: String) = launch { searchResults = api.list("/search?q=" + Uri.encode(q)) }

  fun loadExplore(more: Boolean = false) {
    if (!pageGate("explore", more)) return
    launch {
      try {
        val path =
          "/explore" +
            (if (more && explore.isNotEmpty()) "?before=${explore.lastOrNull()?.optLong("id") ?: 0}" else "")
        val next = api.list(path)
        explore = if (more) (explore + next).filter { it.optLong("id") > 0 }.distinctBy { it.optLong("id") } else next
        pageDone("explore", next.size)
      } finally {
        pageLoading.remove("explore")
      }
    }
  }

  fun loadStories(more: Boolean = false) {
    if (!pageGate("stories", more)) return
    launch {
      try {
        val path =
          "/stories" +
            (if (more && storyList.isNotEmpty()) "?before=${storyList.lastOrNull()?.optLong("id") ?: 0}" else "")
        val next = api.list(path)
        storyList = if (more) (storyList + next).filter { it.optLong("id") > 0 }.distinctBy { it.optLong("id") } else next
        pageDone("stories", next.size)
      } finally {
        pageLoading.remove("stories")
      }
    }
  }

  /**
   * Story upload with the same progress row + real cancel as chat uploads.
   * Cancelling aborts the transfer and deletes the partial (or finished but
   * unattached) file on the server, so no story and no file are saved.
   */
  fun publishStory(uri: Uri, caption: String, audience: String, onDone: () -> Unit) = launch {
    val type = api.context.contentResolver.getType(uri).orEmpty()
    val kind = if (type.startsWith("video/")) "video" else "image"
    val uploadId = UUID.randomUUID().toString()
    uploads = uploads + UploadItem(uploadId, displayName(uri), kind, 0f)
    val job = kotlinx.coroutines.currentCoroutineContext()[Job]
    if (job != null) uploadJobs[uploadId] = job
    var mediaId = 0L
    try {
      val media =
        api.upload(uri, kind, "story", uploadId = uploadId) { progress ->
          uploads = uploads.map { if (it.id == uploadId) it.copy(progress = progress) else it }
        }
      mediaId = media.optLong("id")
      api.call(
        "POST",
        "/stories",
        obj("media_id" to mediaId, "caption" to caption, "audience" to audience),
      )
      mediaId = 0 // attached to the story now; never delete it
      storyList = api.list("/stories")
      onDone()
      error = "استوری منتشر شد"
    } catch (e: kotlinx.coroutines.CancellationException) {
      kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        runCatching { api.call("DELETE", "/media/by-upload/$uploadId") }
        if (mediaId > 0) runCatching { api.call("DELETE", "/media/$mediaId") }
      }
      error = "آپلود استوری لغو شد؛ چیزی روی سرور ذخیره نشد"
      throw e
    } catch (e: Throwable) {
      if (mediaId > 0) runCatching { api.call("DELETE", "/media/$mediaId") }
      throw e
    } finally {
      uploads = uploads.filterNot { it.id == uploadId }
      uploadJobs.remove(uploadId)
    }
  }

  fun loadContacts(more: Boolean = false) {
    if (!pageGate("contacts", more)) return
    launch {
      try {
        val next =
          api.list(
            "/contacts" +
              (if (more && contacts.isNotEmpty()) "?after=${contacts.lastOrNull()?.optLong("id") ?: 0}" else "")
          )
        contacts = if (more) (contacts + next).filter { it.optLong("id") > 0 }.distinctBy { it.optLong("id") } else next
        pageDone("contacts", next.size)
      } finally {
        pageLoading.remove("contacts")
      }
    }
  }

  fun addContact(identity: String) = launch {
    api.call("POST", "/contacts", obj("identity" to identity))
    contacts = api.list("/contacts")
  }

  fun answer(inv: JSONObject, accept: Boolean) = launch {
    if (inv.optLong("id") <= 0) return@launch
    api.call("POST", "/invitations/${inv.optLong("id")}", obj("accept" to accept))
    refreshLists()
  }

  fun vote(m: JSONObject, choice: Int) = launch {
    if (m.optLong("id") <= 0) return@launch
    val cid = selected?.optLong("id") ?: 0
    api.call("POST", "/messages/${m.optLong("id")}/vote", obj("choice" to choice))
    if (cid > 0 && selected?.optLong("id") == cid) runCatching { refreshMessages() }
  }

  fun poll(question: String, options: List<String>) = launch {
    val cid = selected?.optLong("id")?.takeIf { it > 0 } ?: return@launch
    api.call(
      "POST",
      "/conversations/$cid/messages",
      obj(
        "client_id" to UUID.randomUUID().toString(),
        "kind" to "poll",
        "body" to question,
        "options" to JSONArray(options),
      ),
    )
    if (selected?.optLong("id") == cid) refreshMessages()
  }

  fun setProfileAvatar(uri: Uri) = launch {
    val media = api.upload(uri, "avatar", "avatar")
    api.call("PUT", "/me/avatar", obj("media_id" to media.optLong("id")))
    me = api.json("GET", "/me").also { api.store.userId = it.optLong("id") }
    error = "عکس پروفایل با موفقیت تغییر کرد ✓"
  }

  fun mention(identity: String) = launch {
    val user =
      runCatching { api.json("GET", "/users/lookup?identity=" + Uri.encode(identity)) }.getOrNull()
    if (user != null) {
      val chat = api.json("POST", "/conversations", obj("kind" to "direct", "identity" to identity))
      selected = chat
      refreshLists()
      refreshMessages()
    } else {
      val chat = api.json("POST", "/conversations/join", obj("slug" to identity))
      selected = chat
      refreshLists()
      refreshMessages()
    }
  }

  fun typing() {
    runCatching {
      val cid = selected?.optLong("id") ?: 0
      if (cid > 0)
        socket?.send(obj("type" to "typing", "conversation_id" to cid).toString())
    }
  }

  private suspend fun applyIncoming(event: JSONObject) {
    val cid = event.optLong("conversation_id")
    val messageID = event.optLong("message_id")
    if (selected?.optLong("id") != cid || messageID <= 0) return
    val created = event.text("type") == "message.created"
    if (!created && messages.none { it.optLong("id") == messageID }) return
    val updated =
      api.list("/conversations/$cid/messages?before=${messageID+1}&limit=1").firstOrNull {
        it.optLong("id") == messageID
      }
    if (selected?.optLong("id") != cid) return
    messages =
      (messages.filterNot { it.optLong("id") == messageID } + listOfNotNull(updated))
        .filter { it.optLong("id") > 0 }
        .distinctBy { it.optLong("id") }
        .sortedByDescending { it.optLong("id") }
    if (created && updated != null) {
      clearUnread(cid)
      runCatching { api.call("POST", "/conversations/$cid/read", obj("message_id" to messageID)) }
      clearUnread(cid)
    }
  }

  /** Live seen receipts: mark my messages up to the reader's cursor. */
  private fun applyRead(event: JSONObject) {
    val cid = event.optLong("conversation_id")
    val readerId = event.optLong("user_id")
    val upTo = event.optLong("message_id")
    if (selected?.optLong("id") != cid || readerId <= 0L || readerId == userId || upTo <= 0L)
      return
    val reader = event.optJSONObject("reader")
    messages =
      messages.map { m ->
        if (m.optLong("sender_id") != userId || m.optLong("id") > upTo) m
        else {
          val copy = JSONObject(m.toString())
          val seenBy = copy.optJSONArray("seen_by") ?: org.json.JSONArray()
          val already =
            (0 until seenBy.length()).any { seenBy.optJSONObject(it)?.optLong("id") == readerId }
          if (!already) {
            seenBy.put(reader ?: JSONObject().put("id", readerId))
            copy.put("seen_by", seenBy)
            copy.put("seen_count", seenBy.length())
          }
          copy
        }
      }
  }

  private fun connect() {
    retry?.cancel()
    if (api.store.token.isEmpty()) return
    val generation = ++socketGeneration
    socket?.cancel()
    socket =
      api.socketClient.newWebSocket(
        api.request("/socket").build(),
        object : WebSocketListener() {
          override fun onOpen(webSocket: WebSocket, response: Response) {
            if (generation != socketGeneration) return
            viewModelScope.launch {
              if (generation != socketGeneration) return@launch
              disconnectGrace?.cancel()
              connected = true
              reconnectDelay = 1000
            }
          }

          override fun onMessage(webSocket: WebSocket, text: String) {
            if (generation != socketGeneration) return
            viewModelScope.launch {
              try {
                val e = JSONObject(text)
                when (e.text("type")) {
                  "ready" -> {
                    refreshLists()
                    if (selected != null) refreshMessages()
                  }
                  "message.read" -> {
                    if (e.optLong("user_id") == userId) {
                      // Read on another device / just now: badge drops live.
                      clearUnread(e.optLong("conversation_id"))
                      refreshLists()
                      clearUnread(e.optLong("conversation_id"))
                    } else applyRead(e)
                  }
                  "message.created",
                  "message.updated",
                  "message.deleted",
                  "conversation.updated" -> {
                    applyIncoming(e)
                    // Chat-list preview/unread must follow realtime events
                    // even when another (or no) chat is open.
                    refreshLists()
                    runCatching { syncInbox(api) }
                  }
                  "invitation.created" -> invitations = api.list("/invitations")
                  "typing" -> {
                    if (
                      e.optLong("user_id") != userId &&
                        e.optLong("conversation_id") == selected?.optLong("id")
                    ) {
                      typing = "در حال نوشتن…"
                      delay(2500)
                      typing = ""
                    }
                  }
                }
              } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
              } catch (e: Throwable) {
                // A malformed/racing realtime event must never crash the app.
                error = e.message ?: "خطای همگام‌سازی"
              }
            }
          }

          override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (generation != socketGeneration) return
            if (response?.code == 401)
              viewModelScope.launch {
                api.store.token = ""
                me = null
                connected = false
                retry?.cancel()
              }
            else reconnect(generation)
          }

          override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (generation != socketGeneration) return
            reconnect(generation)
          }
        },
      )
  }

  private fun reconnect(generation: Int) {
    if (generation != socketGeneration || api.store.token.isEmpty()) return
    if (retry?.isActive == true) return // one reconnect path only
    // Keep showing "متصل" through a brief drop that reconnects quickly;
    // only surface "در حال اتصال…" if it stays down.
    disconnectGrace?.cancel()
    disconnectGrace =
      viewModelScope.launch {
        delay(4000)
        connected = false
      }
    retry =
      viewModelScope.launch {
        delay(reconnectDelay)
        reconnectDelay = (reconnectDelay * 2).coerceAtMost(15000)
        if (api.store.token.isNotEmpty()) connect()
      }
  }

  override fun onCleared() {
    socketGeneration++
    retry?.cancel()
    disconnectGrace?.cancel()
    socket?.cancel()
    super.onCleared()
  }
}
