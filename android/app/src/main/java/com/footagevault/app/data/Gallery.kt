package com.footagevault.app.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException

/** Puts a backed-up original back into the phone's gallery ("Download to phone"). */
object Gallery {
    /** Movies › Footage Vault and Pictures › Footage Vault. */
    const val FOLDER = "Footage Vault"

    /**
     * Copies [src] into the gallery and links [item]'s row to the new file, so it counts as "on the phone" again
     * (and "Free up space" can remove it later). Returns false if the row is gone or already has a phone copy.
     */
    fun save(ctx: Context, item: Item, src: File): Boolean {
        val db = Db.get(ctx)
        val cr = ctx.contentResolver
        val video = !item.isPhoto
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val into = if (video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
        val kind = if (video) "video/" else "image/"
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(item.name.substringAfterLast('.', "").lowercase())
            ?.takeIf { it.startsWith(kind) } ?: if (video) "video/mp4" else "image/jpeg"
        val uri = cr.insert(into, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH,
                "${if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES}/$FOLDER")
            put(MediaStore.MediaColumns.DATE_TAKEN, item.recorded)
            put(MediaStore.MediaColumns.IS_PENDING, 1)  // hidden from the gallery (and from our scan) until it's whole
        }) ?: throw IOException("Android didn't let the app save to the gallery")
        try {
            (cr.openOutputStream(uri) ?: throw IOException("Android didn't let the app save to the gallery")).use { out ->
                src.inputStream().use { it.copyTo(out, 1 shl 20) }
            }
            val mediaId = ContentUris.parseId(uri)
            // The same address the gallery scan builds for this file.
            val scanned = if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            // In step with the scan: it sees the file either as still being written, or as already linked to its row.
            // Otherwise it would add the file as a new video and back it up a second time.
            synchronized(MediaScanner) {
                val row = db.item(item.id)
                if (row == null || row.onPhone) { cr.delete(uri, null, null); return false }
                cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                db.update(item.id, "media_id" to mediaId, "uri" to ContentUris.withAppendedId(scanned, mediaId).toString(),
                    "on_phone" to true, "bucket" to FOLDER)
            }
            return true
        } catch (e: Exception) {
            runCatching { cr.delete(uri, null, null) }
            throw e
        }
    }
}
