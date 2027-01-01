package org.baam.messenger

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import org.json.JSONObject

/** App-wide voice/music player: keeps playing after leaving the chat. */
object AudioPlayback {
  var mediaId by mutableLongStateOf(0L)
  var title by mutableStateOf("")
  var isPlaying by mutableStateOf(false)
  var position by mutableLongStateOf(0L)
  var duration by mutableLongStateOf(0L)
  private var player: ExoPlayer? = null
  private val handler = Handler(Looper.getMainLooper())
  private val ticker =
    object : Runnable {
      override fun run() {
        val p = player ?: return
        position = p.currentPosition.coerceAtLeast(0L)
        duration = p.duration.takeIf { it > 0 } ?: duration
        isPlaying = p.isPlaying
        if (p.playbackState == Player.STATE_ENDED) {
          // Finished: close the top mini-player completely and release.
          close()
          return
        }
        handler.postDelayed(this, 200)
      }
    }

  @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
  fun toggle(context: Context, vm: MessengerViewModel, media: JSONObject) {
    val id = media.optLong("id")
    if (id <= 0) return
    val existing = player
    if (existing != null && mediaId == id) {
      if (existing.isPlaying) existing.pause() else existing.play()
      isPlaying = !isPlaying
      return
    }
    handler.removeCallbacks(ticker)
    existing?.release()
    mediaId = id
    title =
      if (media.text("kind") == "music") media.text("name").ifBlank { "موسیقی" }
      else "پیام صوتی"
    position = 0L
    duration = 0L
    player =
      ExoPlayer.Builder(context.applicationContext)
        .setMediaSourceFactory(
          DefaultMediaSourceFactory(context.applicationContext)
            .setDataSourceFactory(
              OkHttpDataSource.Factory(vm.api.client)
                .setDefaultRequestProperties(
                  mapOf("Authorization" to "Bearer ${vm.api.store.token}")
                )
            )
        )
        .build()
        .apply {
          addListener(
            object : Player.Listener {
              override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED && mediaId == id) close()
              }

              override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (mediaId == id) close()
              }
            }
          )
          setMediaItem(MediaItem.fromUri(vm.api.mediaUrl(id)))
          prepare()
          playWhenReady = true
        }
    isPlaying = true
    handler.post(ticker)
  }

  fun toggleCurrent() {
    val p = player ?: return
    if (p.isPlaying) p.pause() else p.play()
    isPlaying = !isPlaying
  }

  fun seekBy(deltaMs: Long) {
    val p = player ?: return
    val target = (p.currentPosition + deltaMs).coerceAtLeast(0L)
    p.seekTo(if (duration > 0) target.coerceAtMost(duration) else target)
    position = p.currentPosition
  }

  fun seekToFraction(fraction: Float) {
    val p = player ?: return
    if (duration <= 0) return
    p.seekTo((duration * fraction.coerceIn(0f, 1f)).toLong())
    position = p.currentPosition
  }

  fun close() {
    handler.removeCallbacks(ticker)
    player?.release()
    player = null
    mediaId = 0L
    title = ""
    isPlaying = false
    position = 0L
    duration = 0L
  }
}

/** Telegram-style mini player pinned at the top of the app. */
@Composable
fun AudioMiniPlayer() {
  if (AudioPlayback.mediaId == 0L) return
  val progress =
    if (AudioPlayback.duration > 0)
      (AudioPlayback.position.toFloat() / AudioPlayback.duration).coerceIn(0f, 1f)
    else 0f
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shadowElevation = 4.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        FilledIconButton(
          onClick = { AudioPlayback.toggleCurrent() },
          colors =
            IconButtonDefaults.filledIconButtonColors(
              containerColor = SignalBlue,
              contentColor = androidx.compose.ui.graphics.Color.White,
            ),
          modifier = Modifier.size(40.dp),
        ) {
          Icon(
            painterResource(
              if (AudioPlayback.isPlaying) R.drawable.ic_stop else R.drawable.ic_play
            ),
            contentDescription = if (AudioPlayback.isPlaying) "توقف" else "پخش",
            modifier = Modifier.size(20.dp),
          )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
          Text(
            AudioPlayback.title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
              "${durationLabel(AudioPlayback.position)} / ${durationLabel(AudioPlayback.duration)}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        TextButton(onClick = { AudioPlayback.seekBy(-10_000) }) { Text("-10s") }
        TextButton(onClick = { AudioPlayback.seekBy(10_000) }) { Text("+10s") }
        IconButton(onClick = { AudioPlayback.close() }) {
          Icon(painterResource(R.drawable.ic_close), contentDescription = "بستن پلیر")
        }
      }
      CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Slider(
          value = progress,
          onValueChange = { AudioPlayback.seekToFraction(it) },
          modifier = Modifier.fillMaxWidth().height(24.dp),
        )
      }
    }
  }
}

/**
 * Subtle incoming-message tone, synthesized locally (no asset, no network).
 * A short soft sine blip with a fade envelope on the notification stream,
 * throttled so a burst of messages never becomes a burst of beeps.
 */
object ChatSound {
  private var lastPlayedAt = 0L
  private val handler = Handler(Looper.getMainLooper())

  fun playIncoming() {
    val now = android.os.SystemClock.elapsedRealtime()
    if (now - lastPlayedAt < 900L) return
    lastPlayedAt = now
    runCatching {
      val sampleRate = 44100
      val durationMs = 130
      val count = sampleRate * durationMs / 1000
      val buffer = ShortArray(count)
      for (i in 0 until count) {
        val t = i.toDouble() / sampleRate
        // Gentle two-step pitch (660 -> 880 Hz) with attack/decay envelope.
        val freq = if (i < count / 2) 660.0 else 880.0
        val envelope = kotlin.math.sin(Math.PI * i / count)
        buffer[i] =
          (kotlin.math.sin(2 * Math.PI * freq * t) * envelope * 0.22 * Short.MAX_VALUE)
            .toInt()
            .toShort()
      }
      val track =
        android.media.AudioTrack.Builder()
          .setAudioAttributes(
            android.media.AudioAttributes.Builder()
              .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
              .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
              .build()
          )
          .setAudioFormat(
            android.media.AudioFormat.Builder()
              .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
              .setSampleRate(sampleRate)
              .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
              .build()
          )
          .setBufferSizeInBytes(buffer.size * 2)
          .setTransferMode(android.media.AudioTrack.MODE_STATIC)
          .build()
      track.write(buffer, 0, buffer.size)
      track.play()
      handler.postDelayed(
        {
          runCatching {
            track.stop()
            track.release()
          }
        },
        durationMs + 120L,
      )
    }
  }
}
