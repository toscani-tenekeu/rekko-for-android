// Rekko for Android: the Kotlin side of the Rust commands. It does only what
// needs Android: permissions, the screen capture consent, the recording
// service, the media library and sharing.
package com.rekko.android

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.media.MediaCodecList
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.core.content.ContextCompat
import app.tauri.PermissionState
import app.tauri.annotation.ActivityCallback
import app.tauri.annotation.Command
import app.tauri.annotation.InvokeArg
import app.tauri.annotation.Permission
import app.tauri.annotation.PermissionCallback
import app.tauri.annotation.TauriPlugin
import app.tauri.plugin.Invoke
import app.tauri.plugin.JSObject
import app.tauri.plugin.Plugin
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@InvokeArg
class IdArgs {
  var id: Long = 0
}

@InvokeArg
class IdsArgs {
  var ids: LongArray = LongArray(0)
}

@InvokeArg
class ShotArgs {
  var area: Boolean = false
  var name: String = "Rekko.png"
}

@InvokeArg
class CropArgs {
  var x: Double = 0.0
  var y: Double = 0.0
  var w: Double = 1.0
  var h: Double = 1.0
}

@TauriPlugin(
  permissions = [
    Permission(strings = [Manifest.permission.RECORD_AUDIO], alias = "microphone"),
    Permission(strings = [Manifest.permission.POST_NOTIFICATIONS], alias = "notifications"),
  ]
)
class RecorderPlugin(private val activity: Activity) : Plugin(activity) {
  private val main = Handler(Looper.getMainLooper())
  private var pending: Plan? = null
  private var askedNotifications = false
  private var deleteCount = 0
  @Volatile private var updateUrl: String? = null

  init {
    RecorderState.attach(activity)
  }

  /** Runs `work` off the UI thread and answers with its result or its error. */
  private fun background(invoke: Invoke, work: () -> JSObject) {
    thread(name = "rekko-cmd") {
      try {
        invoke.resolve(work())
      } catch (e: Exception) {
        Log.w(TAG, "${invoke.command}: $e")
        invoke.reject(e.message ?: e.toString())
      }
    }
  }

