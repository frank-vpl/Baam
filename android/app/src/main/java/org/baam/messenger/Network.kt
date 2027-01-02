package org.baam.messenger

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject

fun obj(vararg pairs: Pair<String, Any?>) =
  JSONObject().apply { pairs.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }

fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }

fun JSONObject.text(key: String) = if (isNull(key)) "" else optString(key, "")


// Compress images before upload: cap the long edge and re-encode as JPEG
// quality 88 so story/attachment photos shrink a lot with no visible
// quality loss. Returns null (send original) for GIFs, failures, or when
// re-encoding would not make the file smaller.
private fun compressImage(
  context: Context,
  uri: Uri,
  purpose: String,
  originalSize: Long,
): ByteArray? =
  runCatching {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    val maxDim = when (purpose) { "avatar" -> 1024; "story" -> 1920; else -> 2560 }
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim)
      sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    var bitmap =
      resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        ?: return@runCatching null
    // Respect EXIF orientation so re-encoded photos are not rotated.
    val orientation =
      resolver.openInputStream(uri)?.use {
        runCatching {
          ExifInterface(it).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
          )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
      } ?: ExifInterface.ORIENTATION_NORMAL
    val degrees =
      when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
      }
    if (degrees != 0f) {
      val matrix = Matrix().apply { postRotate(degrees) }
      bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
    val longEdge = maxOf(bitmap.width, bitmap.height)
    if (longEdge > maxDim) {
      val scale = maxDim.toFloat() / longEdge
      bitmap =
        Bitmap.createScaledBitmap(
          bitmap,
          (bitmap.width * scale).toInt().coerceAtLeast(1),
          (bitmap.height * scale).toInt().coerceAtLeast(1),
          true,
        )
    }
    val out = java.io.ByteArrayOutputStream()
    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)) return@runCatching null
    val bytes = out.toByteArray()
    if (originalSize > 0 && bytes.size >= originalSize) null else bytes
  }.getOrNull()

class SessionStore(context: Context) {
  private val prefs = context.getSharedPreferences("session", Context.MODE_PRIVATE)

