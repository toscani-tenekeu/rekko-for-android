// Rekko for Android: recordings in the shared media library (Movies/Rekko, and Music/Rekko for sound only),
// so they show in the gallery and stay after Rekko is uninstalled.
package com.rekko.android

import android.content.ClipData
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Base64
import android.util.Size
import app.tauri.plugin.JSArray
import app.tauri.plugin.JSObject
import java.io.ByteArrayOutputStream
import java.io.File

object Recordings {
  val FOLDER = Environment.DIRECTORY_MOVIES + "/Rekko"
  /** Sound-only recordings (.m4a), like the desktop's Music folder. */
  val AUDIO_FOLDER = Environment.DIRECTORY_MUSIC + "/Rekko"
  /** Screenshots, like the desktop's Pictures folder. */
  val PICTURES_FOLDER = Environment.DIRECTORY_PICTURES + "/Rekko"

  class Output(val uri: Uri, val pfd: ParcelFileDescriptor, val name: String)

  private fun collection(): Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
  private fun audioCollection(): Uri = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
  private fun imageCollection(): Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

  /** Ids are unique across the media library; a sound-only recording is in the audio collection. */
  @Volatile private var audioIds: Set<Long> = emptySet()
  @Volatile private var imageIds: Set<Long> = emptySet()

  fun uri(id: Long): Uri = ContentUris.withAppendedId(
    when (id) {
      in audioIds -> audioCollection()
      in imageIds -> imageCollection()
      else -> collection()
    }, id
  )

  private fun mime(id: Long) = when (id) {
    in audioIds -> "audio/mp4"
    in imageIds -> "image/png"
    else -> "video/mp4"
  }

