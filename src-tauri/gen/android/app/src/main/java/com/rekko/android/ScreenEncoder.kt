// Rekko for Android: screen to MP4 or WebM. Android mirrors the screen into the
// input surface of a hardware video encoder (MediaCodec); sound from the
// microphone and/or from apps is encoded to AAC or Opus; MediaMuxer writes both.
package com.rekko.android

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.os.Bundle
import android.util.Log
import android.view.Surface
import java.io.FileDescriptor
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/** Pauses on the capture clock (microseconds, System.nanoTime based). */
class Pauses {
  private val spans = ArrayList<LongArray>()

  @Synchronized fun pause(nowUs: Long) {
    if (spans.lastOrNull()?.get(1) == -1L) return
    spans.add(longArrayOf(nowUs, -1L))
  }

  @Synchronized fun resume(nowUs: Long) {
    spans.lastOrNull()?.let { if (it[1] == -1L) it[1] = maxOf(nowUs, it[0]) }
  }

  /** The time with earlier pauses taken out, or null if it falls in a pause. */
  @Synchronized fun adjust(us: Long): Long? {
    var off = 0L
    for (s in spans) {
      if (us < s[0]) break
      if (s[1] == -1L || us < s[1]) return null
      off += s[1] - s[0]
    }
    return us - off
  }
}

fun nowUs(): Long = System.nanoTime() / 1000