  @Command
  fun deviceInfo(invoke: Invoke) {
    val (w, h) = screenSize()
    val hevc = try {
      MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
        info.isEncoder && info.isHardwareAccelerated &&
          info.supportedTypes.any { it.equals("video/hevc", ignoreCase = true) }
      }
    } catch (_: Exception) {
      false
    }
    invoke.resolve(
      JSObject()
        .put("width", w)
        .put("height", h)
        .put("densityDpi", activity.resources.displayMetrics.densityDpi)
        .put("sdk", Build.VERSION.SDK_INT)
        .put("hevc", hevc)
        .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
    )
  }

  /** The whole screen in pixels, as it's turned right now. */
  private fun screenSize(): Pair<Int, Int> {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      val b = activity.windowManager.maximumWindowMetrics.bounds
      Pair(b.width(), b.height())
    } else {
      val m = android.util.DisplayMetrics()
      @Suppress("DEPRECATION")
      activity.windowManager.defaultDisplay.getRealMetrics(m)
      Pair(m.widthPixels, m.heightPixels)
    }
  }

  // ---------- starting: microphone, notifications, consent, service ----------

  @Command
  fun prepare(invoke: Invoke) {
    if (RecorderState.phase != Phase.IDLE) {
      invoke.reject("Rekko is already recording.")
      return
    }
    val plan = invoke.parseArgs(Plan::class.java)
    pending = plan
    RecorderState.audioDenied = false
    RecorderState.setPhase(Phase.PREPARING)
    if ((plan.mic || plan.deviceAudio) && getPermissionState("microphone") != PermissionState.GRANTED) {
      requestPermissionForAlias("microphone", invoke, "afterMicrophone")
    } else {
      askNotifications(invoke)
    }
  }

  @PermissionCallback
  fun afterMicrophone(invoke: Invoke) {
    if (getPermissionState("microphone") != PermissionState.GRANTED) {
      if (pending?.video == false) {
        RecorderState.setPhase(Phase.IDLE)
        invoke.reject("Recording sound needs the microphone permission. Allow it in Android's settings for Rekko.")
        return
      }
      // Record the screen anyway, without sound, and say so in the app.
      pending?.let {
        it.mic = false
        it.deviceAudio = false
      }
      RecorderState.audioDenied = true
    }
    askNotifications(invoke)
  }

  private fun askNotifications(invoke: Invoke) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedNotifications &&
      getPermissionState("notifications") != PermissionState.GRANTED
    ) {
      // Asked once per app run: the Stop button lives in the notification.
      askedNotifications = true
      requestPermissionForAlias("notifications", invoke, "afterNotifications")
    } else {
      askConsent(invoke)
    }
  }

  @PermissionCallback
  fun afterNotifications(invoke: Invoke) {
    askConsent(invoke)
  }

  private fun askConsent(invoke: Invoke) {
    val plan = pending
    if (plan != null && !RecorderState.needsCapture(plan)) {
      // Microphone only: no screen capture to allow.
      startService(invoke, 0, null)
      return
    }
    val mpm = activity.getSystemService(MediaProjectionManager::class.java)
    startActivityForResult(invoke, mpm.createScreenCaptureIntent(), "afterConsent")
  }

  @ActivityCallback
  fun afterConsent(invoke: Invoke, result: ActivityResult) {
    val data = result.data
    if (result.resultCode != Activity.RESULT_OK || data == null) {
      RecorderState.setPhase(Phase.IDLE)
      invoke.reject("Screen recording wasn't allowed.", "denied")
      return
    }
    startService(invoke, result.resultCode, data)
  }

  private fun startService(invoke: Invoke, code: Int, data: Intent?) {
    val ready = CompletableFuture<String?>()
    RecorderState.plan = pending
    RecorderState.consentCode = code
    RecorderState.consentData = data
    RecorderState.prepared = ready
    try {
      ContextCompat.startForegroundService(
        activity,
        Intent(activity, RecorderService::class.java).setAction(RecorderService.ACTION_PREPARE)
      )
    } catch (e: Exception) {
      RecorderState.setPhase(Phase.IDLE)
      invoke.reject("Rekko couldn't start recording: ${e.message}")
      return
    }
    thread(name = "rekko-prepare") {
      val err = try {
        ready.get(10, TimeUnit.SECONDS)
      } catch (e: Exception) {
        "Rekko couldn't start the screen capture."
      }
      if (err == null) {
        invoke.resolve(JSObject().put("audioDenied", RecorderState.audioDenied))
      } else {
        RecorderService.instance?.cancel()
        RecorderState.setPhase(Phase.IDLE)
        invoke.reject(err)
      }
    }
  }

  /** After the countdown: hide Rekko if asked, then start writing the video. */
  @Command
  fun begin(invoke: Invoke) {
    val service = RecorderService.instance
    if (service == null || RecorderState.phase != Phase.READY) {
      invoke.reject("The screen capture isn't ready. Try again.")
      return
    }
    // Sound only has no picture to keep Rekko out of, so Rekko stays open.
    val hide = RecorderState.plan?.let { it.hideOnStart && it.video } == true
    main.post {
      if (hide) activity.moveTaskToBack(true)
      // Let the home screen come up first, so Rekko isn't in the first frames.
      main.postDelayed({
        thread(name = "rekko-begin") {
          val err = service.begin()
          if (err == null) invoke.resolve(status()) else invoke.reject(err)
        }
      }, if (hide) 450L else 0L)
    }
  }

  /** Throws the take away; the capture stays ready, so the app counts down and calls begin. */
  @Command
  fun restart(invoke: Invoke) {
    val service = RecorderService.instance
    if (service == null) {
      invoke.reject("Nothing is recording.")
      return
    }
    thread(name = "rekko-discard") {
      val err = service.discard()
      if (err == null) invoke.resolve(status()) else invoke.reject(err)
    }
  }

  @Command
  fun cancel(invoke: Invoke) {
    RecorderService.instance?.cancel()
    if (!RecorderState.isActive()) RecorderState.setPhase(Phase.IDLE)
    invoke.resolve(status())
  }

  @Command
  fun pause(invoke: Invoke) {
    RecorderService.instance?.pause()
    invoke.resolve(status())
  }

  @Command
  fun resume(invoke: Invoke) {
    RecorderService.instance?.resume()
    invoke.resolve(status())
  }

  @Command
  fun stop(invoke: Invoke) {
    val service = RecorderService.instance
    if (service == null || !RecorderState.isActive()) {
      invoke.reject("Rekko isn't recording.")
      return
    }
    val done = service.stopAndSave()
    thread(name = "rekko-stop") {
      try {
        val saved = done.get(30, TimeUnit.SECONDS)
        if (saved != null) invoke.resolve(savedJson(saved))
        else invoke.reject(RecorderState.lastError ?: "The recording couldn't be saved.")
      } catch (e: Exception) {
        invoke.reject("Saving the recording took too long.")
      }
    }
  }

  @Command
  fun status(invoke: Invoke) {
    invoke.resolve(status())
  }

  private fun status(): JSObject {
    val o = JSObject()
      .put("phase", RecorderState.phase.name.lowercase())
      .put("elapsedMs", RecorderState.elapsedMs())
      .put("audioDenied", RecorderState.audioDenied)
    RecorderState.lastSaved?.let { o.put("lastSaved", savedJson(it)) }
    RecorderState.lastError?.let {
      o.put("error", it)
      RecorderState.lastError = null
    }
    RecorderState.launchAction?.let {
      o.put("launchAction", it)
      RecorderState.launchAction = null
    }
    o.put("crop", ShotState.pending != null)
    o.put("shooting", ShotState.busy)
    ShotState.lastShot?.let {
      o.put("lastShot", savedJson(it))
      ShotState.lastShot = null
    }
    ShotState.error?.let {
      o.put("error", it)
      ShotState.error = null
    }
    return o
  }

  private fun savedJson(s: Saved) = JSObject()
    .put("id", s.id)
    .put("name", s.name)
    .put("durationMs", s.durationMs)
    .put("size", s.size)

  // ---------- screenshots ----------

  @Command
  fun screenshot(invoke: Invoke) {
    if (RecorderState.phase != Phase.IDLE) {
      invoke.reject("Stop the recording first, then take the screenshot.")
      return
    }
    if (ShotState.busy) {
      invoke.reject("A screenshot is already being taken.")
      return
    }
    val args = invoke.parseArgs(ShotArgs::class.java)
    ShotState.area = args.area
    ShotState.name = args.name
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedNotifications &&
      getPermissionState("notifications") != PermissionState.GRANTED
    ) {
      askedNotifications = true
      requestPermissionForAlias("notifications", invoke, "afterShotNotifications")
    } else {
      askShotConsent(invoke)
    }
  }

  @PermissionCallback
  fun afterShotNotifications(invoke: Invoke) {
    askShotConsent(invoke)
  }

  private fun askShotConsent(invoke: Invoke) {
    val mpm = activity.getSystemService(MediaProjectionManager::class.java)
    startActivityForResult(invoke, mpm.createScreenCaptureIntent(), "afterShotConsent")
  }

  @ActivityCallback
  fun afterShotConsent(invoke: Invoke, result: ActivityResult) {
    val data = result.data
    if (result.resultCode != Activity.RESULT_OK || data == null) {
      invoke.reject("Screenshot wasn't allowed.", "denied")
      return
    }
    ShotState.consentCode = result.resultCode
    ShotState.consentData = data
    ShotState.busy = true
    try {
      ContextCompat.startForegroundService(activity, Intent(activity, ShotService::class.java).setAction(ShotService.ACTION_SHOT))
    } catch (e: Exception) {
      ShotState.busy = false
      ShotState.consentData = null
      invoke.reject("Rekko couldn't take the screenshot: ${e.message}")
      return
    }
    // Step aside, so the screenshot shows what's behind Rekko.
    main.post { activity.moveTaskToBack(true) }
    invoke.resolve(JSObject())
  }

  /** The screenshot waiting for its area, as a smaller JPEG for the app to show. */
  @Command
  fun cropPreview(invoke: Invoke) = background(invoke) {
    val bmp = ShotState.pending ?: throw IllegalStateException("No screenshot is waiting.")
    val scale = minOf(1f, 1280f / maxOf(bmp.width, bmp.height))
    val small = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
    val buf = java.io.ByteArrayOutputStream()
    small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, buf)
    if (small !== bmp) small.recycle()
    JSObject()
      .put("url", "data:image/jpeg;base64," + android.util.Base64.encodeToString(buf.toByteArray(), android.util.Base64.NO_WRAP))
      .put("width", bmp.width)
      .put("height", bmp.height)
  }

  @Command
  fun cropSave(invoke: Invoke) {
    val a = invoke.parseArgs(CropArgs::class.java)
    background(invoke) {
      val bmp = ShotState.pending ?: throw IllegalStateException("No screenshot is waiting.")
      val x = (a.x * bmp.width).toInt().coerceIn(0, bmp.width - 1)
      val y = (a.y * bmp.height).toInt().coerceIn(0, bmp.height - 1)
      val w = (a.w * bmp.width).toInt().coerceIn(1, bmp.width - x)
      val h = (a.h * bmp.height).toInt().coerceIn(1, bmp.height - y)
      val part = android.graphics.Bitmap.createBitmap(bmp, x, y, w, h)
      val saved = try {
        Recordings.saveImage(activity, ShotState.pendingName, part)
      } finally {
        if (part !== bmp) part.recycle()
      }
      ShotState.pending = null
      bmp.recycle()
      ShotService.cancelDone(activity)
      savedJson(saved)
    }
  }

  @Command
  fun cropDiscard(invoke: Invoke) {
    ShotState.pending?.recycle()
    ShotState.pending = null
    ShotService.cancelDone(activity)
    invoke.resolve(JSObject())
  }

  // ---------- recordings ----------

  @Command
  fun list(invoke: Invoke) = background(invoke) {
    JSObject().put("items", Recordings.list(activity))
  }

  @Command
  fun thumbnail(invoke: Invoke) {
    val args = invoke.parseArgs(IdArgs::class.java)
    background(invoke) { JSObject().put("url", Recordings.thumbnail(activity, args.id)) }
  }

  /** The live sound levels, asked several times a second while recording. */
  @Command
  fun levels(invoke: Invoke) {
    invoke.resolve(
      JSObject()
        .put("mic", RecorderState.micLevel.toDouble())
        .put("device", RecorderState.deviceLevel.toDouble())
    )
  }

  /** Asks GitHub for Rekko's newest release: `{ tag, page, apk }`. */
  @Command
  fun checkUpdate(invoke: Invoke) = background(invoke) {
    val conn = java.net.URL(LATEST_URL).openConnection() as java.net.HttpURLConnection
    try {
      conn.connectTimeout = 8000
      conn.readTimeout = 8000
      conn.setRequestProperty("Accept", "application/vnd.github+json")
      conn.setRequestProperty("User-Agent", "Rekko-Android")
      if (conn.responseCode != 200) throw IllegalStateException("GitHub answered ${conn.responseCode}.")
      val json = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
      val page = json.optString("html_url")
      var apk = ""
      val assets = json.optJSONArray("assets")
      if (assets != null) {
        for (i in 0 until assets.length()) {
          val u = assets.getJSONObject(i).optString("browser_download_url")
          if (u.endsWith(".apk")) apk = u
        }
      }
      // Only Rekko's own releases on GitHub are ever opened.
      updateUrl = listOf(apk, page).firstOrNull { it.startsWith(RELEASES_PREFIX) }
      JSObject().put("tag", json.optString("tag_name")).put("available", updateUrl != null)
    } finally {
      conn.disconnect()
    }
  }

  /** Opens the download of the release found by checkUpdate. */
  @Command
  fun openUpdate(invoke: Invoke) {
    val url = updateUrl
    if (url == null) {
      invoke.reject("Check for updates first.")
      return
    }
    main.post {
      try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        invoke.resolve(JSObject())
      } catch (e: Exception) {
        invoke.reject("No browser on this phone can open the download.")
      }
    }
  }

  /** Opens Rekko's source code on GitHub (a fixed address) in the browser. */
  @Command
  fun openSource(invoke: Invoke) {
    main.post {
      try {
        activity.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(SOURCE_URL)))
        invoke.resolve(JSObject())
      } catch (e: Exception) {
        invoke.reject("No browser on this phone can open the link.")
      }
    }
  }

  @Command
  fun open(invoke: Invoke) {
    val args = invoke.parseArgs(IdArgs::class.java)
    main.post {
      try {
        activity.startActivity(Recordings.viewIntent(args.id))
        invoke.resolve(JSObject())
      } catch (e: Exception) {
        invoke.reject("No app on this phone can play the video.")
      }
    }
  }

  @Command
  fun share(invoke: Invoke) {
    val args = invoke.parseArgs(IdsArgs::class.java)
    main.post {
      try {
        activity.startActivity(Recordings.shareIntent(args.ids))
        invoke.resolve(JSObject())
      } catch (e: Exception) {
        invoke.reject("Couldn't open the share sheet: ${e.message}")
      }
    }
  }

  @Command
  fun delete(invoke: Invoke) {
    val args = invoke.parseArgs(IdsArgs::class.java)
    thread(name = "rekko-delete") {
      try {
        val (deleted, needConsent) = Recordings.delete(activity, args.ids)
        if (needConsent.isEmpty()) {
          invoke.resolve(JSObject().put("deleted", deleted))
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          // Files from an earlier install of Rekko: Android asks the user first.
          deleteCount = deleted
          val sender = android.provider.MediaStore.createDeleteRequest(activity.contentResolver, needConsent).intentSender
          main.post {
            startIntentSenderForResult(invoke, IntentSenderRequest.Builder(sender).build(), "afterDeleteConsent")
          }
        } else {
          invoke.reject("Some videos were made by an earlier install of Rekko. Delete them in your gallery app.")
        }
      } catch (e: Exception) {
        invoke.reject("Couldn't delete: ${e.message}")
      }
    }
  }

  @ActivityCallback
  fun afterDeleteConsent(invoke: Invoke, result: ActivityResult) {
    invoke.resolve(JSObject().put("deleted", deleteCount).put("confirmed", result.resultCode == Activity.RESULT_OK))
  }

  companion object {
    const val TAG = "Rekko"
  }
}

private const val SOURCE_URL = "https://github.com/toscani-tenekeu/rekko-for-android"
private const val LATEST_URL = "https://api.github.com/repos/toscani-tenekeu/rekko-for-android/releases/latest"
private const val RELEASES_PREFIX = "https://github.com/toscani-tenekeu/rekko-for-android/releases/"
