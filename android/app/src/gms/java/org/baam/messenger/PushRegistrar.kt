package org.baam.messenger

import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

suspend fun registerPush(api: Api) {
  if (
    BuildConfig.FIREBASE_APP_ID.isBlank() ||
      BuildConfig.FIREBASE_API_KEY.isBlank() ||
      BuildConfig.FIREBASE_PROJECT_ID.isBlank()
  )
    return
  if (
    GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(api.context) !=
      ConnectionResult.SUCCESS
  )
    return
  if (FirebaseApp.getApps(api.context).isEmpty())
    FirebaseApp.initializeApp(
      api.context,
      FirebaseOptions.Builder()
        .setApplicationId(BuildConfig.FIREBASE_APP_ID)
        .setApiKey(BuildConfig.FIREBASE_API_KEY)
        .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
        .build(),
    )
  val token =
    suspendCancellableCoroutine<String> { c ->
      FirebaseMessaging.getInstance()
        .token
        .addOnSuccessListener { if (c.isActive) c.resume(it) }
        .addOnFailureListener { if (c.isActive) c.resumeWithException(it) }
    }
  api.call("PUT", "/devices/${api.store.device}", obj("token" to token))
}

class BaamMessagingService : FirebaseMessagingService() {
  override fun onMessageReceived(message: RemoteMessage) {
    val api = Api(this)
    if (api.store.token.isEmpty()) return
    // Never notify about our own messages (e.g. sent from web/another device,
    // or a push left over from an account previously signed in on this phone).
    val sender = message.data["sender_id"]?.toLongOrNull() ?: 0L
    if (sender != 0L && sender == api.store.userId) return
    val id = message.data["notification_id"]?.toLongOrNull() ?: System.currentTimeMillis()
    postNotification(this, id)
  }

  override fun onNewToken(token: String) {
    val api = Api(this)
    if (api.store.token.isNotEmpty())
      CoroutineScope(Dispatchers.IO).launch {
        runCatching { api.call("PUT", "/devices/${api.store.device}", obj("token" to token)) }
      }
  }
}
