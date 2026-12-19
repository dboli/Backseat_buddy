package com.backseatbuddy.tablet

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size

data class Media(
    val id: Long,
    val title: String,
    val folder: String,
    val dur: Long,
    val added: Long,
    val uri: Uri
)

/** Reads videos, music and photos from the tablet, including its SD card. */
object MediaIndex {
    private fun pretty(name: String): String {
        val base = name.substringBeforeLast('.')
        val clean = base.replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        return clean.ifEmpty { name }
    }

    private fun query(ctx: Context, base: Uri, withBucket: Boolean, withDur: Boolean): List<Media> {
        val out = ArrayList<Media>()
        val cols = arrayListOf("_id", "_display_name", "date_added")
        if (withBucket) cols.add("bucket_display_name")
        if (withDur) cols.add("duration")
        try {
            ctx.contentResolver.query(base, cols.toTypedArray(), null, null, "_display_name COLLATE NOCASE ASC")?.use { c ->
                val iId = c.getColumnIndex("_id")
                val iName = c.getColumnIndex("_display_name")
                val iAdded = c.getColumnIndex("date_added")
                val iB = c.getColumnIndex("bucket_display_name")
                val iD = c.getColumnIndex("duration")
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    out.add(
                        Media(
                            id = id,
                            title = pretty(c.getString(iName) ?: "Untitled"),
                            folder = if (iB >= 0) (c.getString(iB) ?: "") else "",
                            dur = if (iD >= 0) c.getLong(iD) else 0L,
                            added = if (iAdded >= 0) c.getLong(iAdded) else 0L,
                            uri = ContentUris.withAppendedId(base, id)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // no permission yet, or the store is busy
        }
        return out
    }

    fun videos(ctx: Context): List<Media> =
        query(ctx, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, withBucket = true, withDur = true)

    fun music(ctx: Context): List<Media> =
        query(ctx, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, withBucket = Build.VERSION.SDK_INT >= 29, withDur = true)

    fun photos(ctx: Context): List<Media> =
        query(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, withBucket = true, withDur = false)
            .sortedByDescending { it.added }

    /** Photo album name to number of photos, biggest first. */
    fun albums(photos: List<Media>): List<Pair<String, Int>> =
        photos.groupingBy { it.folder.ifEmpty { "Photos" } }.eachCount()
            .toList().sortedByDescending { it.second }

    @Suppress("DEPRECATION")
    fun thumb(ctx: Context, m: Media): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 29) {
            ctx.contentResolver.loadThumbnail(m.uri, Size(320, 180), null)
        } else {
            MediaStore.Video.Thumbnails.getThumbnail(
                ctx.contentResolver, m.id, MediaStore.Video.Thumbnails.MINI_KIND, null
            )
        }
    } catch (e: Exception) {
        null
    }
}
