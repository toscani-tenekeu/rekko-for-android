// Rekko for Android: shared state between the plugin (UI side), the
// recording service, the notification and the quick settings tile.
// All of them live in the app's one process.
package com.rekko.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.service.quicksettings.TileService
import app.tauri.annotation.InvokeArg
import java.util.concurrent.CompletableFuture

/** What Rust decided for this recording (see rekko-core's `Plan`). */
@InvokeArg
class Plan {
  var fileName: String = "Rekko.mp4"
  /** "mp4", "webm" or "ogg". */
  var container: String = "mp4"
  /** "audio/mp4a-latm" (AAC) or "audio/opus". */
  var audioMime: String = "audio/mp4a-latm"
  /** false: sound only, no screen capture. */
  var video: Boolean = true
  var width: Int = 0
  var height: Int = 0
  var densityDpi: Int = 1
  var fps: Int = 30
  var videoBitrate: Int = 8_000_000
  var mime: String = "video/avc"
  var mic: Boolean = false
  var deviceAudio: Boolean = false
  var micEnhance: Boolean = true
  var sampleRate: Int = 48_000
  var audioBitrate: Int = 128_000
  var hideOnStart: Boolean = true
}

/** A finished recording in the media library. */
data class Saved(val id: Long, val name: String, val durationMs: Long, val size: Long)

enum class Phase { IDLE, PREPARING, READY, RECORDING, PAUSED, STOPPING }

object RecorderState {
  @Volatile var phase: Phase = Phase.IDLE
    private set

  @Volatile var plan: Plan? = null
  @Volatile var consentCode: Int = 0
  @Volatile var consentData: Intent? = null

  /** Completed by the service once the capture is ready: null, or why it failed. */
  @Volatile var prepared: CompletableFuture<String?>? = null

  /** Elapsed-time clock of the take, without its pauses. */
  @Volatile private var startedAt = 0L
  @Volatile private var pausedAt = 0L
  @Volatile private var pausedTotal = 0L

  @Volatile var lastSaved: Saved? = null
  /** A problem to show once in the app (a recording that couldn't be saved, ...). */
  @Volatile var lastError: String? = null
  /** "record" when the quick settings tile opened the app to start recording. */
  @Volatile var launchAction: String? = null
  /** Latest sound peaks (0 to 1), or -1 when that source isn't recorded. */
  @Volatile var micLevel: Float = -1f
  @Volatile var deviceLevel: Float = -1f

  /** The microphone was refused, so this take has no sound. */
  @Volatile var audioDenied: Boolean = false

  @Volatile private var appContext: Context? = null

  fun attach(ctx: Context) {
    appContext = ctx.applicationContext
  }

  fun setPhase(p: Phase) {
    phase = p
    when (p) {
      Phase.RECORDING -> if (startedAt == 0L) {
        startedAt = SystemClock.elapsedRealtime()
        pausedTotal = 0L
      } else if (pausedAt != 0L) {
        pausedTotal += SystemClock.elapsedRealtime() - pausedAt
        pausedAt = 0L
      }
      Phase.PAUSED -> if (pausedAt == 0L) pausedAt = SystemClock.elapsedRealtime()
      Phase.IDLE, Phase.PREPARING, Phase.READY -> {
        startedAt = 0L
        pausedAt = 0L
        pausedTotal = 0L
      }
      Phase.STOPPING -> {}
    }
    appContext?.let { ctx ->
      try {
        TileService.requestListeningState(ctx, ComponentName(ctx, RecordTileService::class.java))
      } catch (_: Exception) {
      }
    }
  }

  /** Recorded time so far, pauses left out. */
  fun elapsedMs(): Long {
    if (startedAt == 0L) return 0L
    val end = if (pausedAt != 0L) pausedAt else SystemClock.elapsedRealtime()
    return (end - startedAt - pausedTotal).coerceAtLeast(0L)
  }

  /** Phone sound and the screen need the screen capture consent; the microphone alone doesn't. */
  fun needsCapture(plan: Plan) = plan.video || plan.deviceAudio

  fun isActive() = phase == Phase.RECORDING || phase == Phase.PAUSED || phase == Phase.STOPPING
}
