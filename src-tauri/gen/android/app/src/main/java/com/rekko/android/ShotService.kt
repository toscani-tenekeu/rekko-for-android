// Rekko for Android: screenshots, as on the desktop. A short foreground service
// holds the screen capture for one frame, then saves it in Pictures/Rekko, or
// keeps it for the app to crop when an area was asked for.
package com.rekko.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.concurrent.thread

/** Shared between the plugin (UI side) and the screenshot service. */
object ShotState {
  @Volatile var consentCode: Int = 0
  @Volatile var consentData: Intent? = null
  @Volatile var area: Boolean = false
  @Volatile var name: String = "Rekko.png"
  @Volatile var busy: Boolean = false
  /** An area screenshot waiting for its area to be chosen in the app. */
  @Volatile var pending: Bitmap? = null
  @Volatile var pendingName: String = "Rekko.png"
  /** The last full screenshot saved, for the app to show once. */
  @Volatile var lastShot: Saved? = null
  @Volatile var error: String? = null
}

class ShotService : Service() {
  companion object {
    const val ACTION_SHOT = "com.rekko.android.SHOT"
    const val NOTIF_WORK = 2
    const val NOTIF_DONE = 3
    private const val CHANNEL_WORK = "shot_work"
    private const val CHANNEL_DONE = "shots"
    /** Time for the consent dialog to close and Rekko to step aside. */
    private const val DELAY_MS = 900L
    private const val TAG = "Rekko"

    fun cancelDone(ctx: Context) {
      try { ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_DONE) } catch (_: Exception) {}
    }
  }

  private val main = Handler(Looper.getMainLooper())
  private var projection: MediaProjection? = null
  private var display: VirtualDisplay? = null
  private var reader: ImageReader? = null
  private var worker: HandlerThread? = null
  @Volatile private var done = false

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_SHOT && projection == null) start() else if (projection == null) stopSelf()
    return START_NOT_STICKY
  }

  override fun onDestroy() {
    release()
    ShotState.busy = false
    super.onDestroy()
  }

  private fun start() {
    val nm = getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel(CHANNEL_WORK, getString(R.string.channel_shot_work), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
    nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, getString(R.string.channel_shots), NotificationManager.IMPORTANCE_HIGH))
    try {
      val n = NotificationCompat.Builder(this, CHANNEL_WORK)
        .setSmallIcon(R.drawable.ic_stat_rec)
        .setColor(0xFFFF4438.toInt())
        .setContentTitle(getString(R.string.notif_shooting))
        .setOngoing(true)
        .setSilent(true)
        .build()
      ServiceCompat.startForeground(this, NOTIF_WORK, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
      val data = ShotState.consentData ?: throw IllegalStateException("The screen capture consent was lost.")
      val mpm = getSystemService(MediaProjectionManager::class.java)
      val p = mpm.getMediaProjection(ShotState.consentCode, data)
        ?: throw IllegalStateException("Android refused the screen capture.")
      ShotState.consentData = null
      p.registerCallback(object : MediaProjection.Callback() {
        override fun onStop() {
          main.post { if (!done) fail("The screen capture stopped.") }
        }
      }, main)
      projection = p
      main.postDelayed({ capture() }, DELAY_MS)
    } catch (e: Exception) {
      Log.e(TAG, "shot", e)
      fail(e.message ?: "Rekko couldn't take the screenshot.")
    }
  }

  private fun screen(): Triple<Int, Int, Int> {
    val wm = getSystemService(WindowManager::class.java)
    val dpi = resources.displayMetrics.densityDpi
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val b = wm.maximumWindowMetrics.bounds
      Triple(b.width(), b.height(), dpi)
    } else {
      val m = android.util.DisplayMetrics()
      @Suppress("DEPRECATION")
      wm.defaultDisplay.getRealMetrics(m)
      Triple(m.widthPixels, m.heightPixels, dpi)
    }
  }

  private fun capture() {
    val p = projection ?: return
    try {
      val (w, h, dpi) = screen()
      val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
      val t = HandlerThread("rekko-shot").apply { start() }
      reader = r
      worker = t
      r.setOnImageAvailableListener({ ir ->
        val img = try { ir.acquireLatestImage() } catch (_: Exception) { null } ?: return@setOnImageAvailableListener
        if (done) {
          img.close()
          return@setOnImageAvailableListener
        }
        done = true
        val bmp = try { toBitmap(img, w, h) } catch (e: Exception) { null } finally { img.close() }
        main.post { if (bmp != null) finish(bmp) else fail("Rekko couldn't read the screen.") }
      }, Handler(t.looper))
      display = p.createVirtualDisplay("Rekko screenshot", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
      main.postDelayed({ if (!done) { done = true; fail("The screenshot took too long.") } }, 5000)
    } catch (e: Exception) {
      Log.e(TAG, "shot capture", e)
      fail(e.message ?: "Rekko couldn't take the screenshot.")
    }
  }

  private fun toBitmap(img: Image, w: Int, h: Int): Bitmap {
    val plane = img.planes[0]
    val pixelStride = plane.pixelStride
    val rowPadding = plane.rowStride - pixelStride * w
    val wide = Bitmap.createBitmap(w + rowPadding / pixelStride, h, Bitmap.Config.ARGB_8888)
    wide.copyPixelsFromBuffer(plane.buffer)
    if (wide.width == w) return wide
    val exact = Bitmap.createBitmap(wide, 0, 0, w, h)
    wide.recycle()
    return exact
  }

  private fun finish(bmp: Bitmap) {
    release()
    val area = ShotState.area
    val name = ShotState.name
    if (area) {
      ShotState.pending?.recycle()
      ShotState.pending = bmp
      ShotState.pendingName = name
      val open = PendingIntent.getActivity(
        this, 10,
        Intent(this, MainActivity::class.java)
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
          .putExtra(MainActivity.EXTRA_ACTION, "crop"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
      )
      notifyDone(getString(R.string.notif_shot_area), getString(R.string.notif_shot_area_text), open)
      // Back to Rekko to choose the area; Android may keep it in the background, then the notification opens it.
      try {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
      } catch (_: Exception) {
      }
      end()
    } else {
      thread(name = "rekko-shot-save") {
        try {
          val saved = Recordings.saveImage(this, name, bmp)
          ShotState.lastShot = saved
          val view = PendingIntent.getActivity(this, 11, Recordings.viewIntent(saved.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
          notifyDone(getString(R.string.notif_shot_saved), getString(R.string.notif_shot_saved_text), view)
        } catch (e: Exception) {
          Log.e(TAG, "shot save", e)
          ShotState.error = "The screenshot couldn't be saved: ${e.message}"
        } finally {
          bmp.recycle()
          main.post { end() }
        }
      }
    }
  }

  private fun notifyDone(title: String, text: String, tap: PendingIntent) {
    try {
      val n: Notification = NotificationCompat.Builder(this, CHANNEL_DONE)
        .setSmallIcon(R.drawable.ic_stat_rec)
        .setColor(0xFFFF4438.toInt())
        .setContentTitle(title)
        .setContentText(text)
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setContentIntent(tap)
        .build()
      getSystemService(NotificationManager::class.java).notify(NOTIF_DONE, n)
    } catch (_: Exception) {
    }
  }

  private fun fail(why: String) {
    ShotState.error = why
    release()
    end()
  }

  private fun release() {
    try { display?.release() } catch (_: Exception) {}
    display = null
    try { reader?.close() } catch (_: Exception) {}
    reader = null
    worker?.quitSafely()
    worker = null
    val p = projection
    projection = null
    try { p?.stop() } catch (_: Exception) {}
  }

  private fun end() {
    ShotState.busy = false
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    stopSelf()
  }
}
