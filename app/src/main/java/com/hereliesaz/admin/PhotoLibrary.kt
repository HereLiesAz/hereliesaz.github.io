package com.hereliesaz.admin

import android.content.ContentResolver
import android.content.ContentUris
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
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
    val perceptualHash: Long? = null,
    val cameraMake: String? = null,
    val cameraModel: String? = null,
    val exifDateTime: String? = null,
)

enum class MediaSort { Newest, Oldest, Largest, Smallest, Name, Resolution, Camera }
enum class MediaKindFilter { All, Images, Videos }
data class ExifFacts(val make: String?, val model: String?, val dateTimeOriginal: String?)

data class DuplicateGroup(val sha256: String, val items: List<LocalMedia>)
data class SimilarPair(val first: LocalMedia, val second: LocalMedia, val distance: Int)
data class BurstGroup(val items: List<LocalMedia>)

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

    fun readExif(item: LocalMedia): ExifFacts? {
        if (item.kind != PhotoKind.Image) return null
        return runCatching {
            resolver.openInputStream(item.uri)?.use { input ->
                val exif = ExifInterface(input)
                ExifFacts(
                    make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()?.takeIf { it.isNotEmpty() },
                    model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf { it.isNotEmpty() },
                    dateTimeOriginal = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                )
            }
        }.getOrNull()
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

    fun perceptualHash(item: LocalMedia): Long? {
        return runCatching {
        if (item.kind != PhotoKind.Image) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = resolver.openInputStream(item.uri) ?: return null
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        while (largest > 0 && largest / sample > 512) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = resolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        val scaled = if (bitmap.width == 9 && bitmap.height == 8) bitmap else Bitmap.createScaledBitmap(bitmap, 9, 8, true)
        if (scaled !== bitmap) bitmap.recycle()
        var hash = 0L
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                val left = scaled.getPixel(x, y)
                val right = scaled.getPixel(x + 1, y)
                val leftGray = ((left shr 16 and 0xff) * 299 + (left shr 8 and 0xff) * 587 + (left and 0xff) * 114) / 1000
                val rightGray = ((right shr 16 and 0xff) * 299 + (right shr 8 and 0xff) * 587 + (right and 0xff) * 114) / 1000
                hash = (hash shl 1) or if (leftGray > rightGray) 1L else 0L
            }
        }
        scaled.recycle()
        hash
        }.getOrNull()
    }

    fun similarPairs(items: List<LocalMedia>, maxDistance: Int = 6): List<SimilarPair> {
        val candidates = HashSet<Long>()
        val indexed = items.mapIndexedNotNull { index, item -> item.perceptualHash?.let { index to it } }
        candidateScan@ for (band in 0 until 8) {
            val buckets = indexed.groupBy { (_, hash) -> ((hash ushr (band * 8)) and 0xff).toInt() }
            for (bucket in buckets.values) {
                for (left in 0 until bucket.size) {
                    for (right in left + 1 until bucket.size) {
                        val a = bucket[left].first
                        val b = bucket[right].first
                        val low = minOf(a, b)
                        val high = maxOf(a, b)
                        candidates += (low.toLong() shl 32) or (high.toLong() and 0xffffffffL)
                        if (candidates.size >= 100_000) break@candidateScan
                    }
                }
            }
        }
        return candidates.mapNotNull { key ->
            val firstIndex = (key ushr 32).toInt()
            val secondIndex = key.toInt()
            val first = items[firstIndex]
            val second = items[secondIndex]
            val distance = perceptualDistance(first.perceptualHash!!, second.perceptualHash!!)
            if (distance <= maxDistance && (first.sha256 == null || second.sha256 == null || first.sha256 != second.sha256)) SimilarPair(first, second, distance) else null
        }.sortedBy { it.distance }
    }

    fun burstGroups(items: List<LocalMedia>, windowMillis: Long = 1_500L): List<BurstGroup> {
        val dated = items.filter { it.kind == PhotoKind.Image }
            .mapNotNull { item ->
                val timestamp = item.takenMillis
                timestamp?.takeIf { it > 0 }?.let { it to item }
            }.sortedBy { it.first }
        val groups = mutableListOf<BurstGroup>()
        var current = mutableListOf<LocalMedia>()
        var previous = 0L
        dated.forEach { (timestamp, item) ->
            if (current.isNotEmpty() && timestamp - previous > windowMillis) {
                if (current.size > 1) groups += BurstGroup(current.toList())
                current = mutableListOf()
            }
            current += item
            previous = timestamp
        }
        if (current.size > 1) groups += BurstGroup(current.toList())
        return groups
    }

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
        MediaSort.Camera -> compareBy<LocalMedia> { listOfNotNull(it.cameraMake, it.cameraModel).joinToString(" ").lowercase() }
    }
    val descendingOrder = when (sort) {
        MediaSort.Newest, MediaSort.Largest, MediaSort.Resolution -> true
        MediaSort.Oldest, MediaSort.Smallest -> false
        MediaSort.Name, MediaSort.Camera -> descending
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
    MediaSort.Camera -> if (item.cameraMake.isNullOrBlank() && item.cameraModel.isNullOrBlank()) 0L else 1L
}


fun <T> groupExactHashes(items: List<Pair<T, String?>>): List<List<T>> =
    items.filter { !it.second.isNullOrBlank() }
        .groupBy { it.second!! }
        .values
        .filter { it.size > 1 }
        .map { matches -> matches.map { it.first } }


fun perceptualDistance(first: Long, second: Long): Int = java.lang.Long.bitCount(first xor second)


fun filterLocalMedia(
    items: List<LocalMedia>,
    search: String = "",
    kind: MediaKindFilter = MediaKindFilter.All,
    camera: String = "",
    minBytes: Long? = null,
    maxBytes: Long? = null,
    minPixelArea: Long? = null,
): List<LocalMedia> {
    val query = search.trim().lowercase()
    val cameraQuery = camera.trim().lowercase()
    return items.filter { item ->
        val searchable = listOfNotNull(item.name, item.mimeType, item.cameraMake, item.cameraModel)
            .joinToString(" ").lowercase()
        val cameraName = listOfNotNull(item.cameraMake, item.cameraModel).joinToString(" ").lowercase()
        val pixels = (item.width ?: 0).toLong() * (item.height ?: 0).toLong()
        (query.isEmpty() || searchable.contains(query)) &&
            (cameraQuery.isEmpty() || cameraName.contains(cameraQuery)) &&
            (kind == MediaKindFilter.All ||
                (kind == MediaKindFilter.Images && item.kind == PhotoKind.Image) ||
                (kind == MediaKindFilter.Videos && item.kind == PhotoKind.Video)) &&
            (minBytes == null || item.sizeBytes >= minBytes) &&
            (maxBytes == null || item.sizeBytes <= maxBytes) &&
            (minPixelArea == null || pixels >= minPixelArea)
    }
}
