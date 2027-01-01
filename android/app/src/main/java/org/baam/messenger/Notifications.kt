package org.baam.messenger

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class BaamApplication : Application(), coil.SingletonImageLoader.Factory {
  override fun newImageLoader(context: Context): coil.ImageLoader {
    // Image cache: capped disk cache; entries older than 7 days are
    // pruned on startup, and the in-app clear-cache button (which wipes
    // cacheDir) clears it too.
    val dir = java.io.File(context.cacheDir, "image_cache")
    val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
    dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
    return coil.ImageLoader.Builder(context)
      .diskCache {
        coil.disk.DiskCache.Builder().directory(dir).maxSizeBytes(256L * 1024 * 1024).build()
      }
      .memoryCache {
        coil.memory.MemoryCache.Builder(context).maxSizePercent(0.25).build()
      }
      .build()
  }

  override fun onCreate() {
    super.onCreate()
    if (Build.VERSION.SDK_INT >= 26) {
      getSystemService(NotificationManager::class.java)
        .createNotificationChannel(
          NotificationChannel("messages", "پیام‌ها", NotificationManager.IMPORTANCE_HIGH)
        )
    }
  }
}

fun notificationsEnabled(context: Context): Boolean =
  context.getSharedPreferences("ui", Context.MODE_PRIVATE).getBoolean("notifications_enabled", true)

fun setNotificationsEnabled(context: Context, enabled: Boolean) {
  context
    .getSharedPreferences("ui", Context.MODE_PRIVATE)
    .edit()
    .putBoolean("notifications_enabled", enabled)
    .apply()
  if (!enabled) NotificationManagerCompat.from(context).cancelAll()
}

fun postNotification(context: Context, id: Long) {
  if (!notificationsEnabled(context)) return
  if (
    Build.VERSION.SDK_INT >= 33 &&
      ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
  )
    return
  val intent =
    PendingIntent.getActivity(
      context,
      0,
      Intent(context, MainActivity::class.java),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
  val n =
    NotificationCompat.Builder(context, "messages")
      .setSmallIcon(R.drawable.ic_baam_notification)
      .setContentTitle("بام")
      .setContentText("پیام جدید دارید")
      .setContentIntent(intent)
      .setAutoCancel(true)
      .setOnlyAlertOnce(true)
      .setCategory(NotificationCompat.CATEGORY_MESSAGE)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .build()
  NotificationManagerCompat.from(context).notify("baam-$id", 0, n)
}

private val inboxLock = Mutex()

suspend fun syncInbox(api: Api) =
  inboxLock.withLock {
    if (api.store.token.isEmpty()) return@withLock
    repeat(10) {
      val xs = api.list("/notifications?after=${api.store.lastNotification}&limit=100")
      for (n in xs) {
        val id = n.optLong("id")
        // Never notify about our own messages (e.g. sent from web/another device).
        if (n.optLong("sender_id") == 0L || n.optLong("sender_id") != api.store.userId)
          postNotification(api.context, id)
        api.store.lastNotification = id
      }
      if (xs.size < 100) return@withLock
    }
  }

class InboxWorker(context: Context, p: WorkerParameters) : CoroutineWorker(context, p) {
  override suspend fun doWork(): Result =
    try {
      syncInbox(Api(applicationContext))
      Result.success()
    } catch (e: Exception) {
      Result.retry()
    }
}

fun scheduleInbox(context: Context) {
  WorkManager.getInstance(context)
    .enqueueUniquePeriodicWork(
      "baam-inbox",
      ExistingPeriodicWorkPolicy.KEEP,
      PeriodicWorkRequestBuilder<InboxWorker>(15, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build(),
    )
}
