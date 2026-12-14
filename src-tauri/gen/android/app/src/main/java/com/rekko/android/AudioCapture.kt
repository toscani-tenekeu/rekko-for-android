// Rekko for Android: microphone and/or app sound, mixed and encoded to AAC or Opus.
package com.rekko.android

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

@SuppressLint("MissingPermission") // RecorderPlugin asks for RECORD_AUDIO before any sound is planned
class AudioCapture(
  private val projection: MediaProjection?,
  private val plan: Plan,
  private val onFormat: (MediaFormat) -> Unit,
  private val onSample: (ByteBuffer, MediaCodec.BufferInfo) -> Unit,
  private val onError: (Throwable) -> Unit,
) {
  private val opus = plan.audioMime == MediaFormat.MIMETYPE_AUDIO_OPUS
  // Opus takes 48 kHz (or less common rates); AAC takes what the phone records best.
  private val rate = if (opus) 48_000 else pickRate(plan.sampleRate)
  private var mic: AudioRecord? = null
  private var device: AudioRecord? = null
  private val effects = ArrayList<android.media.audiofx.AudioEffect>()
  private lateinit var codec: MediaCodec
  private var worker: Thread? = null
  @Volatile private var stopRequested = false

  fun start() {
    try {
      if (plan.deviceAudio) device = deviceRecord()
      if (plan.mic) mic = micRecord()
      val mime = if (opus) MediaFormat.MIMETYPE_AUDIO_OPUS else MediaFormat.MIMETYPE_AUDIO_AAC
      val format = MediaFormat.createAudioFormat(mime, rate, 2).apply {
        if (!opus) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, plan.audioBitrate)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAMES * 2 * 2 * 2)
      }
      codec = MediaCodec.createEncoderByType(mime)
      codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
      codec.start()
      device?.startRecording()
      mic?.startRecording()
      for (r in listOfNotNull(device, mic)) {
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("the microphone is in use by another app")
      }
    } catch (e: Exception) {
      release()
      throw e
    }
    worker = thread(name = "rekko-audio", priority = Thread.MAX_PRIORITY) { loop() }
  }

  private fun deviceRecord(): AudioRecord {
    val p = projection ?: throw IllegalStateException("phone sound needs the screen capture consent")
    val config = AudioPlaybackCaptureConfiguration.Builder(p)
      .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
      .addMatchingUsage(AudioAttributes.USAGE_GAME)
      .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
      .build()
    val r = AudioRecord.Builder()
      .setAudioFormat(pcm(AudioFormat.CHANNEL_IN_STEREO))
      .setBufferSizeInBytes(bufferSize(AudioFormat.CHANNEL_IN_STEREO, 4))
      .setAudioPlaybackCaptureConfig(config)
      .build()
    if (r.state != AudioRecord.STATE_INITIALIZED) {
      r.release()
      throw IllegalStateException("app sound can't be captured")
    }
    return r
  }

  private fun micRecord(): AudioRecord {
    val r = AudioRecord.Builder()
      .setAudioSource(MediaRecorder.AudioSource.MIC)
      .setAudioFormat(pcm(AudioFormat.CHANNEL_IN_MONO))
      .setBufferSizeInBytes(bufferSize(AudioFormat.CHANNEL_IN_MONO, 2))
      .build()
    if (r.state != AudioRecord.STATE_INITIALIZED) {
      r.release()
      throw IllegalStateException("the microphone can't be opened")
    }
    if (plan.micEnhance) {
      try {
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(r.audioSessionId)?.let { it.enabled = true; effects.add(it) }
        if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(r.audioSessionId)?.let { it.enabled = true; effects.add(it) }
      } catch (e: Exception) {
        Log.w(TAG, "mic effects", e)
      }
    }
    return r
  }

  private fun pcm(channels: Int) = AudioFormat.Builder()
    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
    .setSampleRate(rate)
    .setChannelMask(channels)
    .build()

  private fun bufferSize(channels: Int, bytesPerFrame: Int): Int {
    val min = AudioRecord.getMinBufferSize(rate, channels, AudioFormat.ENCODING_PCM_16BIT)
    return maxOf(min, FRAMES * bytesPerFrame * 8)
  }

  private fun loop() {
    val dev = ShortArray(FRAMES * 2)
    val mono = ShortArray(FRAMES)
    val out = ShortArray(FRAMES * 2)
    var frames = 0L
    var startUs = -1L
    val info = MediaCodec.BufferInfo()
    try {
      while (!stopRequested) {
        device?.let { readFully(it, dev) }
        mic?.let { readFully(it, mono) }
        if (startUs < 0) startUs = nowUs() - FRAMES * 1_000_000L / rate
        var micPeak = 0
        var devPeak = 0
        for (i in 0 until FRAMES) {
          val m = if (mic != null) mono[i].toInt() else 0
          if (mic != null) micPeak = maxOf(micPeak, kotlin.math.abs(m))
          if (device != null) devPeak = maxOf(devPeak, kotlin.math.abs(dev[2 * i].toInt()), kotlin.math.abs(dev[2 * i + 1].toInt()))
          val l = (if (device != null) dev[2 * i].toInt() else 0) + m
          val r = (if (device != null) dev[2 * i + 1].toInt() else 0) + m
          out[2 * i] = l.coerceIn(-32768, 32767).toShort()
          out[2 * i + 1] = r.coerceIn(-32768, 32767).toShort()
        }
        RecorderState.micLevel = if (mic != null) micPeak / 32768f else -1f
        RecorderState.deviceLevel = if (device != null) devPeak / 32768f else -1f
        queue(out, startUs + frames * 1_000_000L / rate, false, info)
        frames += FRAMES
        drain(info, false)
      }
      RecorderState.micLevel = -1f
      RecorderState.deviceLevel = -1f
      queue(null, startUs + frames * 1_000_000L / rate, true, info)
      drain(info, true)
    } catch (e: Exception) {
      if (!stopRequested) onError(e)
    }
  }

  private fun readFully(r: AudioRecord, buf: ShortArray) {
    var off = 0
    while (off < buf.size && !stopRequested) {
      val n = r.read(buf, off, buf.size - off, AudioRecord.READ_BLOCKING)
      if (n < 0) throw IllegalStateException("audio read failed ($n)")
      off += n
    }
  }

  private fun queue(pcm: ShortArray?, us: Long, end: Boolean, info: MediaCodec.BufferInfo) {
    while (true) {
      val i = codec.dequeueInputBuffer(10_000)
      if (i < 0) {
        drain(info, false)
        if (stopRequested && !end) return
        continue
      }
      val buf = codec.getInputBuffer(i) ?: return
      buf.clear()
      buf.order(ByteOrder.LITTLE_ENDIAN)
      var bytes = 0
      if (pcm != null) {
        val n = minOf(pcm.size, buf.capacity() / 2)
        buf.asShortBuffer().put(pcm, 0, n)
        bytes = n * 2
      }
      codec.queueInputBuffer(i, 0, bytes, maxOf(us, 0L), if (end) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
      return
    }
  }

  private fun drain(info: MediaCodec.BufferInfo, untilEnd: Boolean) {
    var waits = 0
    while (true) {
      val i = codec.dequeueOutputBuffer(info, if (untilEnd) 10_000 else 0)
      when {
        i == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!untilEnd || ++waits > 200) return
        i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> onFormat(codec.outputFormat)
        i >= 0 -> {
          val buf = codec.getOutputBuffer(i)
          if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) onSample(buf, info)
          codec.releaseOutputBuffer(i, false)
          if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
      }
    }
  }

  fun stop() {
    stopRequested = true
    worker?.join(3_000)
    release()
  }

  private fun release() {
    for (e in effects) try { e.release() } catch (_: Exception) {}
    effects.clear()
    for (r in listOfNotNull(device, mic)) {
      try { r.stop() } catch (_: Exception) {}
      r.release()
    }
    device = null
    mic = null
    if (::codec.isInitialized) {
      try { codec.stop() } catch (_: Exception) {}
      codec.release()
    }
  }

  companion object {
    private const val TAG = "Rekko"
    /** One AAC frame. */
    private const val FRAMES = 1024

    private fun pickRate(wanted: Int): Int {
      for (r in intArrayOf(wanted, 48_000, 44_100)) {
        if (AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) > 0) return r
      }
      return 44_100
    }
  }
}
