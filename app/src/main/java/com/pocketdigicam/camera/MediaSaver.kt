package com.pocketdigicam.camera

import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * Writes stills and videos into DCIM/PocketDigicam with camera-style names: DSC00001.JPG for
 * stills and MOV00001.MP4 for video. Numbers continue from the highest existing name, so the
 * sequence survives reinstalls and deleted files.
 */
class MediaSaver(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val prefs = context.getSharedPreferences("pocketdigicam_naming", Context.MODE_PRIVATE)

    /** Next free still name, e.g. DSC00042.JPG. */
    fun nextStillName(): String = nextName(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "DSC", "JPG", "stillCounter")

    /** Next free movie name, e.g. MOV00007.MP4. */
    fun nextMovieName(): String = nextName(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "MOV", "MP4", "movieCounter")

    /** A saved item: its Uri and the file name it was given. */
    data class Saved(val uri: Uri, val name: String)

    /** Encodes [bitmap] as JPEG at [quality] (real lossy compression) and stores it. */
    fun saveJpeg(bitmap: Bitmap, quality: Int): Saved {
        val name = nextStillName()
        val uri = insertPending(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, name, "image/jpeg")
        resolver.openOutputStream(uri)?.use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) { "JPEG encode failed" }
        } ?: error("Could not open $uri for writing")
        markDone(uri)
        return Saved(uri, name)
    }

    /**
     * Inserts a pending movie entry. Returns its Uri and a writable descriptor for the muxer;
     * the caller closes the descriptor after the muxer stops, then calls [finishMovie].
     */
    fun beginMovie(name: String = nextMovieName()): Pair<Uri, ParcelFileDescriptor> {
        val uri = insertPending(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, name, "video/mp4")
        val pfd = resolver.openFileDescriptor(uri, "w") ?: error("Could not open $uri for writing")
        return uri to pfd
    }

    fun finishMovie(uri: Uri) = markDone(uri)

    /** Removes a half-written entry, e.g. after an encoder error. */
    fun discard(uri: Uri) {
        try {
            resolver.delete(uri, null, null)
        } catch (_: Exception) {
            // Nothing more to do: the entry is already gone or never existed.
        }
    }

    private fun insertPending(collection: Uri, name: String, mime: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), FOLDER)
                dir.mkdirs()
                put(MediaStore.MediaColumns.DATA, File(dir, name).absolutePath)
            }
        }
        return checkNotNull(resolver.insert(collection, values)) { "MediaStore insert failed for $name" }
    }

    private fun markDone(uri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        }
    }

    /** Highest number used so far in the folder (or the stored counter), plus one. */
    private fun nextName(collection: Uri, prefix: String, ext: String, counterKey: String): String {
        val regex = Regex("^$prefix(\\d{5})\\.$ext$", RegexOption.IGNORE_CASE)
        var highest = prefs.getInt(counterKey, 0)
        resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("$prefix%.$ext"),
            null,
        )?.use { cursor ->
            val col = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val match = regex.find(cursor.getString(col) ?: continue) ?: continue
                highest = maxOf(highest, match.groupValues[1].toInt())
            }
        }
        val next = (highest + 1).coerceAtMost(99_999)
        prefs.edit().putInt(counterKey, next).apply()
        return "%s%05d.%s".format(prefix, next, ext)
    }

    companion object {
        const val FOLDER = "PocketDigicam"
        const val RELATIVE_PATH = "DCIM/PocketDigicam"
    }
}
