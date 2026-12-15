package com.hereliesaz.admin

import android.graphics.Bitmap

data class PaintingMeta(
    val title: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val forSale: Boolean = false,
    val price: Double? = null,
    val currency: String = "USD",
    val disabled: Boolean = false,
)

data class ArtworkItem(
    val id: String,
    val sourceFilename: String? = null,
    val sourceIsSymlink: Boolean = false,
    val baked: Boolean = false,
    val sourceBytes: Long? = null,
    val sourcePath: String? = null,
    val sourceRevision: String? = null,
    val sourceBlob: String? = null,
    val uploaded: Boolean? = null,
    val live: Boolean? = null,
    val localPath: String? = null,
    val remotePresent: Boolean = true,
)

/** The bake manifest is independent of deployment and local staging. */
enum class BakeStatusFilter { All, Baked, NotBaked }

/** Match one item against an already-resolved live bake status. */
fun ArtworkItem.matchesBakeStatus(filter: BakeStatusFilter): Boolean = when (filter) {
    BakeStatusFilter.All -> true
    BakeStatusFilter.Baked -> baked
    BakeStatusFilter.NotBaked -> !baked
}

/** Original image measurements; absent metadata remains unknown. */
data class ArtworkFacts(val width: Int? = null, val height: Int? = null, val date: String? = null) {
    val ratio: Double? get() = if (width != null && height != null && width > 0 && height > 0) width.toDouble() / height else null
    val pixels: Long? get() = if (width != null && height != null && width > 0 && height > 0) width.toLong() * height else null
}

enum class ArtworkSort(val label: String) { Name("name"), Bytes("file size"), Pixels("pixel size"), Date("photo date"), Ratio("aspect ratio") }
enum class ArtworkShape(val label: String) { All("any shape"), Portrait("portrait"), Square("square"), Landscape("landscape") }
enum class ArtworkState(val label: String) { All("all"), Live("live"), NotLive("not live"), Staged("staged"), Uploaded("uploaded"), Enabled("enabled"), Disabled("disabled") }

/** Unknown measurements sort last in either direction; ties are deterministic. */
fun sortArtwork(items: List<ArtworkItem>, facts: Map<String, ArtworkFacts>, sort: ArtworkSort, descending: Boolean): List<ArtworkItem> {
    fun <T : Comparable<T>> compareKnown(a: T?, b: T?): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        descending -> b.compareTo(a)
        else -> a.compareTo(b)
    }
    return items.sortedWith { a, b ->
        val result = when (sort) {
            ArtworkSort.Name -> compareKnown(a.id.lowercase(), b.id.lowercase())
            ArtworkSort.Bytes -> compareKnown(a.sourceBytes, b.sourceBytes)
            ArtworkSort.Pixels -> compareKnown(facts[a.id]?.pixels, facts[b.id]?.pixels)
            ArtworkSort.Date -> compareKnown(facts[a.id]?.date, facts[b.id]?.date)
            ArtworkSort.Ratio -> compareKnown(facts[a.id]?.ratio, facts[b.id]?.ratio)
        }
        if (result == 0) compareValuesBy(a, b, { it.id.lowercase() }, { it.id }) else result
    }
}

/** Square means exactly 1:1. Unknown dimensions never match a specific orientation. */
fun ArtworkFacts?.matchesShape(shape: ArtworkShape): Boolean = when (shape) {
    ArtworkShape.All -> true
    ArtworkShape.Portrait -> this?.ratio?.let { it < 1.0 } == true
    ArtworkShape.Square -> this?.ratio == 1.0
    ArtworkShape.Landscape -> this?.ratio?.let { it > 1.0 } == true
}

/** Returns unique selected source IDs that do not yet have a Theater Bake manifest entry. */
fun eligibleBakeIds(items: List<ArtworkItem>, selectedIds: Set<String>): List<String> =
    items.asSequence()
        .filter { it.id in selectedIds && !it.baked && it.sourceFilename != null && it.localPath == null }
        .map { it.id }
        .distinct()
        .sorted()
        .toList()

data class RepoTreeEntry(
    val path: String,
    val mode: String,
    val type: String,
    val sha: String,
    val size: Long? = null,
)