  /** Saves a screenshot as a PNG in Pictures/Rekko. */
  fun saveImage(ctx: Context, name: String, bmp: Bitmap): Saved {
    val values = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, name)
      put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
      put(MediaStore.MediaColumns.RELATIVE_PATH, PICTURES_FOLDER)
      put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = ctx.contentResolver.insert(imageCollection(), values)
      ?: throw IllegalStateException("the media library refused a new picture")
    try {
      ctx.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ?: throw IllegalStateException("can't open the new picture")
      ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
      ctx.contentResolver.delete(uri, null, null)
      throw e
    }
    var size = 0L
    var saved = name
    ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
      if (c.moveToFirst()) {
        size = c.getLong(0)
        saved = c.getString(1) ?: name
      }
    }
    val id = ContentUris.parseId(uri)
    imageIds = imageIds + id
    return Saved(id, saved, 0, size)
  }

  /** A new, hidden (pending) file for a recording: a video, or sound only. */
  fun create(ctx: Context, name: String, audioOnly: Boolean = false): Output {
    val values = ContentValues().apply {
      put(MediaStore.MediaColumns.DISPLAY_NAME, name)
      put(MediaStore.MediaColumns.MIME_TYPE, if (audioOnly) "audio/mp4" else "video/mp4")
      put(MediaStore.MediaColumns.RELATIVE_PATH, if (audioOnly) AUDIO_FOLDER else FOLDER)
      put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = ctx.contentResolver.insert(if (audioOnly) audioCollection() else collection(), values)
      ?: throw IllegalStateException("the media library refused a new video")
    val pfd = try {
      ctx.contentResolver.openFileDescriptor(uri, "rw") ?: throw IllegalStateException("can't open the new video")
    } catch (e: Exception) {
      ctx.contentResolver.delete(uri, null, null)
      throw e
    }
    return Output(uri, pfd, name)
  }

  /** Makes a finished recording visible in the gallery. */
  fun publish(ctx: Context, out: Output, durationMs: Long): Saved {
    out.pfd.close()
    ctx.contentResolver.update(out.uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
    var size = 0L
    var name = out.name
    ctx.contentResolver.query(out.uri, arrayOf(MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DISPLAY_NAME), null, null, null)?.use { c ->
      if (c.moveToFirst()) {
        size = c.getLong(0)
        name = c.getString(1) ?: name
      }
    }
    val id = ContentUris.parseId(out.uri)
    if (out.uri.toString().startsWith(audioCollection().toString())) audioIds = audioIds + id
    return Saved(id, name, durationMs, size)
  }

  fun discard(ctx: Context, out: Output) {
    try { out.pfd.close() } catch (_: Exception) {}
    try { ctx.contentResolver.delete(out.uri, null, null) } catch (_: Exception) {}
  }

  /** Rekko's recordings (videos, sound only and screenshots), newest first. */
  fun list(ctx: Context): JSArray {
    val rows = ArrayList<JSObject>()
    val audio = HashSet<Long>()
    val images = HashSet<Long>()
    for (kind in listOf("video", "audio", "image")) {
      val image = kind == "image"
      val cols = arrayOf(
        MediaStore.MediaColumns._ID,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.WIDTH,
        MediaStore.MediaColumns.HEIGHT,
        MediaStore.MediaColumns.DATE_ADDED,
      ) + (if (image) emptyArray<String>() else arrayOf(MediaStore.MediaColumns.DURATION))
      val (where, folder) = when (kind) {
        "audio" -> audioCollection() to AUDIO_FOLDER
        "image" -> imageCollection() to PICTURES_FOLDER
        else -> collection() to FOLDER
      }
      try {
        ctx.contentResolver.query(
          where, cols,
          "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$folder/%"),
          null
        )?.use { c ->
          while (c.moveToNext()) {
            val id = c.getLong(0)
            if (kind == "audio") audio.add(id)
            if (image) images.add(id)
            rows.add(
              JSObject()
                .put("id", id)
                .put("name", c.getString(1) ?: "")
                .put("size", c.getLong(2))
                .put("durationMs", if (image) 0L else c.getLong(6))
                .put("width", c.getInt(3))
                .put("height", c.getInt(4))
                .put("dateMs", c.getLong(5) * 1000)
                .put("audio", kind == "audio")
                .put("image", image)
            )
          }
        }
      } catch (e: Exception) {
        android.util.Log.w("Rekko", "list", e)
      }
    }
    audioIds = audio
    imageIds = images
    val out = JSArray()
    for (r in rows.sortedByDescending { it.getLong("dateMs") }) {
      if (!r.getBoolean("image") && r.getLong("durationMs") <= 0) r.put("durationMs", probeDuration(ctx, r.getLong("id")))
      out.put(r)
    }
    return out
  }

  /** Length of a video the media scanner hasn't looked at yet. */
  private fun probeDuration(ctx: Context, id: Long): Long {
    val r = MediaMetadataRetriever()
    return try {
      r.setDataSource(ctx, uri(id))
      r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (_: Exception) {
      0L
    } finally {
      r.release()
    }
  }

  /** A small JPEG of the video as a data: URL, cached in the app's cache folder. */
  fun thumbnail(ctx: Context, id: Long): String {
    if (id in audioIds) return ""
    val dir = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
    val file = File(dir, "$id.jpg")
    val bytes = if (file.isFile && file.length() > 0) file.readBytes() else {
      val bmp = ctx.contentResolver.loadThumbnail(uri(id), Size(360, 360), null)
      val buf = ByteArrayOutputStream()
      bmp.compress(Bitmap.CompressFormat.JPEG, 78, buf)
      bmp.recycle()
      buf.toByteArray().also { file.writeBytes(it) }
    }
    return "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
  }

  fun viewIntent(id: Long): Intent = Intent(Intent.ACTION_VIEW)
    .setDataAndType(uri(id), mime(id))
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

  fun shareIntent(ids: LongArray): Intent {
    val uris = ids.map { uri(it) }
    val send = if (uris.size == 1) {
      Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
      Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    send.type = ids.map { mime(it) }.distinct().singleOrNull() ?: "*/*"
    val clip = ClipData.newRawUri(null, uris[0])
    for (u in uris.drop(1)) clip.addItem(ClipData.Item(u))
    send.clipData = clip
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return Intent.createChooser(send, null)
  }

  /** Deletes what Rekko may; returns how many, and the ones Android must confirm. */
  fun delete(ctx: Context, ids: LongArray): Pair<Int, List<Uri>> {
    var deleted = 0
    val confirm = ArrayList<Uri>()
    for (id in ids) {
      val u = uri(id)
      try {
        deleted += ctx.contentResolver.delete(u, null, null)
        File(File(ctx.cacheDir, "thumbs"), "$id.jpg").delete()
      } catch (_: SecurityException) {
        confirm.add(u)
      }
    }
    return Pair(deleted, confirm)
  }
}
