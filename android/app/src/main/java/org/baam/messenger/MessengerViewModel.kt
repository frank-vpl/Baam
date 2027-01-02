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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
  // Server-side home-list filter (GET /conversations?filter=...):
  // "all" | "unread" | "groups" | "channels". [chats] always holds the
  // current filter's pages; switching refetches from the server instead
  // of filtering locally, so pagination covers the whole account.
  var chatFilter by mutableStateOf("all")
    private set
  private var selectedValue by mutableStateOf<JSONObject?>(null)
  var selected: JSONObject?
    get() = selectedValue
    set(value) {
      if (value?.optLong("id") != selectedValue?.optLong("id")) {
        // Pending direct -> real chat (created by the first send): keep the
        // attachments chosen for that first message.
        val materializing =
          selectedValue?.optBoolean("pending_direct") == true &&
            (value?.optLong("id") ?: 0) > 0
        messages = emptyList()
        if (!materializing) pendingFiles = emptyList()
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
  var searchUsers by mutableStateOf<List<JSONObject>>(emptyList())
  var searchQuery by mutableStateOf("")
  var exploreQuery by mutableStateOf("")
  var exploreKind by mutableStateOf("all")
  var contactsQuery by mutableStateOf("")
  var pins by mutableStateOf<List<JSONObject>>(emptyList())
  var error by mutableStateOf("")
  /** One-shot Android Toast message (download success, admin saves). */
  var toast by mutableStateOf("")
  fun showToast(message: String) { toast = message }
  var busy by mutableStateOf(false)
  var connected by mutableStateOf(false)
  var hasOlder by mutableStateOf(true)
  var loadingOlder by mutableStateOf(false)
  var reply by mutableStateOf<JSONObject?>(null)
  var editing by mutableStateOf<JSONObject?>(null)
  var typing by mutableStateOf("")
  var liked by mutableStateOf(api.store.liked)
  var myReactions by mutableStateOf(api.store.myReactions)

  /** A reaction to one of my messages that I have not jumped to yet. */
  data class UnseenReaction(
    val conversationId: Long,
    val messageId: Long,
    val emoji: String,
    val actor: String = "",
  )

  var unseenReactions by
    mutableStateOf(
      api.store.unseenReactions.mapNotNull { entry ->
        val parts = entry.split(":", limit = 4)
        val cid = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        val mid = parts.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
        UnseenReaction(cid, mid, parts.getOrNull(2).orEmpty(), parts.getOrNull(3).orEmpty())
      }
    )
  // Unread-reaction counts reported by the server on conversation payloads
  // (unread_reactions / unread_reaction_count / unseen_reactions ...), when
  // present; local detection below works without them.
  var serverReactionCounts by mutableStateOf<Map<Long, Int>>(emptyMap())
  private var dismissedReactionCounts = api.store.dismissedReactionCounts

  private fun saveUnseenReactions() {
    api.store.unseenReactions =
      unseenReactions
        .map { "${it.conversationId}:${it.messageId}:${it.emoji}:${it.actor}" }
        .toSet()
  }

  fun unseenReactionsFor(cid: Long): List<UnseenReaction> =
    unseenReactions.filter { it.conversationId == cid }.sortedBy { it.messageId }

  /** Effective unseen-reaction count for a chat (local + server fields). */
  fun unseenReactionCount(cid: Long): Int {
    val local = unseenReactions.count { it.conversationId == cid }
    val server =
      ((serverReactionCounts[cid] ?: 0) - (dismissedReactionCounts[cid] ?: 0))
        .coerceAtLeast(0)
    return maxOf(local, server)
  }

  fun addUnseenReaction(cid: Long, mid: Long, emoji: String, actor: String = "") {
    if (cid <= 0 || mid <= 0) return
    val entry = UnseenReaction(cid, mid, normalizeEmoji(emoji), actor)
    if (unseenReactions.any {
        it.conversationId == cid && it.messageId == mid && it.emoji == entry.emoji &&
          (actor.isEmpty() || it.actor == actor)
      }
    )
      return
    unseenReactions = unseenReactions + entry
    saveUnseenReactions()
  }

  /**
   * Jump to the next unseen reacted message in the open chat and mark it
   * seen; repeated taps walk through them sequentially. Hides the floating
   * @ button when none remain.
   */
  fun jumpToNextUnseenReaction() {
    val cid = selected?.optLong("id")?.takeIf { it > 0 } ?: return
    val next = unseenReactionsFor(cid).firstOrNull()
    if (next != null) {
      unseenReactions = unseenReactions - next
      saveUnseenReactions()
      jumpTo(next.messageId)
      markReactionsSeen(cid, next.messageId)
    } else if (unseenReactionCount(cid) > 0) {
      // Server reported a count but no message id: dismiss it.
      dismissedReactionCounts =
        dismissedReactionCounts + (cid to (serverReactionCounts[cid] ?: 0))
      api.store.dismissedReactionCounts = dismissedReactionCounts
      markReactionsSeen(cid, 0L)
    }
  }

  private fun markReactionsSeen(cid: Long, mid: Long) {
    // Keep the server-reported count in step locally even if the endpoint
    // below is not implemented yet (degrade gracefully, never error).
    val raw = serverReactionCounts[cid] ?: 0
    if (raw > 0) {
      dismissedReactionCounts =
        dismissedReactionCounts + (cid to ((dismissedReactionCounts[cid] ?: 0) + 1))
      api.store.dismissedReactionCounts = dismissedReactionCounts
    }
    launch {
      runCatching {
        api.call(
          "POST",
          "/conversations/$cid/reactions/seen",
          obj("message_id" to mid),
        )
      }
    }
  }

  /** Parse optional server unread-reaction fields from a conversation. */
  private fun noteServerReactions(chat: JSONObject) {
    val cid = chat.optLong("id").takeIf { it > 0 } ?: return
    val countKeys =
      listOf(
        "unread_reactions",
        "unread_reaction_count",
        "unseen_reactions",
        "unseen_reaction_count",
        "new_reactions",
        "reaction_unread_count",
      )
    val key = countKeys.firstOrNull { chat.has(it) && !chat.isNull(it) } ?: return
    val raw = chat.optInt(key).coerceAtLeast(0)
    if (raw == 0 && (dismissedReactionCounts[cid] ?: 0) > 0) {
      // Server caught up (seen elsewhere): reset the local dismissal.
      dismissedReactionCounts = dismissedReactionCounts - cid
      api.store.dismissedReactionCounts = dismissedReactionCounts
    }
    serverReactionCounts = serverReactionCounts + (cid to raw)
    if (raw > unseenReactionCount(cid)) {
      val last = chat.optJSONObject("last_reaction")
      val mid =
        listOf(
            chat.optLong("last_reaction_message_id"),
            chat.optLong("unread_reaction_message_id"),
            chat.optLong("reaction_message_id"),
            last?.optLong("message_id") ?: 0L,
          )
          .firstOrNull { it > 0 } ?: 0L
      val emoji =
        chat.text("last_reaction_emoji")
          .ifBlank { chat.text("reaction_emoji") }
          .ifBlank { last?.text("emoji").orEmpty() }
      if (mid > 0) addUnseenReaction(cid, mid, emoji)
    }
  }
  /** Incoming chat sound; default on, persisted toggle in app settings. */
  var chatSoundEnabled by mutableStateOf(api.store.chatSoundEnabled)
  fun updateChatSoundEnabled(enabled: Boolean) {
    chatSoundEnabled = enabled
    api.store.chatSoundEnabled = enabled
  }
  // Server pagination cursor for the chat list (the visible list is sorted
  // locally, so its last row is not the server cursor).
  private var chatsCursor = 0L
  private val pendingCreateLock = Mutex()
  private val soundedMessageIds = mutableSetOf<Long>()
  // Readers/viewers already counted locally per message, so a repeated
  // read/view event (the server re-emits unchanged cursors) and a
  // read+view pair for the same person never double-count.
  private val countedReaders = mutableSetOf<String>()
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
  private var refreshListsJob: Job? = null
  private var refreshListsPending = false
  private var inboxSyncJob: Job? = null
  private var typingJob: Job? = null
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

  /** Last-activity instant of a chat (latest message first in the list). */
  private fun chatActivityMillis(chat: JSONObject): Long {
    val raw =
      listOf(
          chat.optJSONObject("last_message")?.text("created_at").orEmpty(),
          chat.text("last_message_at"),
          chat.text("updated_at"),
          chat.text("created_at"),
        )
        .firstOrNull { it.isNotBlank() }
        ?: return 0L
    return runCatching { java.time.Instant.parse(raw).toEpochMilli() }
      .recoverCatching { java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
      .recoverCatching {
        java.time.LocalDateTime.parse(raw.take(19))
          .toInstant(java.time.ZoneOffset.UTC)
          .toEpochMilli()
      }
      .getOrDefault(0L)
  }

  private fun chatLastMessageId(chat: JSONObject): Long =
    maxOf(
      chat.optJSONObject("last_message")?.optLong("id") ?: 0L,
      chat.optLong("last_message_id"),
    )

  /** Pinned first, then latest message/activity first. Sort keys are
   * computed once per chat, not parsed again on every comparison. */
  fun sortChats(list: List<JSONObject>): List<JSONObject> {
    data class Keyed(
      val chat: JSONObject,
      val pinned: Boolean,
      val activity: Long,
      val lastMessageId: Long,
      val id: Long,
    )
    return list
      .filter { it.optLong("id") > 0 }
      .distinctBy { it.optLong("id") }
      .map {
        Keyed(it, it.optBoolean("pinned"), chatActivityMillis(it), chatLastMessageId(it), it.optLong("id"))
      }
      .sortedWith(
        compareByDescending<Keyed> { it.pinned }
          .thenByDescending { it.activity }
          .thenByDescending { it.lastMessageId }
          .thenByDescending { it.id }
      )
      .map { it.chat }
  }

  private fun hiddenMap(): MutableMap<Long, Pair<Long, Long>> =
    api.store.hiddenChats
      .mapNotNull { entry ->
        val p = entry.split(":")
        val id = p.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        id to ((p.getOrNull(1)?.toLongOrNull() ?: 0L) to (p.getOrNull(2)?.toLongOrNull() ?: 0L))
      }
      .toMap()
      .toMutableMap()

  private fun saveHidden(map: Map<Long, Pair<Long, Long>>) {
    api.store.hiddenChats =
      map.entries.map { (id, v) -> "$id:${v.first}:${v.second}" }.toSet()
  }

  /**
   * Drop locally cleared/deleted chats from a server list so a sync never
   * resurrects them. A chat returns only with a genuinely newer message
   * than the one present when it was cleared/deleted.
   */
  private fun filterHidden(list: List<JSONObject>): List<JSONObject> {
    val hidden = hiddenMap()
    if (hidden.isEmpty()) return list
    var changed = false
    val kept =
      list.filter { chat ->
        val mark = hidden[chat.optLong("id")] ?: return@filter true
        val newerMessage = chatLastMessageId(chat) > mark.first
        val newerActivity =
          (mark.first == 0L || chatLastMessageId(chat) == 0L) &&
            chatActivityMillis(chat) > mark.second &&
            mark.second > 0
        if (newerMessage || newerActivity) {
          hidden.remove(chat.optLong("id"))
          changed = true
          true
        } else false
      }
    if (changed) saveHidden(hidden)
    return kept
  }

  /**
   * Remove a chat locally right now (clear/delete/leave/gone on server)
   * and tombstone it so later syncs do not bring it back without a new
   * message.
   */
  fun removeChatLocally(chat: JSONObject) {
    val cid = chat.optLong("id").takeIf { it > 0 } ?: return
    val hidden = hiddenMap()
    val known = chats.firstOrNull { it.optLong("id") == cid } ?: chat
    hidden[cid] =
      maxOf(chatLastMessageId(known), chatLastMessageId(chat)) to
        maxOf(chatActivityMillis(known), chatActivityMillis(chat), System.currentTimeMillis())
    saveHidden(hidden)
    chats = chats.filterNot { it.optLong("id") == cid }
    if (selected?.optLong("id") == cid) {
      selected = null
      messages = emptyList()
      pins = emptyList()
    }
  }

  fun isNotFound(e: Throwable): Boolean {
    val m = e.message.orEmpty()
    return m.contains("پیدا نشد") || m.contains("not found", ignoreCase = true)
  }

  /** Move a chat to the top of its pinned group after new activity. */
  private fun bumpChat(cid: Long) {
    if (cid <= 0 || chats.none { it.optLong("id") == cid }) return
    chats =
      sortChats(
        chats.map { c ->
          if (c.optLong("id") != cid) c
          else
            JSONObject(c.toString())
              .put("last_message_at", java.time.Instant.now().toString())
        }
      )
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
      val body = if (register) obj("email" to email, "password" to password) else obj("identifier" to email, "password" to password)
      if (register) {
        val normalizedUsername = normalizeUsernameId(username)
        body.put("name", if (name.isBlank() || name == password) normalizedUsername else name)
        body.put("username", normalizedUsername)
      }
      val result = api.json("POST", if (register) "/auth/register" else "/auth/login", body)
      api.store.token = result.text("token").ifBlank { error("پاسخ ورود نامعتبر است") }
      signedIn()
    }

  private suspend fun signedIn() {
    me = api.json("GET", "/me").also { api.store.userId = it.optLong("id") }
    refreshLists(includeInvitations = true)
    connect()
    scheduleInbox(api.context)
    registerPush(api)
  }

  /** Zero a chat's unread badge locally, immediately (realtime read state). */
  fun clearUnread(cid: Long) {
    if (cid <= 0) return
    if (chatFilter == "unread") {
      // A read chat no longer belongs in the unread filter: drop the row
      // now instead of waiting for the sync. If the read never reached
      // the server, the next refreshLists() brings it back.
      chats = chats.filterNot { it.optLong("id") == cid }
      return
    }
    chats =
      chats.map { c ->
        if (c.optLong("id") != cid || c.optInt("unread_count") == 0) c
        else JSONObject(c.toString()).put("unread_count", 0)
      }
  }

  /**
   * Switch the home-list filter and refetch its first page from the
   * server. Tapping the active filter just refreshes it.
   */
  fun updateChatFilter(filter: String) {
    if (filter !in setOf("all", "unread", "groups", "channels")) return
    if (filter == chatFilter) {
      launch { refreshLists() }
      return
    }
    chatFilter = filter
    // Drop the previous filter's rows and cursor so pagination never
    // mixes filters; a fetch still in flight for the old filter is
    // discarded by the filter check in refreshLists/loadMoreChats.
    chats = emptyList()
    chatsCursor = 0L
    pageEnded.remove("chats:$filter")
    launch { refreshLists() }
  }

  suspend fun refreshLists(includeInvitations: Boolean = false) {
    val filter = chatFilter
    val page = api.list("/conversations?filter=$filter&limit=30")
    // Filter switched mid-flight: the newer fetch owns the list/cursor.
    if (filter != chatFilter) return
    chatsCursor = page.lastOrNull()?.optLong("id") ?: 0L
    pageEnded.remove("chats:$filter")
    if (page.size < 30) pageEnded.add("chats:$filter")
    page.forEach { noteServerReactions(it) }
    chats = sortChats(filterHidden(page))
    // Invitations do not change on message/reaction/read events; fetching
    // them on every realtime refresh was pure overhead in busy chats.
    if (includeInvitations) invitations = api.list("/invitations")
  }

  /**
   * Coalesced chat-list refresh for realtime bursts: at most one fetch in
   * flight, bursts collapse into one trailing fetch, and the UI is not
   * rebuilt for every single event in a busy group.
   */
  fun scheduleRefreshLists() {
    if (refreshListsJob?.isActive == true) {
      refreshListsPending = true
      return
    }
    refreshListsJob =
      viewModelScope.launch {
        delay(350)
        do {
          refreshListsPending = false
          runCatching { refreshLists() }
          if (refreshListsPending) delay(350)
        } while (refreshListsPending)
      }
  }

  private fun scheduleInboxSync() {
    if (inboxSyncJob?.isActive == true) return
    inboxSyncJob =
      viewModelScope.launch {
        delay(700)
        runCatching { syncInbox(api) }
      }
  }

  fun reload() = launch {
    refreshLists(includeInvitations = true)
    if (selected != null) refreshMessages()
  }

  fun togglePinChat(chat: JSONObject) = launch {
    val cid = chat.optLong("id").takeIf { it > 0 } ?: return@launch
    val pinned = !chat.optBoolean("pinned")
    // Optimistic local reorder; the sync below confirms it.
    chats =
      sortChats(
        chats.map {
          if (it.optLong("id") == cid) JSONObject(it.toString()).put("pinned", pinned) else it
        }
      )
    try {
      api.call("PUT", "/conversations/$cid/pin", obj("pinned" to pinned))
    } catch (e: Throwable) {
      if (isNotFound(e)) {
        removeChatLocally(chat)
        return@launch
      }
      throw e
    }
    runCatching { refreshLists() }
    error = if (pinned) "گفتگو سنجاق شد ✓" else "سنجاق گفتگو برداشته شد ✓"
  }

  /** One-sided clear: history disappears only for me, chat leaves my list. */
  fun clearHistory(chat: JSONObject) = launch {
    val cid = chat.optLong("id").takeIf { it > 0 } ?: return@launch
    try {
      api.call("POST", "/conversations/$cid/clear")
    } catch (e: Throwable) {
      // Already gone on the server (e.g. both sides deleted it): the local
      // removal below is still the correct outcome, not an error.
      if (!isNotFound(e)) throw e
    }
    removeChatLocally(chat)
    runCatching { refreshLists() }
    error = "تاریخچه برای تو پاک شد ✓"
  }

  /** One-sided private-chat delete: peer keeps the chat and history. */
  fun deleteChatSelf(chat: JSONObject) = launch {
    val cid = chat.optLong("id").takeIf { it > 0 } ?: return@launch
    try {
      api.call("DELETE", "/conversations/$cid?scope=self")
    } catch (e: Throwable) {
      if (!isNotFound(e)) throw e
    }
    removeChatLocally(chat)
    runCatching { refreshLists() }
    error = "گفتگو برای تو حذف شد ✓"
  }

  fun loadMoreChats() {
    val filter = chatFilter
    val key = "chats:$filter"
    if (!pageGate(key, true)) return
    launch {
      try {
        val before = chatsCursor.takeIf { it > 0 } ?: return@launch
        val next = api.list("/conversations?filter=$filter&limit=30&before=$before")
        // Filter switched mid-flight: discard the old filter's page so
        // it cannot merge into (or move the cursor of) the new list.
        if (filter != chatFilter) return@launch
        if (next.isNotEmpty()) chatsCursor = next.last().optLong("id")
        next.forEach { noteServerReactions(it) }
        chats = sortChats(filterHidden(chats + next))
        pageDone(key, next.size)
      } finally {
        pageLoading.remove(key)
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
    chatFilter = "all"
    chatsCursor = 0L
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
    if (cid > 0 && selected?.optLong("id") == cid)
      pins = runCatching { api.list("/conversations/$cid/pins") }.getOrDefault(emptyList())
  }

  /**
   * Open a private chat locally only. Nothing is created on the server
   * (and the other user sees nothing) until the first message is sent;
   * see [ensureRealChat]. An already-known real direct chat opens as-is.
   */
  fun openPendingDirect(user: JSONObject, identity: String = "") {
    val peerId = user.optLong("id")
    val existing =
      chats.firstOrNull { c ->
        c.text("kind") == "direct" &&
          peerId > 0 &&
          (c.optLong("peer_id") == peerId ||
            c.optJSONObject("peer")?.optLong("id") == peerId ||
            c.optLong("other_user_id") == peerId)
      }
    if (existing != null) {
      openChat(existing)
      return
    }
    val pending =
      obj(
        "id" to if (peerId > 0) -peerId else -1L,
        "kind" to "direct",
        "title" to user.text("name").ifBlank { user.text("username") },
        "avatar_id" to user.optLong("avatar_id"),
        "badge" to user.text("badge"),
        "peer_id" to peerId,
        "peer_online" to user.optBoolean("online"),
        "peer_last_seen_at" to user.text("last_seen_at"),
        "pending_direct" to true,
        "pending_identity" to identity.ifBlank { user.text("username") },
        "pending_peer_name" to user.text("name"),
        "pending_peer_username" to user.text("username"),
        "pending_peer_bio" to user.text("bio"),
        "pending_peer_badge" to user.text("badge"),
        "pending_peer_avatar_id" to user.optLong("avatar_id"),
        "pending_peer_online" to user.optBoolean("online"),
        "pending_peer_last_seen_at" to user.text("last_seen_at"),
      )
    selected = pending
    reply = null
    editing = null
    pendingFiles = emptyList()
    messages = emptyList()
    pins = emptyList()
    hasOlder = false
  }

  val selectedIsPendingDirect: Boolean
    get() = selected?.optBoolean("pending_direct") == true

  /**
   * Materialize a pending direct chat on the server (first send only) and
   * return the real conversation id. No-op for real chats.
   */
  private suspend fun ensureRealChat(): Long {
    val current = selected ?: return 0L
    if (current.optLong("id") > 0) return current.optLong("id")
    if (!current.optBoolean("pending_direct")) return 0L
    return pendingCreateLock.withLock {
      val again = selected ?: return@withLock 0L
      if (again.optLong("id") > 0) return@withLock again.optLong("id")
      val identity = again.text("pending_identity")
      if (identity.isBlank()) error("کاربر مقصد مشخص نیست")
      val chat =
        api.json("POST", "/conversations", obj("kind" to "direct", "identity" to identity))
      // A chat the user had cleared/deleted locally must not stay hidden
      // once they deliberately message again.
      val hidden = hiddenMap()
      if (hidden.remove(chat.optLong("id")) != null) saveHidden(hidden)
      selected = chat
      hasOlder = true
      chat.optLong("id")
    }
  }

  suspend fun refreshMessages() {
    val cid = selected?.optLong("id")?.takeIf { it > 0 } ?: return
    val loaded =
      try {
        api.list("/conversations/$cid/messages")
      } catch (e: Throwable) {
        if (isNotFound(e)) {
          // Deleted on the server (e.g. both sides deleted it): drop it
          // locally without an error and never resurrect it on sync.
          selected?.let { removeChatLocally(it) }
          return
        }
        throw e
      }
        .filter { it.optLong("id") > 0 }
        .distinctBy { it.optLong("id") }
    if (selected?.optLong("id") != cid) return
    loaded.forEach { m ->
      if (m.optLong("sender_id") == userId && userId > 0) {
        val flagged =
          m.optBoolean("reactions_unseen") ||
            m.optBoolean("unseen_reactions") ||
            m.optBoolean("has_unseen_reactions") ||
            m.optBoolean("reaction_unseen")
        val entry =
          m.optJSONArray("reactions")?.objects()?.firstOrNull {
            it.optBoolean("unseen") || it.optBoolean("is_new") || it.optBoolean("new")
          }
        if (flagged || entry != null)
          addUnseenReaction(cid, m.optLong("id"), entry?.text("emoji").orEmpty())
      }
    }
    messages = loaded
    hasOlder = loaded.size == 30
    val newest = loaded.firstOrNull()?.optLong("id") ?: 0
    if (newest > 0) {
      clearUnread(cid)
      runCatching { api.call("POST", "/conversations/$cid/read", obj("message_id" to newest)) }
      // Coalesced list sync so the badge cannot resurrect from a stale
      // fetch, without a full fetch on every message reload.
      scheduleRefreshLists()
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
            (messages + more).filter { it.optLong("id") > 0 }.distinctBy { it.optLong("id") }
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
          showToast("دانلود با موفقیت انجام شد ✓")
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

  /**
   * Post a message, materializing a pending direct chat atomically via
   * POST /conversations/direct/messages (identity + message payload) so a
   * failed first message leaves no empty conversation behind. Falls back
   * to create-then-send on an older server without that endpoint.
   * Returns the real conversation id.
   */
  private suspend fun postMessage(payload: JSONObject): Long {
    val current = selected ?: error("گفتگویی انتخاب نشده است")
    if (!current.optBoolean("pending_direct")) {
      val cid = current.optLong("id").takeIf { it > 0 } ?: error("گفتگو نامعتبر است")
      api.call("POST", "/conversations/$cid/messages", payload)
      return cid
    }
    val identity = current.text("pending_identity")
    if (identity.isBlank()) error("کاربر مقصد مشخص نیست")
    val directPayload = JSONObject(payload.toString()).put("identity", identity)
    val message =
      try {
        api.json("POST", "/conversations/direct/messages", directPayload)
      } catch (e: Throwable) {
        if (!isNotFound(e)) throw e
        val cid = ensureRealChat().takeIf { it > 0 } ?: error("گفتگو ساخته نشد")
        api.call("POST", "/conversations/$cid/messages", payload)
        return cid
      }
    val cid =
      listOf(
          message.optLong("conversation_id"),
          message.optJSONObject("conversation")?.optLong("id") ?: 0L,
        )
        .firstOrNull { it > 0 }
        ?: run {
          // Response carried no conversation id: resolve from the list.
          refreshLists()
          chats.firstOrNull {
            it.text("kind") == "direct" && it.optLong("peer_id") == current.optLong("peer_id")
          }?.optLong("id") ?: 0L
        }
    if (cid <= 0) error("گفتگو ساخته نشد")
    val hidden = hiddenMap()
    if (hidden.remove(cid) != null) saveHidden(hidden)
    if (selected?.optBoolean("pending_direct") == true) {
      selected =
        JSONObject(current.toString())
          .put("id", cid)
          .put("pending_direct", false)
          .put("deferred", false)
      hasOlder = true
    }
    return cid
  }

  fun send(text: String, onDone: () -> Unit) = launch {
    var cid = selected?.optLong("id") ?: return@launch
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
      // Upload first: if the user cancels, a pending direct chat still
      // does not exist on the server.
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
      try {
        // First message in a pending direct chat creates it now.
        cid = postMessage(payload)
      } catch (e: Throwable) {
        if (isNotFound(e) && cid > 0) {
          selected?.takeIf { it.optLong("id") == cid }?.let { removeChatLocally(it) }
          runCatching { refreshLists() }
          return@launch
        }
        media.forEach { runCatching { api.call("DELETE", "/media/${it.optLong("id")}") } }
        throw e
      }
      if (pendingSends[cid]?.second == requestID) pendingSends.remove(cid)
      if (selected?.optLong("id") == cid) {
        reply = null
        pendingFiles = emptyList()
      }
      bumpChat(cid)
    }
    onDone()
    if (selected?.optLong("id") == cid) refreshMessages()
    refreshLists()
    if (selected?.optLong("id") == cid)
      chats.firstOrNull { it.optLong("id") == cid }?.let { selected = it }
  }

  fun sendLocation(lat: Double, lon: Double) = launch {
    val cid =
      postMessage(
        obj(
          "client_id" to UUID.randomUUID().toString(),
          "kind" to "location",
          "body" to obj("latitude" to lat, "longitude" to lon).toString(),
        )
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

  private fun normalizeEmoji(emoji: String) = if (emoji == "❤️") "❤" else emoji

  /** My current reaction on a message, from local state or the server flag. */
  fun myReactionOn(m: JSONObject): String? {
    val mid = m.optLong("id")
    myReactions[mid]?.let { return normalizeEmoji(it) }
    if (mid in liked) return "❤"
    return m.optJSONArray("reactions")?.objects()
      ?.firstOrNull { it.optBoolean("mine") }
      ?.text("emoji")
      ?.let { normalizeEmoji(it) }
  }

  private fun setMyReaction(mid: Long, emoji: String?) {
    myReactions = if (emoji == null) myReactions - mid else myReactions + (mid to emoji)
    api.store.myReactions = myReactions
    liked = if (emoji == "❤") liked + mid else liked - mid
    api.store.liked = liked
  }

  private fun adjustReaction(mid: Long, emoji: String, delta: Int, mineAfter: Boolean) {
    val target = normalizeEmoji(emoji)
    messages =
      messages.map { msg ->
        if (msg.optLong("id") != mid) msg
        else
          runCatching {
              val copy = JSONObject(msg.toString())
              val reactions =
                copy.optJSONArray("reactions")?.objects()?.toMutableList() ?: mutableListOf()
              val entry =
                reactions.firstOrNull { normalizeEmoji(it.text("emoji")) == target }
              if (entry == null) {
                if (delta > 0)
                  reactions.add(obj("emoji" to target, "count" to delta, "mine" to mineAfter))
              } else {
                val next = entry.optInt("count") + delta
                if (next <= 0) reactions.remove(entry)
                else {
                  entry.put("count", next)
                  entry.put("mine", mineAfter)
                }
              }
              copy.put("reactions", JSONArray(reactions))
              copy
            }
            .getOrDefault(msg)
      }
  }

  /** Telegram-style heart toggle: like, tap again to unlike. */
  fun toggleHeart(m: JSONObject) = reactEmoji(m, "❤")

  /**
   * Tap a reaction chip / picker emoji: if it is already my reaction it is
   * removed, otherwise it becomes (or replaces) my reaction. Applied
   * optimistically first, then confirmed via the API toggle
   * (PUT emoji, or empty emoji to clear); rolled back on failure.
   */
  fun reactEmoji(m: JSONObject, rawEmoji: String) = launch {
    val mid = m.optLong("id")
    if (mid <= 0 || rawEmoji.isBlank()) return@launch
    val emoji = normalizeEmoji(rawEmoji)
    val current = myReactionOn(m)
    val removing = current == emoji
    // Optimistic update.
    if (current != null) adjustReaction(mid, current, -1, mineAfter = false)
    if (!removing) adjustReaction(mid, emoji, +1, mineAfter = true)
    setMyReaction(mid, if (removing) null else emoji)
    try {
      // Empty emoji clears my reaction on the server.
      api.call("PUT", "/messages/$mid/reaction", obj("emoji" to if (removing) "" else emoji))
    } catch (e: Throwable) {
      // Roll back to the previous reaction.
      if (!removing) adjustReaction(mid, emoji, -1, mineAfter = false)
      if (current != null) adjustReaction(mid, current, +1, mineAfter = true)
      setMyReaction(mid, current)
      throw e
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
      if (kind == "direct") {
        // Private chats are local-only until the first message.
        val user = api.json("GET", "/users/lookup?identity=" + Uri.encode(identity.trim()))
        openPendingDirect(user, identity.trim())
        return@launch
      }
      val chat =
        api.json(
          "POST",
          "/conversations",
          obj(
            "kind" to kind,
            "title" to title,
            "slug" to normalizeUsernameId(slug),
            "visibility" to visibility,
            "identity" to identity,
          ),
        )
      refreshLists()
      selected = chat
      refreshMessages()
    }

  fun join(slug: String) = launch {
    val chat = api.json("POST", "/conversations/join", obj("slug" to normalizeUsernameId(slug)))
    refreshLists()
    selected = chat
    refreshMessages()
  }

  /** Home search: public groups/channels AND people, both from the
   * server database, partial/@/case-insensitive, scroll-paginated. */
  fun search(q: String, more: Boolean = false) {
    if (!more) {
      searchQuery = q
      pageEnded.remove("search")
      pageEnded.remove("searchUsers")
    }
    if (searchQuery.isBlank()) return
    launch {
      if (!more || "search" !in pageEnded) {
        val before =
          if (more && searchResults.isNotEmpty())
            "&before=${searchResults.lastOrNull()?.optLong("id") ?: 0}"
          else ""
        val next = api.list("/search?q=" + Uri.encode(searchQuery) + before)
        searchResults =
          if (more) (searchResults + next).distinctBy { it.optLong("id") } else next
        if (next.size < 30) pageEnded.add("search")
      }
      if (!more || "searchUsers" !in pageEnded) {
        val after =
          if (more && searchUsers.isNotEmpty())
            "&after=${searchUsers.lastOrNull()?.optLong("id") ?: 0}"
          else ""
        val next = api.list("/users/search?q=" + Uri.encode(searchQuery) + after)
        searchUsers = if (more) (searchUsers + next).distinctBy { it.optLong("id") } else next
        if (next.size < 30) pageEnded.add("searchUsers")
      }
    }
  }

  fun loadExplore(more: Boolean = false) {
    if (!pageGate("explore", more)) return
    launch {
      try {
        val params = mutableListOf<String>()
        if (exploreQuery.isNotBlank()) params += "q=" + Uri.encode(exploreQuery)
        if (exploreKind != "all") params += "kind=$exploreKind"
        if (more && explore.isNotEmpty())
          params += "before=${explore.lastOrNull()?.optLong("id") ?: 0}"
        val path = "/explore" + if (params.isEmpty()) "" else "?" + params.joinToString("&")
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
        val params = mutableListOf<String>()
        if (contactsQuery.isNotBlank()) params += "q=" + Uri.encode(contactsQuery)
        if (more && contacts.isNotEmpty())
          params += "after=${contacts.lastOrNull()?.optLong("id") ?: 0}"
        val next =
          api.list("/contacts" + if (params.isEmpty()) "" else "?" + params.joinToString("&"))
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
    val cid =
      postMessage(
        obj(
          "client_id" to UUID.randomUUID().toString(),
          "kind" to "poll",
          "body" to question,
          "options" to JSONArray(options),
        )
      )
    if (selected?.optLong("id") == cid) refreshMessages()
    refreshLists()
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
      openPendingDirect(user, identity)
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
    if (updated != null && updated.optLong("sender_id") == userId && userId > 0) {
      val before = messages.firstOrNull { it.optLong("id") == messageID }
      val beforeReactions = before?.optJSONArray("reactions")?.objects().orEmpty()
      val afterReactions = updated.optJSONArray("reactions")?.objects().orEmpty()
      val beforeTotal = beforeReactions.sumOf { it.optInt("count") }
      val afterTotal = afterReactions.sumOf { it.optInt("count") }
      // Someone else reacted to my message (not my own reaction change).
      if (before != null && afterTotal > beforeTotal) {
        val grown =
          afterReactions.firstOrNull { entry ->
            entry.optInt("count") >
              (beforeReactions
                .firstOrNull { normalizeEmoji(it.text("emoji")) == normalizeEmoji(entry.text("emoji")) }
                ?.optInt("count") ?: 0) && !entry.optBoolean("mine")
          }
        if (grown != null) addUnseenReaction(cid, messageID, grown.text("emoji"))
      }
    }
    messages =
      if (updated == null) messages.filterNot { it.optLong("id") == messageID }
      else {
        val existing = messages.indexOfFirst { it.optLong("id") == messageID }
        when {
          existing >= 0 -> messages.toMutableList().also { it[existing] = updated }
          // Newest-first list: a created message belongs at the head
          // unless an even newer one already landed.
          messages.firstOrNull()?.optLong("id")?.let { messageID > it } != false ->
            listOf(updated) + messages
          else -> (messages + updated).sortedByDescending { it.optLong("id") }
        }
      }
    if (created && updated != null) {
      clearUnread(cid)
      runCatching { api.call("POST", "/conversations/$cid/read", obj("message_id" to messageID)) }
      clearUnread(cid)
    }
  }

  /**
   * Live seen/view counts, updated in place on the open chat's messages:
   * no reload, no loading state, no list refresh.
   *
   * Handles the server's cursor event
   * (`message.read {conversation_id, user_id, message_id, reader}`) and
   * view events (`message.viewed` / `message.views` / `message.seen` …),
   * which may carry authoritative `views` / `view_count` / `seen_count`
   * for one message, a nested `message`, or a `messages`/`updates` array
   * of per-message counts. Authoritative counts win (monotonically, so a
   * racing stale event cannot make a count flicker backwards); without
   * them the reader/viewer is counted once per message — for every
   * sender, not just my own messages, so group seen eyes and channel
   * view counts move live too. `seen_count` is incremented, never reset
   * to the (server-capped) `seen_by` length.
   */
  private fun applyReadOrView(event: JSONObject) {
    val cid = event.optLong("conversation_id")
    if (cid > 0 && selected?.optLong("id") != cid) return
    if (messages.isEmpty()) return
    val type = event.text("type")
    val isViewEvent = "view" in type
    val reader =
      event.optJSONObject("reader") ?: event.optJSONObject("viewer")
        ?: event.optJSONObject("user") ?: event.optJSONObject("actor")
    val readerId =
      listOf(
          event.optLong("user_id"),
          event.optLong("viewer_id"),
          event.optLong("reader_id"),
          event.optLong("actor_id"),
          reader?.optLong("id") ?: 0L,
        )
        .firstOrNull { it > 0 } ?: 0L
    val upTo =
      listOf(
          event.optLong("message_id"),
          event.optLong("read_id"),
          event.optLong("up_to_message_id"),
          event.optJSONObject("message")?.optLong("id") ?: 0L,
        )
        .firstOrNull { it > 0 } ?: 0L

    // Authoritative per-message counts, keyed by message id.
    val authoritative = mutableMapOf<Long, Pair<Long?, Long?>>()
    fun noteCounts(o: JSONObject) {
      val mid =
        listOf(o.optLong("message_id"), o.optLong("id")).firstOrNull { it > 0 } ?: return
      val views =
        listOf("views", "view_count", "views_count")
          .firstOrNull { o.has(it) && !o.isNull(it) }
          ?.let { o.optLong(it) }
      val seen =
        listOf("seen_count", "seen", "read_count")
          .firstOrNull { o.has(it) && !o.isNull(it) && o.opt(it) is Number }
          ?.let { o.optLong(it) }
      if (views != null || seen != null) authoritative[mid] = views to seen
    }
    noteCounts(event)
    event.optJSONObject("message")?.let { noteCounts(it) }
    listOf("messages", "updates", "items", "counts").forEach { key ->
      event.optJSONArray(key)?.objects()?.forEach { noteCounts(it) }
    }
    if (authoritative.isEmpty() && (readerId <= 0L || upTo <= 0L)) return

    val channel = selected?.text("kind") == "channel"
    var changed = false
    // Mutate counters in place and publish a shallow list copy. The old
    // code deep-copied every in-range message via JSONObject(m.toString())
    // — serialize+parse of full bodies for the whole loaded history on
    // every read event, on the main thread. MessageBubble receives
    // seenCount/views as primitives, so only changed bubbles recompose.
    for (m in messages) {
      val mid = m.optLong("id")
      val counts = authoritative[mid]
      val inRange =
        counts != null ||
          (readerId > 0L && m.optLong("sender_id") != readerId &&
            (if (isViewEvent) mid == upTo else mid in 1..upTo))
      if (!inRange) continue
      if (counts?.first != null && counts.first!! > m.optLong("views")) {
        m.put("views", counts.first)
        changed = true
      }
      if (counts?.second != null && counts.second!! > m.optLong("seen_count")) {
        m.put("seen_count", counts.second)
        changed = true
      }
      // My own read/view is already in the loaded counts; only
      // authoritative counts from my own events may move them.
      if (readerId > 0L && readerId != userId &&
          readerId != m.optLong("sender_id") &&
          (isViewEvent || mid in 1..upTo)) {
        val key = "${selected?.optLong("id")}:$mid:$readerId"
        if (key !in countedReaders) {
          val seenBy = m.optJSONArray("seen_by") ?: JSONArray()
          val alreadyListed =
            (0 until seenBy.length()).any {
              seenBy.optJSONObject(it)?.optLong("id") == readerId
            }
          if (!alreadyListed) {
            countedReaders.add(key)
            if (countedReaders.size > 10000) countedReaders.clear()
            if (reader != null &&
                (reader.text("name").isNotBlank() || reader.text("username").isNotBlank())) {
              seenBy.put(reader)
              m.put("seen_by", seenBy)
            }
            if (counts?.second == null)
              m.put(
                "seen_count",
                maxOf(m.optLong("seen_count") + 1, seenBy.length().toLong()),
              )
            if ((channel || isViewEvent) && counts?.first == null)
              m.put("views", m.optLong("views") + 1)
            changed = true
          } else {
            countedReaders.add(key)
          }
        }
      }
    }
    if (changed) messages = messages.toList()
  }

  /** Story view count, in place on the loaded story list. */
  private fun applyStoryView(event: JSONObject) {
    val sid =
      listOf(event.optLong("story_id"), event.optLong("id")).firstOrNull { it > 0 } ?: return
    val authoritative =
      listOf("view_count", "views", "views_count")
        .firstOrNull { event.has(it) && !event.isNull(it) }
        ?.let { event.optLong(it) }
    val viewerId =
      listOf(event.optLong("user_id"), event.optLong("viewer_id"))
        .firstOrNull { it > 0 } ?: 0L
    var changed = false
    val updated =
      storyList.map { story ->
        if (story.optLong("id") != sid) story
        else {
          val copy = JSONObject(story.toString())
          when {
            authoritative != null && authoritative > copy.optLong("view_count") -> {
              copy.put("view_count", authoritative)
              changed = true
            }
            authoritative == null && viewerId > 0L && viewerId != userId -> {
              val key = "story:$sid:$viewerId"
              if (key !in countedReaders) {
                countedReaders.add(key)
                copy.put("view_count", copy.optLong("view_count") + 1)
                changed = true
              }
            }
          }
          copy
        }
      }
    if (changed) storyList = updated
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
                  "message.read",
                  "message.seen" -> {
                    if (e.optLong("user_id") == userId) {
                      // Read on another device / just now: badge drops live.
                      // Counts still update in place if the event carries
                      // them; never reload messages for a read receipt.
                      applyReadOrView(e)
                      clearUnread(e.optLong("conversation_id"))
                      scheduleRefreshLists()
                    } else applyReadOrView(e)
                  }
                  // Channel/story view counts: in place only, no reload.
                  "message.viewed",
                  "message.view",
                  "message.views",
                  "message.view_count",
                  "conversation.viewed",
                  "views.updated" -> applyReadOrView(e)
                  "story.viewed",
                  "story.view",
                  "story.views" -> applyStoryView(e)
                  "conversation.deleted" -> {
                    val cid = e.optLong("conversation_id")
                    chats.firstOrNull { it.optLong("id") == cid }?.let { removeChatLocally(it) }
                      ?: selected?.takeIf { it.optLong("id") == cid }?.let {
                        removeChatLocally(it)
                      }
                    scheduleRefreshLists()
                  }
                  "message.created",
                  "message.updated",
                  "message.deleted",
                  "conversation.updated" -> {
                    val created = e.text("type") == "message.created"
                    val cid = e.optLong("conversation_id")
                    val mid = e.optLong("message_id")
                    if (created) bumpChat(cid)
                    applyIncoming(e)
                    // Chat-list preview/unread/order must follow realtime
                    // events even when another (or no) chat is open;
                    // coalesced so a busy group does not refetch per event.
                    scheduleRefreshLists()
                    if (created && chatSoundEnabled && mid > 0 && mid !in soundedMessageIds) {
                      // Sender from the event if present, else from the
                      // refreshed list preview / open messages. Never beep
                      // for my own messages.
                      val senderId =
                        listOf(
                            e.optLong("sender_id"),
                            e.optJSONObject("message")?.optLong("sender_id") ?: 0L,
                            e.optJSONObject("sender")?.optLong("id") ?: 0L,
                            messages.firstOrNull { it.optLong("id") == mid }
                              ?.optLong("sender_id") ?: 0L,
                            chats
                              .firstOrNull { it.optLong("id") == cid }
                              ?.optJSONObject("last_message")
                              ?.takeIf { it.optLong("id") == mid }
                              ?.optLong("sender_id") ?: 0L,
                          )
                          .firstOrNull { it > 0 } ?: 0L
                      val chatRow = chats.firstOrNull { it.optLong("id") == cid }
                      val muted =
                        chatRow?.optBoolean("muted") == true ||
                          chatRow?.optBoolean("sound_muted") == true
                      if (senderId > 0 && senderId != userId && !muted) {
                        soundedMessageIds.add(mid)
                        if (soundedMessageIds.size > 200) soundedMessageIds.clear()
                        ChatSound.playIncoming(api.context)
                      } else if (senderId == userId) {
                        soundedMessageIds.add(mid)
                      }
                    }
                    scheduleInboxSync()
                  }
                  "reaction.created",
                  "reaction.updated",
                  "message.reaction",
                  "message.reacted" -> {
                    val cid = e.optLong("conversation_id")
                    val mid =
                      listOf(e.optLong("message_id"), e.optJSONObject("message")?.optLong("id") ?: 0L)
                        .firstOrNull { it > 0 } ?: 0L
                    val actorId =
                      listOf(
                          e.optLong("user_id"),
                          e.optLong("actor_id"),
                          e.optJSONObject("user")?.optLong("id") ?: 0L,
                          e.optJSONObject("actor")?.optLong("id") ?: 0L,
                        )
                        .firstOrNull { it > 0 } ?: 0L
                    val targetSender =
                      listOf(
                          e.optLong("message_sender_id"),
                          e.optJSONObject("message")?.optLong("sender_id") ?: 0L,
                        )
                        .firstOrNull { it > 0 } ?: 0L
                    val mineTarget =
                      targetSender == userId ||
                        messages.any { it.optLong("id") == mid && it.optLong("sender_id") == userId }
                    if (actorId != userId && (mineTarget || targetSender == 0L)) {
                      addUnseenReaction(
                        cid,
                        mid,
                        e.text("emoji").ifBlank {
                          e.optJSONObject("reaction")?.text("emoji").orEmpty()
                        },
                        e.optJSONObject("user")?.text("name").orEmpty()
                          .ifBlank { e.optJSONObject("actor")?.text("name").orEmpty() },
                      )
                      bumpChat(cid)
                    }
                    // Patch the one reacted message instead of reloading
                    // the whole history + chat list per reaction.
                    if (selected?.optLong("id") == cid) applyIncoming(e)
                    scheduleRefreshLists()
                  }
                  "invitation.created" -> invitations = api.list("/invitations")
                  "typing" -> {
                    if (
                      e.optLong("user_id") != userId &&
                        e.optLong("conversation_id") == selected?.optLong("id")
                    ) {
                      typing = "در حال نوشتن…"
                      typingJob?.cancel()
                      typingJob =
                        viewModelScope.launch {
                          delay(2500)
                          typing = ""
                        }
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
