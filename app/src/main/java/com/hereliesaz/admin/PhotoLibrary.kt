package com.hereliesaz.admin

import android.content.ContentResolver
import android.content.ContentUris
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import java.security.MessageDigest

enum class PhotoKind { Image, Video }

data class LocalMedia(
    val id: Long,
    val uri: Uri,
    val name: String,
    val kind: PhotoKind,
    val mimeType: String?,
    val sizeBytes: Long,
    val modifiedSeconds: Long,
    val takenMillis: Long?,
    val width: Int?,
    val height: Int?,
    val sha256: String? = null,
)

enum class MediaSort { Newest, Oldest, Largest, Smallest, Name, Resolution }

data class DuplicateGroup(val sha256: String, val items: List<LocalMedia>)

class PhotoLibrary(private val resolver: ContentResolver) {
    fun scan(includeImages: Boolean = true, includeVideos: Boolean = true): List<LocalMedia> {
        val result = mutableListOf<LocalMedia>()
        if (includeImages) runCatching { query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, PhotoKind.Image, result) }
        if (includeVideos) runCatching { query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, PhotoKind.Video, result) }
        return result
    }

    private fun query(collection: Uri, kind: PhotoKind, output: MutableList<LocalMedia>) {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
        )
        resolver.query(
            collection,
            projection,
            null,
            null,
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.long(MediaStore.MediaColumns._ID) ?: continue
                val taken = cursor.long(MediaStore.MediaColumns.DATE_TAKEN)?.takeIf { it > 0L }
                output += LocalMedia(
                    id = id,
                    uri = ContentUris.withAppendedId(collection, id),
                    name = cursor.string(MediaStore.MediaColumns.DISPLAY_NAME) ?: "untitled",
                    kind = kind,
                    mimeType = cursor.string(MediaStore.MediaColumns.MIME_TYPE),
                    sizeBytes = cursor.long(MediaStore.MediaColumns.SIZE) ?: 0L,
                    modifiedSeconds = cursor.long(MediaStore.MediaColumns.DATE_MODIFIED) ?: 0L,
                    takenMillis = taken,
                    width = cursor.int(MediaStore.MediaColumns.WIDTH),
                    height = cursor.int(MediaStore.MediaColumns.HEIGHT),
                )
            }
        }
    }

    fun hash(item: LocalMedia): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        resolver.openInputStream(item.uri)?.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        } ?: return null
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    fun exactDuplicates(items: List<LocalMedia>): List<DuplicateGroup> =
        groupExactHashes(items.map { it to it.sha256 })
            .map { matches -> DuplicateGroup(matches.first().sha256!!, matches) }
            .sortedByDescending { group -> group.items.sumOf { it.sizeBytes } }

    private fun Cursor.string(column: String): String? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getString(index) else null
    }

    private fun Cursor.long(column: String): Long? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getLong(index) else null
    }

    private fun Cursor.int(column: String): Int? {
        val index = getColumnIndex(column)
        return if (index >= 0 && !isNull(index)) getInt(index).takeIf { it > 0 } else null
    }
}

fun sortLocalMedia(items: List<LocalMedia>, sort: MediaSort, descending: Boolean = true): List<LocalMedia> {
    val comparator = when (sort) {
        MediaSort.Newest -> compareBy<LocalMedia> { it.takenMillis ?: (it.modifiedSeconds * 1000) }
        MediaSort.Oldest -> compareBy<LocalMedia> { it.takenMillis ?: (it.modifiedSeconds * 1000) }
        MediaSort.Largest -> compareBy { it.sizeBytes }
        MediaSort.Smallest -> compareBy { it.sizeBytes }
        MediaSort.Name -> compareBy<LocalMedia> { it.name.lowercase() }
        MediaSort.Resolution -> compareBy { (it.width ?: 0).toLong() * (it.height ?: 0).toLong() }
    }
    val descendingOrder = when (sort) {
        MediaSort.Newest, MediaSort.Largest, MediaSort.Resolution -> true
        MediaSort.Oldest, MediaSort.Smallest -> false
        MediaSort.Name -> descending
    }
    val orderedComparator = if (descendingOrder) comparator.reversed() else comparator
    return items.sortedWith(
        compareBy<LocalMedia> { sortValueKnown(it, sort) == 0L }
            .thenComparator { first, second -> orderedComparator.compare(first, second) },
    )
}

private fun sortValueKnown(item: LocalMedia, sort: MediaSort): Long = when (sort) {
    MediaSort.Newest, MediaSort.Oldest -> item.takenMillis ?: item.modifiedSeconds.takeIf { it > 0 } ?: 0L
    MediaSort.Largest, MediaSort.Smallest -> item.sizeBytes.takeIf { it > 0 } ?: 0L
    MediaSort.Resolution -> (item.width ?: 0).toLong() * (item.height ?: 0).toLong()
    MediaSort.Name -> if (item.name.isBlank()) 0L else 1L
}


fun <T> groupExactHashes(items: List<Pair<T, String?>>): List<List<T>> =
    items.filter { !it.second.isNullOrBlank() }
        .groupBy { it.second!! }
        .values
        .filter { it.size > 1 }
        .map { matches -> matches.map { it.first } }