data class MenuLink(
    val label: String = "",
    val href: String = "",
    val external: Boolean = true,
)

data class SiteContent(
    val about: String = DEFAULT_ABOUT,
    val menuLinks: List<MenuLink> = DEFAULT_LINKS,
) {
    companion object {
        const val DEFAULT_ABOUT =
            "The canvas is a closet. The paint is light. You navigate the dark by following what your eye almost-recognises."

        val DEFAULT_LINKS = listOf(
            MenuLink("github", "https://github.com/HereLiesAz", true),
            MenuLink("instagram", "https://instagram.com/hereliesaz", true),
            MenuLink("email", "mailto:hereliesaz@gmail.com", false),
            MenuLink("projects", "/projects", false),
        )
    }
}

data class RepoFile(
    val content: String,
    val sha: String,
)

data class TokenVerification(
    val login: String,
    val canWrite: Boolean,
    val actionsOk: Boolean,
)

data class WorkflowRun(
    val status: String,
    val id: Long = 0L,
    val conclusion: String? = null,
    val displayTitle: String = "",
)

data class WorkflowArtifact(
    val id: Long,
    val name: String,
    val expired: Boolean,
)

data class TheaterMeta(
    val sourceImage: String?,
    val depthFile: String,
    val bandEdges: List<Double>,
    val bandCenters: List<Double>,
)

data class BandPreview(
    val index: Int,
    val min: Double,
    val max: Double,
    val bitmap: Bitmap,
    val hidden: Boolean,
)

data class PickedFile(
    val displayName: String,
    val bytes: ByteArray,
)

data class PaintingForm(
    val title: String = "",
    val description: String = "",
    val tags: String = "",
    val forSale: Boolean = false,
    val price: String = "",
    val currency: String = "USD",
)

data class SanitizedFile(
    val id: String,
    val filename: String,
)

data class StagedUpload(
    val id: String,
    val filename: String,
    val localPath: String,
)

data class StagedRemoval(
    val id: String,
    val sourceFilename: String? = null,
    val sourceIsSymlink: Boolean = false,
)

data class AdminDraft(
    val metaUpdates: Map<String, PaintingMeta> = emptyMap(),
    val bandUpdates: Map<String, Set<Int>> = emptyMap(),
    val siteContent: SiteContent? = null,
    val uploads: List<StagedUpload> = emptyList(),
    val removals: Map<String, StagedRemoval> = emptyMap(),
) {
    val changeCount: Int
        get() =
            metaUpdates.size +
                bandUpdates.size +
                uploads.size +
                removals.size +
                if (siteContent != null) 1 else 0

    val isEmpty: Boolean
        get() = changeCount == 0
}

data class RepoMutation(
    val path: String,
    val content: ByteArray?,
)

data class SubmitResult(
    val commitSha: String,
    val dispatchWarnings: List<String> = emptyList(),
)

fun sanitizeIdAndFilename(name: String): SanitizedFile {
    val dot = name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    val id = stem.replace(Regex("[^A-Za-z0-9._~()-]"), "_").ifBlank { "photo" }
    return SanitizedFile(id, "$id$ext")
}

class GitHubApiException(
    message: String,
    val status: Int,
) : Exception(message)

enum class DedupKind {
    Exact,
    Compressed,
    Similar,
}

data class DedupImage(
    val id: String,
    val filename: String,
    val sourceIsSymlink: Boolean,
    val bytes: Long,
    val width: Int? = null,
    val height: Int? = null,
)

data class DedupPair(
    val kind: DedupKind,
    val certainty: Double,
    val left: DedupImage,
    val right: DedupImage,
    val reasons: List<String>,
    val suggestedKeepId: String? = null,
    val suggestedRemoveId: String? = null,
)

data class DedupReport(
    val imageCount: Int,
    val pairCount: Int,
    val exactCount: Int,
    val compressedCount: Int,
    val similarCount: Int,
    val pairs: List<DedupPair>,
    val scanErrorCount: Int = 0,
)

data class DedupReportSnapshot(
    val runId: Long,
    val report: DedupReport,
)

data class UpdateInfo(
    val version: String,
    val tag: String,
    val name: String,
    val notes: String,
    val downloadUrl: String,
    val assetName: String,
    val assetDigest: String?,
)
