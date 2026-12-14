// Rekko for Android: the foreground service that holds the screen capture
// while recording, with its notification (Pause/Resume and Stop).
package com.rekko.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread

class RecorderService : Service() {
  companion object {
    const val ACTION_PREPARE = "com.rekko.android.PREPARE"
    const val ACTION_STOP = "com.rekko.android.STOP"
    const val ACTION_PAUSE = "com.rekko.android.PAUSE"
    const val ACTION_RESUME = "com.rekko.android.RESUME"
    const val ACTION_RESTART = "com.rekko.android.RESTART"
    /** Past this, starting over is offered in the app only, where it asks first (as on the desktop). */
    const val RESTART_CONFIRM_MS = 60_000L
    private const val CHANNEL = "recording"
    private const val NOTIFICATION_ID = 1
    private const val TAG = "Rekko"

    @Volatile var instance: RecorderService? = null
      private set
  }

  private val main = Handler(Looper.getMainLooper())
  private var projection: MediaProjection? = null
  private var display: VirtualDisplay? = null
  @Volatile private var restarting = false
  private val refresh = Runnable { refreshNotification() }
  private var encoder: ScreenEncoder? = null
  private var output: Recordings.Output? = null
  private var stopping: CompletableFuture<Saved?>? = null

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    instance = this
    RecorderState.attach(this)
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(
      NotificationChannel(CHANNEL, getString(R.string.channel_recording), NotificationManager.IMPORTANCE_LOW).apply {
        setShowBadge(false)
      }
    )
  }

  override fun onDestroy() {
    instance = null
    releaseCapture()
    super.onDestroy()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    when (intent?.action) {
      ACTION_PREPARE -> prepare()
      ACTION_STOP -> stopAndSave()
      ACTION_PAUSE -> pause()
      ACTION_RESUME -> resume()
      ACTION_RESTART -> if (RecorderState.elapsedMs() < RESTART_CONFIRM_MS) restartNow()
      else -> if (!RecorderState.isActive() && RecorderState.phase != Phase.READY) shutdown()
    }
    return START_NOT_STICKY
  }

  // ---------- phases ----------

  private fun prepare() {
    val plan = RecorderState.plan
    val data = RecorderState.consentData
    val ready = RecorderState.prepared
    val capture = plan != null && RecorderState.needsCapture(plan)
    if (plan == null || (capture && data == null)) {
      ready?.complete("The screen capture consent was lost. Try again.")
      shutdown()
      return
    }
    try {
      var types = if (capture) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
      if (plan.mic || plan.deviceAudio) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
      RecorderState.setPhase(Phase.READY)
      ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), types)
      if (!capture || data == null) {
        // Microphone only: no screen capture to hold.
        ready?.complete(null)
        return
      }
      val mpm = getSystemService(MediaProjectionManager::class.java)
      val p = mpm.getMediaProjection(RecorderState.consentCode, data)
        ?: throw IllegalStateException("Android refused the screen capture.")
      // A consent works only once.
      RecorderState.consentData = null
      p.registerCallback(object : MediaProjection.Callback() {
        override fun onStop() {
          main.post { onCaptureEnded() }
        }
      }, main)
      projection = p
      ready?.complete(null)
    } catch (e: Exception) {
      Log.e(TAG, "prepare", e)
      ready?.complete("Rekko couldn't start the screen capture: ${e.message}")
      shutdown()
    }
  }

  /** Starts writing the video. Returns null, or why it couldn't start. */
  fun begin(): String? {
    val plan = RecorderState.plan ?: return "Nothing to record."
    val p = projection
    if (p == null && RecorderState.needsCapture(plan)) return "The screen capture isn't ready. Try again."
    var out: Recordings.Output? = null
    return try {
      out = Recordings.create(this, plan.fileName, audioOnly = !plan.video)
      val enc = ScreenEncoder(this, p, plan, out.pfd.fileDescriptor, display) { err ->
        Log.e(TAG, "encoder", err)
        main.post {
          if (!restarting && (RecorderState.phase == Phase.RECORDING || RecorderState.phase == Phase.PAUSED)) {
            RecorderState.lastError = "Recording stopped: ${err.message ?: "the encoder failed"}."
            stopAndSave()
          }
        }
      }
      enc.start()
      display = enc.virtualDisplay
      encoder = enc
      output = out
      RecorderState.setPhase(Phase.RECORDING)
      refreshNotification()
      null
    } catch (e: Exception) {
      Log.e(TAG, "begin", e)
      out?.let { Recordings.discard(this, it) }
      main.post { shutdown() }
      "Rekko couldn't start recording: ${e.message}"
    }
  }

  fun pause() {
    if (RecorderState.phase != Phase.RECORDING) return
    encoder?.pause()
    RecorderState.setPhase(Phase.PAUSED)
    refreshNotification()
  }

  fun resume() {
    if (RecorderState.phase != Phase.PAUSED) return
    encoder?.resume()
    RecorderState.setPhase(Phase.RECORDING)
    refreshNotification()
  }

  /**
   * Throws the take away and keeps the screen capture, ready for a new take
   * (the app counts down again and calls begin). Returns null, or why not.
   */
  @Synchronized
  fun discard(): String? {
    if (stopping != null) return "Rekko is saving the recording."
    if (RecorderState.phase != Phase.RECORDING && RecorderState.phase != Phase.PAUSED) return "Nothing is recording."
    val enc = encoder ?: return "Nothing is recording."
    val out = output
    restarting = true
    try {
      try {
        enc.stop()
      } catch (e: Exception) {
        Log.w(TAG, "discard", e)
      }
      out?.let { Recordings.discard(this, it) }
      encoder = null
      output = null
      RecorderState.plan?.let { it.fileName = newFileName() }
      RecorderState.setPhase(Phase.READY)
      refreshNotification()
    } finally {
      restarting = false
    }
    return null
  }

  /** From the notification: throws the take away and starts a new one at once. */
  private fun restartNow() {
    thread(name = "rekko-restart") {
      if (discard() == null) {
        begin()?.let { RecorderState.lastError = it }
      }
    }
  }

  /** A fresh name for the next take, with the same extension as the plan's. */
  private fun newFileName(): String {
    val ext = RecorderState.plan?.fileName?.substringAfterLast('.', "mp4") ?: "mp4"
    return "Rekko ${SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.ROOT).format(Date())}.$ext"
  }

  /** Before recording began (during the countdown): let the capture go. */
  fun cancel() {
    if (RecorderState.phase == Phase.READY || RecorderState.phase == Phase.PREPARING) {
      RecorderState.setPhase(Phase.IDLE)
      main.post { shutdown() }
    }
  }

  /** Stops, finishes the file and publishes it in the media library. */
  @Synchronized
  fun stopAndSave(): CompletableFuture<Saved?> {
    stopping?.let { return it }
    val done = CompletableFuture<Saved?>()
    val enc = encoder
    val out = output
    if (enc == null || out == null) {
      if (RecorderState.phase == Phase.READY) cancel()
      done.complete(null)
      return done
    }
    stopping = done
    RecorderState.setPhase(Phase.STOPPING)
    refreshNotification()
    thread(name = "rekko-save") {
      var saved: Saved? = null
      try {
        val durationUs = enc.stop()
        saved = if (durationUs > 0) Recordings.publish(this, out, durationUs / 1000) else {
          Recordings.discard(this, out)
          RecorderState.lastError = RecorderState.lastError ?: "Nothing was recorded."
          null
        }
      } catch (e: Exception) {
        Log.e(TAG, "save", e)
        Recordings.discard(this, out)
        RecorderState.lastError = "The recording couldn't be saved: ${e.message}"
      }
      if (saved != null) RecorderState.lastSaved = saved
      encoder = null
      output = null
      RecorderState.setPhase(Phase.IDLE)
      stopping = null
      done.complete(saved)
      main.post { shutdown() }
    }
    return done
  }

  /** Android ended the capture (the user stopped it from the status bar, ...). */
  private fun onCaptureEnded() {
    projection = null
    when (RecorderState.phase) {
      Phase.RECORDING, Phase.PAUSED -> stopAndSave()
      Phase.READY, Phase.PREPARING -> {
        RecorderState.setPhase(Phase.IDLE)
        shutdown()
      }
      else -> {}
    }
  }

  private fun releaseCapture() {
    try {
      display?.release()
    } catch (_: Exception) {
    }
    display = null
    try {
      projection?.stop()
    } catch (_: Exception) {
    }
    projection = null
  }

  private fun shutdown() {
    if (RecorderState.phase == Phase.STOPPING) return
    releaseCapture()
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  // ---------- notification ----------

  private fun refreshNotification() {
    main.post {
      main.removeCallbacks(refresh)
      if (RecorderState.phase == Phase.IDLE) return@post
      getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
      // Take "Start over" off the notification once the take is long enough to ask first.
      val left = RESTART_CONFIRM_MS - RecorderState.elapsedMs()
      if (RecorderState.phase == Phase.RECORDING && left > 0) main.postDelayed(refresh, left + 200)
    }
  }

  private fun action(action: String, request: Int) = PendingIntent.getService(
    this, request, Intent(this, RecorderService::class.java).setAction(action),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
  )

  private fun notification(): Notification {
    val open = PendingIntent.getActivity(
      this, 0,
      Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    val b = NotificationCompat.Builder(this, CHANNEL)
      .setSmallIcon(R.drawable.ic_stat_rec)
      .setColor(0xFFFF4438.toInt())
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setSilent(true)
      .setContentIntent(open)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
    val stop = NotificationCompat.Action.Builder(R.drawable.ic_stop, getString(R.string.action_stop), action(ACTION_STOP, 1)).build()
    val restart = NotificationCompat.Action.Builder(R.drawable.ic_restart, getString(R.string.action_restart), action(ACTION_RESTART, 4)).build()
    val canRestart = RecorderState.elapsedMs() < RESTART_CONFIRM_MS
    when (RecorderState.phase) {
      Phase.RECORDING -> {
        b.setContentTitle(getString(R.string.notif_recording))
          .setUsesChronometer(true)
          .setShowWhen(true)
          .setWhen(System.currentTimeMillis() - RecorderState.elapsedMs())
          .addAction(NotificationCompat.Action.Builder(R.drawable.ic_pause, getString(R.string.action_pause), action(ACTION_PAUSE, 2)).build())
        if (canRestart) b.addAction(restart)
        b.addAction(stop)
      }
      Phase.PAUSED -> {
        b.setContentTitle(getString(R.string.notif_paused))
          .setContentText(formatTime(RecorderState.elapsedMs()))
          .setShowWhen(false)
          .addAction(NotificationCompat.Action.Builder(R.drawable.ic_play, getString(R.string.action_resume), action(ACTION_RESUME, 3)).build())
        if (canRestart) b.addAction(restart)
        b.addAction(stop)
      }
      Phase.STOPPING -> b.setContentTitle(getString(R.string.notif_saving)).setShowWhen(false)
      else -> b.setContentTitle(getString(R.string.notif_ready)).setShowWhen(false)
    }
    return b.build()
  }

  private fun formatTime(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
  }
}