  private fun key(): SecretKey {
    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (ks.getKey("baam-session-v1", null) as? SecretKey)?.let {
      return it
    }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
      .apply {
        init(
          KeyGenParameterSpec.Builder(
              "baam-session-v1",
              KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        )
      }
      .generateKey()
  }

  var token: String
    get() =
      runCatching {
          val raw = Base64.decode(prefs.getString("token", ""), Base64.NO_WRAP)
          if (raw.size < 13) ""
          else
            Cipher.getInstance("AES/GCM/NoPadding").run {
              init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
              String(doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8)
            }
        }
        .getOrDefault("")
    set(value) {
      if (value.isEmpty()) {
        prefs.edit().remove("token").putLong("lastNotification", 0).apply()
        return
      }
      val cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
      prefs
        .edit()
        .putString(
          "token",
          Base64.encodeToString(
            cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP,
          ),
        )
        .putLong("lastNotification", 0)
        .apply()
    }

  var server: String
    get() {
      val stored =
        (prefs.getString("server", BuildConfig.DEFAULT_SERVER) ?: BuildConfig.DEFAULT_SERVER)
          .trimEnd('/')
      // The official server moved: migrate installs that saved the old domain.
      // The database (and therefore existing tokens) moved with it.
      if (stored == "https://app.ccloudtvapp.com" && BuildConfig.DEFAULT_SERVER != stored) {
        prefs.edit().putString("server", BuildConfig.DEFAULT_SERVER).apply()
        return BuildConfig.DEFAULT_SERVER.trimEnd('/')
      }
      return stored
    }
    set(value) {
      val parsed = Uri.parse(value.trim())
      require(
        parsed.scheme == "https" &&
          !parsed.host.isNullOrEmpty() &&
          parsed.userInfo == null &&
          parsed.query == null &&
          parsed.fragment == null &&
          parsed.path.orEmpty().trim('/').isEmpty()
      ) {
        "آدرس باید HTTPS و بدون مسیر باشد"
      }
      val next = value.trim().trimEnd('/')
      if (server != next) token = ""
      prefs.edit().putString("server", next).apply()
    }

  /** Message ids the user heart-reacted to (server stores the reaction;
   *  this only remembers which ones are ours so the heart can toggle). */
  var liked: Set<Long>
    get() =
      prefs.getStringSet("liked", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
    set(v) {
      prefs.edit().putStringSet("liked", v.map { it.toString() }.toSet()).apply()
    }

  /** My reaction per message: "messageId:emoji" (tap again removes it). */
  var myReactions: Map<Long, String>
    get() =
      prefs
        .getStringSet("my_reactions", emptySet())
        .orEmpty()
        .mapNotNull { entry ->
          val id = entry.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
          val emoji = entry.substringAfter(':', "")
          if (emoji.isEmpty()) null else id to emoji
        }
        .toMap()
    set(v) {
      prefs
        .edit()
        .putStringSet("my_reactions", v.entries.map { "${it.key}:${it.value}" }.toSet())
        .apply()
    }

  /** Unseen reactions to my messages: "conversationId:messageId:emoji:actor". */
  var unseenReactions: Set<String>
    get() = prefs.getStringSet("unseen_reactions", emptySet()).orEmpty()
    set(v) {
      prefs.edit().putStringSet("unseen_reactions", v).apply()
    }

  /** Server unread-reaction counts already dismissed locally, per chat. */
  var dismissedReactionCounts: Map<Long, Int>
    get() =
      prefs
        .getStringSet("dismissed_reaction_counts", emptySet())
        .orEmpty()
        .mapNotNull { entry ->
          val id = entry.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
          val n = entry.substringAfter(':', "").toIntOrNull() ?: return@mapNotNull null
          id to n
        }
        .toMap()
    set(v) {
      prefs
        .edit()
        .putStringSet(
          "dismissed_reaction_counts",
          v.entries.map { "${it.key}:${it.value}" }.toSet(),
        )
        .apply()
    }

  var userId: Long
    get() = prefs.getLong("userId", 0)
    set(v) {
      prefs.edit().putLong("userId", v).apply()
    }

  /** Incoming-message chat sound; on by default, toggle in app settings. */
  var chatSoundEnabled: Boolean
    get() = prefs.getBoolean("chat_sound_enabled", true)
    set(v) {
      prefs.edit().putBoolean("chat_sound_enabled", v).apply()
    }

  /**
   * Chats cleared/deleted locally: "conversationId:lastMessageId:activityMillis".
   * A sync must not resurrect them; only a genuinely newer message does.
   */
  var hiddenChats: Set<String>
    get() = prefs.getStringSet("hidden_chats", emptySet()).orEmpty()
    set(v) {
      prefs.edit().putStringSet("hidden_chats", v).apply()
    }

  var lastNotification: Long
    get() = prefs.getLong("lastNotification", 0)
    set(v) {
      prefs.edit().putLong("lastNotification", v).apply()
    }

  val device: String
    get() {
      val old = prefs.getString("device", null)
      if (old != null) return old
      return UUID.randomUUID().toString().also { prefs.edit().putString("device", it).apply() }
    }
}


/** Map raw server (English) errors to clear Persian messages. */
fun persianServerError(raw: String, code: Int): String {
  val e = raw.trim().lowercase()
  return when {
    e.contains("storage connection") || e.contains("storage upload") -> "اتصال به ذخیره‌سازی ناموفق بود؛ اطلاعات FTP/S3 را بررسی کنید"
    e.contains("invalid storage") -> "تنظیمات ذخیره‌سازی معتبر نیست"
    e.contains("story daily limit") -> "سقف استوری روزانهٔ نقش تو پر شده است"
    e.contains("reaction not allowed") -> "این ری‌اکشن در این گفتگو مجاز نیست"
    e.contains("edit window expired") -> "مهلت ویرایش این پیام تمام شده است؛ حذف همیشه ممکن است"
    e.contains("pin limit") -> "حداکثر ۵ گفتگو می‌توانید سنجاق کنید"
    e.contains("cannot leave") && e.contains("forced") ->
      "عضویت در این گفتگو اجباری است و امکان خروج از آن نیست"
    e.contains("forced membership") -> "عضویت در این گفتگو اجباری است و امکان خروج از آن نیست"
    e.contains("forced channel") || e.contains("forced group") ->
      "عضویت اجباری فقط برای گروه یا کانال ممکن است"
    // Removed-member ban: the user was kicked from this group/channel and
    // stays banned until a manager unbans them, so joining again and
    // posting both fail with this notice instead of a generic 403.
    e.contains("banned from") || e.contains("banned in this") ||
      e.contains("conversation ban") || e.contains("member banned") ||
      e.contains("you are banned") || e.contains("removed and banned") ||
      e.contains("is banned") || e.contains("banned user") || e == "banned" ||
      e.contains("ban not found") ->
      if (e.contains("ban not found")) "این کاربر در فهرست اعضای حذف‌شده نیست"
      else "از این گفتگو حذف و مسدود شده‌اید؛ امکان عضویت دوباره یا ارسال پیام در آن را ندارید"
    e.contains("invalid password") -> "رمز فعلی اشتباه است یا رمز تازه معتبر نیست؛ رمز تازه باید حداقل ۱۰ کاراکتر باشد"
    e.contains("report not found") -> "گزارش پیدا نشد؛ شاید قبلاً حذف شده باشد"
    e.contains("bio too long") -> "بیو نباید بیشتر از ۲۰۰ کاراکتر باشد"
    e.contains("invalid credentials") -> "ایمیل یا رمز عبور اشتباه است"
    e.contains("too many login") -> "تلاش‌های ورود زیاد شد؛ کمی بعد دوباره امتحان کنید"
    e.contains("account unavailable") -> "این حساب در دسترس نیست"
    e.contains("session expired") || e.contains("authentication required") ->
      "نشست شما منقضی شده است؛ دوباره وارد شوید"
    e.contains("username or slug already in use") ->
      "این آیدی قبلاً توسط کاربر، گروه یا کانال دیگری گرفته شده است"
    e.contains("email or username unavailable") || e.contains("value already in use") ->
      "این ایمیل یا آیدی قبلاً استفاده شده است"
    e.contains("invalid username") || e.contains("invalid slug") -> UsernameIdErrorFa
    e.contains("invalid registration") || e.contains("password") ->
      "اطلاعات ثبت‌نام معتبر نیست؛ آیدی باید ۳ تا ۳۲ کاراکتر انگلیسی و شروع با حرف باشد و رمز عبور حداقل ۱۰ کاراکتر"
    e.contains("invalid email") -> "ایمیل معتبر نیست"
    e.contains("invalid name") || e.contains("invalid title") -> "نام معتبر نیست"
    e.contains("access denied") || e.contains("permission denied") ||
      e.contains("chat permission denied") -> "اجازهٔ انجام این کار را ندارید"
    e.contains("only the owner") || e.contains("owner required") ->
      "فقط مالک می‌تواند این کار را انجام دهد"
    e.contains("owner must transfer") ->
      "مالک باید پیش از خروج، مالکیت را منتقل کند"
    e.contains("already a member") -> "قبلاً عضو این گفتگو هستید"
    e.contains("user not found") -> "کاربر پیدا نشد"
    e.contains("conversation not found") || e.contains("group or channel not found") ||
      e.contains("public conversation not found") -> "گفتگو پیدا نشد"
    e.contains("message not found") -> "پیام پیدا نشد"
    e.contains("media not found") || e.contains("file unavailable") ||
      e.contains("file expired") -> "فایل پیدا نشد یا منقضی شده است"
    e.contains("member not found") -> "عضو پیدا نشد"
    e.contains("invitation not found") -> "دعوت پیدا نشد"
    e.contains("invitations disabled") -> "دعوت در این گفتگو غیرفعال است"
    e.contains("direct messaging unavailable") || e.contains("direct chat unavailable") ->
      "گفتگوی خصوصی با این کاربر ممکن نیست"
    e.contains("cannot add yourself") -> "نمی‌توانید خودتان را اضافه کنید"
    e.contains("cannot block yourself") -> "نمی‌توانید خودتان را مسدود کنید"
    e.contains("empty message") -> "پیام خالی است"
    e.contains("deleted message") -> "این پیام حذف شده است"
    e.contains("message cannot be edited") -> "این پیام قابل ویرایش نیست"
    e.contains("only the sender") -> "فقط فرستنده می‌تواند این پیام را برای همه حذف کند"
    e.contains("image too large") -> "حجم عکس بیش از حد مجاز است"
    e.contains("invalid image") || e.contains("cannot decode avatar") ||
      e.contains("invalid avatar") -> "عکس معتبر نیست"
    e.contains("unsupported audio") -> "قالب پیام صوتی پشتیبانی نمی‌شود"
    e.contains("unsupported video") -> "قالب ویدیو پشتیبانی نمی‌شود؛ آن را به‌صورت فایل بفرستید"
    e.contains("uploads disabled") -> "بارگذاری این نوع فایل غیرفعال است"
    e.contains("rate exceeded") || e.contains("too many requests") ||
      e.contains("report limit") -> "درخواست‌ها زیاد شد؛ کمی بعد دوباره امتحان کنید"
    e.contains("server busy") || e.contains("upload queue busy") ||
      e.contains("too many connections") -> "سرور شلوغ است؛ کمی بعد دوباره امتحان کنید"
    e.contains("internal server error") -> "خطای داخلی سرور؛ کمی بعد دوباره امتحان کنید"
    e.contains("not found") -> "پیدا نشد"
    code == 401 -> "ایمیل یا رمز عبور اشتباه است"
    code == 403 -> "اجازهٔ انجام این کار را ندارید"
    code == 404 -> "پیدا نشد"
    code == 409 -> "این مقدار قبلاً استفاده شده است"
    code == 413 -> "حجم فایل بیش از حد مجاز است"
    code == 429 -> "درخواست‌ها زیاد شد؛ کمی بعد دوباره امتحان کنید"
    code >= 500 -> "خطای سرور؛ کمی بعد دوباره امتحان کنید"
    e.isNotEmpty() && e.any { it in '\u0600'..'\u06FF' } -> raw.trim()
    else -> "انجام نشد؛ دوباره امتحان کنید"
  }
}

class Api(val context: Context) {
  val store = SessionStore(context)
  val client =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(45, TimeUnit.SECONDS)
      .writeTimeout(180, TimeUnit.SECONDS)
      .dispatcher(
        Dispatcher().apply {
          maxRequests = 32
          maxRequestsPerHost = 16
        }
      )
      .followRedirects(false)
      .followSslRedirects(false)
      .build()

  // The realtime socket gets its own client/dispatcher so a large upload
  // (or many API calls) can never starve its pings and drop the connection.
  val socketClient =
    client.newBuilder()
      .dispatcher(Dispatcher())
      .pingInterval(20, TimeUnit.SECONDS)
      .readTimeout(0, TimeUnit.MILLISECONDS)
      .build()

  fun request(path: String): Request.Builder =
    Request.Builder()
      .url(store.server + "/v1" + path)
      .header("Authorization", "Bearer " + store.token)

  suspend fun call(method: String, path: String, body: JSONObject? = null): String =
    withContext(Dispatchers.IO) {
      val content =
        body?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())
          ?: if (method in listOf("POST", "PUT", "PATCH"))
            "{}".toRequestBody("application/json".toMediaType())
          else null
      client.newCall(request(path).method(method, content).build()).execute().use { r ->
        val text = r.body?.string().orEmpty()
        if (!r.isSuccessful) {
          if (r.code == 401) store.token = ""
          throw IOException(
            persianServerError(runCatching { JSONObject(text).text("error") }.getOrDefault(""), r.code)
          )
        }
        text
      }
    }

  suspend fun json(method: String, path: String, body: JSONObject? = null) =
    JSONObject(call(method, path, body))

  suspend fun list(path: String) = JSONArray(call("GET", path)).objects()

  suspend fun upload(
    uri: Uri,
    kind: String,
    purpose: String = "attachment",
    uploadId: String = java.util.UUID.randomUUID().toString(),
    onProgress: (Float) -> Unit = {},
  ): JSONObject =
    withContext(Dispatchers.IO) {
      val resolver = context.contentResolver
      var name = "upload"
      var size = -1L
      if (uri.scheme == "file") {
        val file = java.io.File(uri.path ?: "")
        name = file.name
        size = file.length()
      } else
        resolver
          .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
          ?.use { c ->
            if (c.moveToFirst()) {
              val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
              if (ni >= 0) name = c.getString(ni) ?: name
              val si = c.getColumnIndex(OpenableColumns.SIZE)
              if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
          }
      val type =
        if (uri.scheme == "file" && name.endsWith(".aac")) "audio/aac"
        else resolver.getType(uri) ?: "application/octet-stream"
      val compressed =
        if ((kind == "image" || kind == "avatar") && type.startsWith("image/") && type != "image/gif")
          compressImage(context, uri, purpose, size)
        else null
      if (compressed != null) {
        name = name.substringBeforeLast('.', name) + ".jpg"
        size = compressed.size.toLong()
      }
      val stream =
        object : RequestBody() {
          override fun contentType() =
            (if (compressed != null) "image/jpeg" else type).toMediaType()

          override fun contentLength() = size

          override fun writeTo(sink: BufferedSink) {
            if (compressed != null) {
              sink.write(compressed)
              onProgress(1f)
              return
            }
            (resolver.openInputStream(uri) ?: throw IOException("فایل خوانده نشد")).use { input ->
              val buffer = ByteArray(65536)
              var done = 0L
              var lastPercent = -1
              while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                sink.write(buffer, 0, n)
                done += n
                if (size > 0) {
                  // Only whole-percent changes reach Compose; updating state
                  // per 64KB chunk recomposes the whole screen constantly.
                  val percent = ((done * 100) / size).toInt().coerceIn(0, 100)
                  if (percent != lastPercent) {
                    lastPercent = percent
                    onProgress(percent / 100f)
                  }
                }
              }
            }
          }
        }
      val multipart =
        MultipartBody.Builder()
          .setType(MultipartBody.FORM)
          .addFormDataPart("file", name, stream)
          .build()
      val call =
        client.newCall(
          request("/media?kind=$kind&purpose=$purpose&upload_id=$uploadId").post(multipart).build()
        )
      // Cancelling the coroutine aborts the HTTP upload mid-stream; the
      // server then deletes the partial file and record.
      val job = currentCoroutineContext()[Job]
      val watcher = launch { job?.join(); if (job?.isCancelled == true) call.cancel() }
      try {
        call.execute().use { r ->
          val raw = r.body?.string().orEmpty()
          if (!r.isSuccessful)
            throw IOException(
              persianServerError(runCatching { JSONObject(raw).text("error") }.getOrDefault(""), r.code)
            )
          JSONObject(raw)
        }
      } finally {
        watcher.cancel()
      }
    }

  suspend fun download(
    media: JSONObject,
    destination: Uri,
    onProgress: (Float) -> Unit = {},
  ) =
    withContext(Dispatchers.IO) {
      val mediaId = media.optLong("id"); if (mediaId <= 0) throw IOException("فایل نامعتبر است")
      val call = client.newCall(request("/media/$mediaId").get().build())
      // Cancelling the coroutine aborts the HTTP call mid-stream.
      val job = currentCoroutineContext()[Job]
      val watcher = launch { job?.join(); if (job?.isCancelled == true) call.cancel() }
      try {
        call.execute().use { r ->
          if (!r.isSuccessful) throw IOException("فایل موجود نیست")
          val total = r.body?.contentLength()?.takeIf { it > 0 } ?: media.optLong("size")
          (context.contentResolver.openOutputStream(destination)
              ?: throw IOException("ذخیره ممکن نشد"))
            .use { out ->
              val input = r.body?.byteStream() ?: throw IOException("فایل موجود نیست")
              val buffer = ByteArray(65536)
              var done = 0L
              while (true) {
                ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                done += n
                if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
              }
              out.flush()
            }
        }
      } finally {
        watcher.cancel()
      }
    }

  /** True when the username/slug is free on the (optionally given) server. */
  suspend fun availability(kind: String, value: String, server: String? = null): Boolean =
    withContext(Dispatchers.IO) {
      val base = (server?.trim()?.trimEnd('/')?.takeIf { it.startsWith("https://") } ?: store.server)
      val req =
        Request.Builder()
          .url(base + "/v1/availability?kind=" + kind + "&value=" + value)
          .header("Authorization", "Bearer " + store.token)
          .build()
      client.newCall(req).execute().use { r ->
        if (!r.isSuccessful) throw IOException(persianServerError("", r.code))
        JSONObject(r.body?.string().orEmpty()).optBoolean("available", true)
      }
    }

  fun mediaUrl(id: Long) = store.server + "/v1/media/$id?inline=1"
}
