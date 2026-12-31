package com.hereliesaz.admin

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class GooglePickerSession(
    val id: String,
    val pickerUri: String,
    val mediaItemsSet: Boolean,
    val pollIntervalMs: Long,
    val timeoutMs: Long,
)

data class PickedGoogleMedia(
    val id: String,
    val filename: String,
    val mimeType: String,
    val baseUrl: String,
    val createTime: String?,
    val width: Int?,
    val height: Int?,
    val videoReady: Boolean,
)

data class DownloadedGoogleMedia(val media: PickedGoogleMedia, val file: File)

data class GooglePickerMediaPage(val items: List<PickedGoogleMedia>, val nextPageToken: String?)

class GooglePhotosPickerClient(
    private val accessToken: String,
    private val privateFilesDir: File,
) {
    fun createSession(): GooglePickerSession {
        val json = request("POST", "$API_ROOT/sessions", "{}")
        return json.toSession()
    }

    fun getSession(sessionId: String): GooglePickerSession =
        request("GET", "$API_ROOT/sessions/${pathSegment(sessionId)}").toSession()

    fun listMediaItemsPage(sessionId: String, pageToken: String? = null): GooglePickerMediaPage {
        val query = buildString {
            append("?sessionId=").append(queryValue(sessionId))
            append("&pageSize=100")
            pageToken?.let { append("&pageToken=").append(queryValue(it)) }
        }
        val response = request("GET", "$API_ROOT/mediaItems$query")
        val items = response.optJSONArray("mediaItems")
        val result = buildList {
            if (items != null) {
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val mediaFile = item.optJSONObject("mediaFile") ?: continue
                    val metadata = mediaFile.optJSONObject("mediaFileMetadata")
                    val videoMetadata = metadata?.optJSONObject("videoMetadata")
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    val baseUrl = mediaFile.optString("baseUrl").takeIf { it.isNotBlank() } ?: continue
                    add(PickedGoogleMedia(
                        id = id,
                        filename = mediaFile.optString("filename", "google-photo"),
                        mimeType = mediaFile.optString("mimeType", "application/octet-stream"),
                        baseUrl = baseUrl,
                        createTime = item.optString("createTime").takeIf { it.isNotBlank() },
                        width = metadata?.optInt("width")?.takeIf { it > 0 },
                        height = metadata?.optInt("height")?.takeIf { it > 0 },
                        videoReady = !mediaFile.optString("mimeType").startsWith("video/") ||
                            videoMetadata?.optString("processingStatus") == "READY",
                    ))
                }
            }
        }
        return GooglePickerMediaPage(
            items = result,
            nextPageToken = response.optString("nextPageToken").takeIf { it.isNotBlank() },
        )
    }

    /** Compatibility helper. Large imports should consume listMediaItemsPage incrementally. */
    fun listMediaItems(sessionId: String): List<PickedGoogleMedia> {
        val result = mutableListOf<PickedGoogleMedia>()
        var token: String? = null
        do {
            val page = listMediaItemsPage(sessionId, token)
            result += page.items
            token = page.nextPageToken
        } while (token != null)
        return result
    }

    fun download(media: PickedGoogleMedia): DownloadedGoogleMedia {
        require(media.baseUrl.startsWith("https://")) { "Google returned an invalid media URL." }
        require(media.videoReady) { "Video is still processing in Google Photos. Retry the import shortly." }
        val suffix = if (media.mimeType.startsWith("video/")) "=dv" else "=d"
        val safeName = media.filename.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
            .ifBlank { "google-photo" }
        val directory = File(privateFilesDir, "google-photos").apply { mkdirs() }
        val safeId = media.id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(100)
        val output = File(directory, "$safeId-$safeName")
        var lastError: Exception? = null
        repeat(3) { attempt ->
            val connection = (URL(media.baseUrl + suffix).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 20_000
                readTimeout = 120_000
                setRequestProperty("Authorization", "Bearer $accessToken")
            }
            try {
                val status = connection.responseCode
                if (status !in 200..299) {
                    val failure = IllegalStateException("Google media download failed (HTTP $status).")
                    if (status == 401 || status == 403 || (status in 400..499 && status !in setOf(408, 429))) {
                        throw failure
                    }
                    lastError = failure
                } else {
                    connection.inputStream.use { input ->
                        FileOutputStream(output).use { destination -> input.copyTo(destination, 64 * 1024) }
                    }
                    return DownloadedGoogleMedia(media, output)
                }
            } catch (error: Exception) {
                if (error is IllegalStateException && error.message?.startsWith("Google media download failed") == true &&
                    error.message?.contains("HTTP 4") == true && !error.message.orEmpty().contains("HTTP 408") &&
                    !error.message.orEmpty().contains("HTTP 429")
                ) {
                    output.delete()
                    throw error
                }
                lastError = error
                output.delete()
            } finally {
                connection.disconnect()
            }
            if (attempt < 2) Thread.sleep(750L * (attempt + 1))
        }
        throw lastError ?: IllegalStateException("Google media download failed after retries.")
    }

    fun deleteSession(sessionId: String) {
        request("DELETE", "$API_ROOT/sessions/${pathSegment(sessionId)}")
    }

    private fun request(method: String, endpoint: String, body: String? = null): JSONObject {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer $accessToken")
            setRequestProperty("Accept", "application/json")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw IllegalStateException("Google Photos Picker API returned HTTP $status: ${detail.take(400)}")
            }
            if (method == "DELETE") return JSONObject()
            val response = connection.inputStream.bufferedReader().use { it.readText() }
            return JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun JSONObject.toSession() = GooglePickerSession(
        id = getString("id"),
        pickerUri = getString("pickerUri"),
        mediaItemsSet = optBoolean("mediaItemsSet"),
        pollIntervalMs = parseDurationMillis(optJSONObject("pollingConfig")?.optString("pollInterval"), 5_000L),
        timeoutMs = parseDurationMillis(optJSONObject("pollingConfig")?.optString("timeoutIn"), 600_000L),
    )

    private fun parseDurationMillis(value: String?, fallback: Long): Long {
        val match = Regex("^(\\d+(?:\\.\\d+)?)(ms|s|m)$").matchEntire(value.orEmpty()) ?: return fallback
        val amount = match.groupValues[1].toDoubleOrNull() ?: return fallback.toDouble().toLong()
        val multiplier = when (match.groupValues[2]) {
            "ms" -> 1.0
            "s" -> 1_000.0
            else -> 60_000.0
        }
        return (amount * multiplier).toLong().coerceIn(1_000L, 60_000L)
    }

    private fun pathSegment(value: String) = URLEncoder.encode(value, "UTF-8")
    private fun queryValue(value: String) = URLEncoder.encode(value, "UTF-8")

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/photospicker.mediaitems.readonly"
        private const val API_ROOT = "https://photospicker.googleapis.com/v1"
    }
}


class GooglePickerSessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("google_picker_session", Context.MODE_PRIVATE)

    fun save(sessionId: String) {
        if (load() != sessionId) prefs.edit().remove("completed_media_ids").apply()
        prefs.edit().putString("session_id", sessionId).apply()
    }

    fun load(): String? = prefs.getString("session_id", null)

    fun completedMediaIds(): Set<String> =
        prefs.getStringSet("completed_media_ids", emptySet())?.toSet().orEmpty()

    fun markMediaCompleted(mediaId: String) {
        val completed = completedMediaIds().toMutableSet().apply { add(mediaId) }
        prefs.edit().putStringSet("completed_media_ids", completed).apply()
    }

    fun clear() {
        prefs.edit().remove("session_id").remove("completed_media_ids").apply()
    }
}