class ScreenEncoder(
  private val context: Context,
  private val projection: MediaProjection?,
  private val plan: Plan,
  fd: FileDescriptor,
  /** The capture's display from an earlier take: Android 14+ allows one per consent. */
  private val existingDisplay: VirtualDisplay?,
  private val onError: (Throwable) -> Unit,
) {
  private class Sample(val video: Boolean, val data: ByteArray, val us: Long, val flags: Int)

  private data class VideoChoice(val codec: String, val width: Int, val height: Int, val bitrate: Int, val fps: Int)

  private val lock = Object()
  private val muxer = MediaMuxer(
    fd,
    when (plan.container) {
      "webm" -> MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
      "ogg" -> MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
      else -> MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
    }
  )
  private var videoTrack = -1
  private var audioTrack = -1
  private var muxing = false
  private val wantVideo = plan.video
  private var wantAudio = false
  private val pending = ArrayList<Sample>()
  private var base = -1L
  private var lastVideo = -1L
  private var lastAudio = -1L
  private var needKey = false
  private var keyAskedAt = 0L

  private val pauses = Pauses()
  private lateinit var video: MediaCodec
  private var surface: Surface? = null
  private var display: VirtualDisplay? = null
  private var audio: AudioCapture? = null
  private var videoThread: Thread? = null
  @Volatile private var stopping = false

  /** The mirror display, kept by the service for the next take. */
  val virtualDisplay: VirtualDisplay? get() = display

  fun start() {
    val choice = if (wantVideo) configureVideo() else null
    if (choice != null) {
      val p = projection ?: throw IllegalStateException("the screen capture isn't ready")
      surface = video.createInputSurface()
      video.start()
      display = existingDisplay?.apply {
        resize(choice.width, choice.height, plan.densityDpi)
        setSurface(surface)
      } ?: p.createVirtualDisplay(
        "Rekko", choice.width, choice.height, plan.densityDpi,
        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null
      )
    }
    if (plan.mic || plan.deviceAudio) {
      try {
        val a = AudioCapture(
          projection, plan,
          onFormat = { addTrack(false, it) },
          onSample = { buf, info -> write(false, buf, info) },
          onError = { if (!stopping) onError(it) },
        )
        a.start()
        audio = a
      } catch (e: Exception) {
        // Sound only: nothing to record without it.
        if (!wantVideo) throw e
        // Still record the screen; the app says the sound couldn't be captured.
        Log.w(TAG, "audio", e)
        RecorderState.lastError = "Sound couldn't be recorded on this phone: ${e.message}"
      }
    }
    synchronized(lock) { wantAudio = audio != null }
    if (choice != null) {
      videoThread = thread(name = "rekko-video") { drainVideo() }
      Log.i(TAG, "recording ${choice.width}x${choice.height} ${choice.fps} fps ${choice.bitrate} bps with ${choice.codec}, audio ${audio != null}")
    } else {
      Log.i(TAG, "recording sound only")
    }
  }

  /** Picks an encoder that takes this size (shrinking a little if needed) and configures it. */
  private fun configureVideo(): VideoChoice {
    val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
      .filter { info -> info.isEncoder && info.supportedTypes.any { it.equals(plan.mime, ignoreCase = true) } }
      .sortedBy { if (it.isHardwareAccelerated) 0 else 1 }
    var lastError: Exception? = null
    for (info in encoders) {
      val choice = fit(info) ?: continue
      val format = MediaFormat.createVideoFormat(plan.mime, choice.width, choice.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, choice.bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, choice.fps)
        setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, choice.fps.toFloat())
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        // A still screen sends no new frames; repeat the last one so the video keeps its pace.
        setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / choice.fps)
      }
      try {
        val codec = MediaCodec.createByCodecName(choice.codec)
        try {
          codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
          codec.release()
          throw e
        }
        video = codec
        return choice
      } catch (e: Exception) {
        Log.w(TAG, "encoder ${info.name} refused ${choice.width}x${choice.height}", e)
        lastError = e
      }
    }
    throw IllegalStateException("no video encoder for ${plan.mime} at this size", lastError)
  }

  private fun fit(info: MediaCodecInfo): VideoChoice? {
    val caps = try {
      info.getCapabilitiesForType(plan.mime)
    } catch (_: Exception) {
      return null
    }
    if (!caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)) return null
    val vc = caps.videoCapabilities ?: return null
    val wa = maxOf(2, vc.widthAlignment)
    val ha = maxOf(2, vc.heightAlignment)
    var scale = 1.0
    while (scale > 0.25) {
      val w = maxOf(wa, (plan.width * scale).toInt() / wa * wa)
      val h = maxOf(ha, (plan.height * scale).toInt() / ha * ha)
      if (vc.isSizeSupported(w, h)) {
        val fps = if (vc.areSizeAndRateSupported(w, h, plan.fps.toDouble())) plan.fps
        else vc.getSupportedFrameRatesFor(w, h).upper.toInt().coerceIn(15, plan.fps)
        val bitrate = plan.videoBitrate.coerceIn(vc.bitrateRange.lower, vc.bitrateRange.upper)
        return VideoChoice(info.name, w, h, bitrate, fps)
      }
      scale -= 0.05
    }
    return null
  }

  private fun drainVideo() {
    val info = MediaCodec.BufferInfo()
    try {
      while (true) {
        val i = video.dequeueOutputBuffer(info, 10_000)
        when {
          i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> addTrack(true, video.outputFormat)
          i >= 0 -> {
            val buf = video.getOutputBuffer(i)
            if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
              write(true, buf, info)
            }
            video.releaseOutputBuffer(i, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
          }
        }
      }
    } catch (e: Exception) {
      if (!stopping) onError(e)
    }
  }

  private fun addTrack(isVideo: Boolean, format: MediaFormat) {
    synchronized(lock) {
      if (muxing) return
      if (isVideo) videoTrack = muxer.addTrack(format) else audioTrack = muxer.addTrack(format)
      if ((!wantVideo || videoTrack >= 0) && (!wantAudio || audioTrack >= 0)) {
        muxer.start()
        muxing = true
        flush()
      }
    }
  }

  private fun write(isVideo: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
    val bytes = ByteArray(info.size)
    buf.position(info.offset)
    buf.limit(info.offset + info.size)
    buf.get(bytes)
    synchronized(lock) {
      val us = pauses.adjust(info.presentationTimeUs)
      if (us == null) {
        if (isVideo) needKey = true
        return
      }
      val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
      if (isVideo) {
        if ((needKey || base < 0) && !key) {
          askKeyFrame()
          return
        }
        needKey = false
        if (base < 0) base = us
      } else if (!wantVideo && base < 0) {
        base = us
      }
      pending.add(Sample(isVideo, bytes, us, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME))
      flush()
    }
  }

  /** Writes the waiting samples once the file has its tracks and its first video frame. Under `lock`. */
  private fun flush() {
    if (!muxing || base < 0) return
    val info = MediaCodec.BufferInfo()
    for (s in pending) {
      if (s.video && videoTrack < 0) continue
      if (!s.video && audioTrack < 0) continue
      var us = s.us - base
      if (us < 0) continue
      val last = if (s.video) lastVideo else lastAudio
      if (us <= last) us = last + 1
      info.set(0, s.data.size, us, s.flags)
      muxer.writeSampleData(if (s.video) videoTrack else audioTrack, ByteBuffer.wrap(s.data), info)
      if (s.video) lastVideo = us else lastAudio = us
    }
    pending.clear()
  }

  private fun askKeyFrame() {
    if (!wantVideo) return
    val now = System.currentTimeMillis()
    if (now - keyAskedAt < 500) return
    keyAskedAt = now
    try {
      video.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
    } catch (_: Exception) {
    }
  }

  fun pause() {
    pauses.pause(nowUs())
  }

  fun resume() {
    pauses.resume(nowUs())
    askKeyFrame()
  }

  /** Finishes the file. Returns its length in microseconds (0 if nothing was written). */
  fun stop(): Long {
    stopping = true
    // A take stopped while paused ends where the pause began.
    if (wantVideo) {
      try {
        video.signalEndOfInputStream()
      } catch (e: Exception) {
        Log.w(TAG, "end of stream", e)
      }
      videoThread?.join(5_000)
    }
    audio?.stop()
    var length = 0L
    synchronized(lock) {
      length = maxOf(lastVideo, lastAudio)
      try {
        if (muxing) muxer.stop()
      } catch (e: Exception) {
        Log.w(TAG, "muxer stop", e)
        length = 0L
      }
      try {
        muxer.release()
      } catch (_: Exception) {
      }
    }
    if (!wantVideo) return if (lastAudio >= 0) length else 0L
    try {
      video.stop()
    } catch (_: Exception) {
    }
    video.release()
    // The service keeps the display for a new take and releases it at the end.
    try {
      display?.setSurface(null)
    } catch (_: Exception) {
    }
    surface?.release()
    return if (lastVideo >= 0) length else 0L
  }

  companion object {
    private const val TAG = "Rekko"
  }
}
