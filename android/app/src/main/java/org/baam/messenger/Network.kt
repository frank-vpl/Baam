package org.baam.messenger

import android.content.Context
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
    get() = (prefs.getString("server", BuildConfig.DEFAULT_SERVER) ?: BuildConfig.DEFAULT_SERVER).trimEnd('/')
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

class Api(val context: Context) {
  val store = SessionStore(context)
  val client =
    OkHttpClient.Builder()
      .connectTimeout(15, TimeUnit.SECONDS)
      .readTimeout(45, TimeUnit.SECONDS)
      .writeTimeout(180, TimeUnit.SECONDS)
      .pingInterval(30, TimeUnit.SECONDS)
      .followRedirects(false)
      .followSslRedirects(false)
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
            runCatching { JSONObject(text).text("error") }.getOrDefault("خطای ارتباط: ${r.code}")
          )
        }
        text
      }
    }

  suspend fun json(method: String, path: String, body: JSONObject? = null) =
    JSONObject(call(method, path, body))

  suspend fun list(path: String) = JSONArray(call("GET", path)).objects()

  suspend fun upload(uri: Uri, kind: String, purpose: String = "attachment"): JSONObject =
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
      val stream =
        object : RequestBody() {
          override fun contentType() = type.toMediaType()

          override fun contentLength() = size

          override fun writeTo(sink: BufferedSink) {
            (resolver.openInputStream(uri) ?: throw IOException("فایل خوانده نشد")).use { input ->
              val buffer = ByteArray(65536)
              while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                sink.write(buffer, 0, n)
              }
            }
          }
        }
      val multipart =
        MultipartBody.Builder()
          .setType(MultipartBody.FORM)
          .addFormDataPart("file", name, stream)
          .build()
      client
        .newCall(request("/media?kind=$kind&purpose=$purpose").post(multipart).build())
        .execute()
        .use { r ->
          val raw = r.body?.string().orEmpty()
          if (!r.isSuccessful)
            throw IOException(
              runCatching { JSONObject(raw).text("error") }.getOrDefault("بارگذاری انجام نشد")
            )
          JSONObject(raw)
        }
    }

  suspend fun download(media: JSONObject, destination: Uri) =
    withContext(Dispatchers.IO) {
      val mediaId = media.optLong("id"); if (mediaId <= 0) throw IOException("فایل نامعتبر است")
      client.newCall(request("/media/$mediaId").get().build()).execute().use { r ->
        if (!r.isSuccessful) throw IOException("فایل موجود نیست")
        (context.contentResolver.openOutputStream(destination) ?: throw IOException("ذخیره ممکن نشد")).use { out ->
          r.body?.byteStream()?.use { it.copyTo(out, 65536) } ?: throw IOException("فایل موجود نیست")
        }
      }
    }

  fun mediaUrl(id: Long) = store.server + "/v1/media/$id?inline=1"
}
