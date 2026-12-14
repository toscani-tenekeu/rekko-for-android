// Rekko for Android: recordings in the shared media library (Movies/Rekko),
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

  class Output(val uri: Uri, val pfd: ParcelFileDescriptor, val name: String)

  private fun collection(): Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

  fun uri(id: Long): Uri = ContentUris.withAppendedId(collection(), id)

  /** A new, hidden (pending) video file for a recording. */
  fun create(ctx: Context, name: String): Output {
    val values = ContentValues().apply {
      put(MediaStore.Video.Media.DISPLAY_NAME, name)
      put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
      put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER)
      put(MediaStore.Video.Media.IS_PENDING, 1)
    }
    val uri = ctx.contentResolver.insert(collection(), values)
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
    return Saved(ContentUris.parseId(out.uri), name, durationMs, size)
  }

  fun discard(ctx: Context, out: Output) {
    try { out.pfd.close() } catch (_: Exception) {}
    try { ctx.contentResolver.delete(out.uri, null, null) } catch (_: Exception) {}
  }

  /** Rekko's recordings, newest first. */
  fun list(ctx: Context): JSArray {
    val cols = arrayOf(
      MediaStore.Video.Media._ID,
      MediaStore.Video.Media.DISPLAY_NAME,
      MediaStore.Video.Media.SIZE,
      MediaStore.Video.Media.DURATION,
      MediaStore.Video.Media.WIDTH,
      MediaStore.Video.Media.HEIGHT,
      MediaStore.Video.Media.DATE_ADDED,
    )
    val out = JSArray()
    ctx.contentResolver.query(
      collection(), cols,
      "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("$FOLDER/%"),
      "${MediaStore.Video.Media.DATE_ADDED} DESC"
    )?.use { c ->
      while (c.moveToNext()) {
        val id = c.getLong(0)
        var duration = c.getLong(3)
        if (duration <= 0) duration = probeDuration(ctx, id)
        out.put(
          JSObject()
            .put("id", id)
            .put("name", c.getString(1) ?: "")
            .put("size", c.getLong(2))
            .put("durationMs", duration)
            .put("width", c.getInt(4))
            .put("height", c.getInt(5))
            .put("dateMs", c.getLong(6) * 1000)
        )
      }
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
    .setDataAndType(uri(id), "video/mp4")
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

  fun shareIntent(ids: LongArray): Intent {
    val uris = ids.map { uri(it) }
    val send = if (uris.size == 1) {
      Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
      Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    send.type = "video/mp4"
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
