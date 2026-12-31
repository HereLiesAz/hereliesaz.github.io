package com.hereliesaz.admin

import android.app.Application
import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

enum class AdminTab { Art, Dedup, Photos, Add, Site, Settings }

class AdminViewModel(application: Application) : AndroidViewModel(application) {
    private val tokenStore = TokenStore(application)
    private val api = GitHubApi(tokenStore)
    private val repo = AdminRepository(api)
    private val updater = GitHubUpdater(application)
    private val draftStore = DraftStore(application)

    var authenticated by mutableStateOf(tokenStore.hasToken()); private set
    var tokenInput by mutableStateOf(tokenStore.load())
    var authMessage by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    var tab by mutableStateOf(AdminTab.Art)

    var draft by mutableStateOf(draftStore.load()); private set
    val pendingCount: Int get() = draft.changeCount
    var submitBusy by mutableStateOf(false); private set
    var submitMessage by mutableStateOf<String?>(null); private set

    var paintings by mutableStateOf<List<ArtworkItem>?>(null); private set
    var selectedArtworkIds by mutableStateOf<Set<String>>(emptySet()); private set
    val multiSelectionActive: Boolean get() = selectedArtworkIds.isNotEmpty()
    var meta by mutableStateOf<Map<String, PaintingMeta>>(emptyMap()); private set
    var filter by mutableStateOf("")
    var bakeStatusFilter by mutableStateOf(BakeStatusFilter.All)
    var artworkSort by mutableStateOf(ArtworkSort.Name)
    var artworkDescending by mutableStateOf(false)
    var artworkShape by mutableStateOf(ArtworkShape.All)
    var artworkState by mutableStateOf(ArtworkState.All)
    var artworkFacts by mutableStateOf<Map<String, ArtworkFacts>>(emptyMap()); private set
    var artworkFactsBusy by mutableStateOf(false); private set
    private var artworkFactsJob: Job? = null
    private var artworkRefreshJob: Job? = null
    private val factsCache = mutableMapOf<String, ArtworkFacts>()

    /** Local staged uploads are visible but must never become remote bake targets before submission. */
    val artworkInventory: List<ArtworkItem> get() {
        val byId = paintings.orEmpty().associateBy { it.id }.toMutableMap()
        draft.uploads.forEach { upload ->
            val existing = byId[upload.id]
            val file = File(upload.localPath)
            byId[upload.id] = (existing ?: ArtworkItem(upload.id, remotePresent = false, live = false, uploaded = false)).copy(
                localPath = upload.localPath,
                sourceBytes = file.takeIf { it.isFile }?.length(),
            )
        }
        return byId.values.toList()
    }

    /** Staged always refers to the persistent local draft, including pending metadata and layer changes. */
    fun isArtworkStaged(id: String): Boolean = id in draft.metaUpdates || id in draft.bandUpdates || draft.uploads.any { it.id == id }

    val visibleArtwork: List<ArtworkItem> get() {
        val items = artworkInventory.filter { item ->
            (bakeStatusFilter == BakeStatusFilter.All || (bakeStatusKnown && item.matchesBakeStatus(bakeStatusFilter))) &&
                artworkFacts[item.id].matchesShape(artworkShape) &&
                (filter.isBlank() || item.id.contains(filter, true) || item.sourceFilename.orEmpty().contains(filter, true) || meta[item.id]?.title.orEmpty().contains(filter, true)) &&
                when (artworkState) {
                    ArtworkState.All -> true
                    ArtworkState.Live -> item.live == true
                    ArtworkState.NotLive -> item.live == false
                    ArtworkState.Staged -> isArtworkStaged(item.id)
                    ArtworkState.Uploaded -> item.uploaded == true
                    ArtworkState.Enabled -> meta[item.id]?.disabled != true
                    ArtworkState.Disabled -> meta[item.id]?.disabled == true
                }
        }
        return sortArtwork(items, artworkFacts, artworkSort, artworkDescending)
    }

    /** Read the entire inventory on demand rather than sorting only the loaded thumbnails. */
    fun loadArtworkFacts() {
        if (paintings == null || artworkFactsJob?.isActive == true) return
        val inventory = artworkInventory
        artworkFactsBusy = true
        artworkFactsJob = viewModelScope.launch {
            try {
                val result = mutableMapOf<String, ArtworkFacts>()
                for (chunk in inventory.chunked(4)) {
                    val values = coroutineScope {
                        chunk.map { item -> async {
                            val key = item.localPath ?: item.sourceBlob ?: (item.id + ":" + item.baked)
                            val facts = factsCache[key] ?: try { repo.artworkFacts(item) }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { ArtworkFacts() }
                            Triple(item.id, key, facts)
                        } }.map { it.await() }
                    }
                    values.forEach { (id, key, facts) ->
                        if (facts.width != null || facts.date != null) factsCache[key] = facts
                        result[id] = facts
                    }
                    artworkFacts = result.toMap()
                }
            } finally { artworkFactsBusy = false }
        }
    }
    var bakeStatusKnown by mutableStateOf(false); private set
    val selectedBakeIds: List<String>
        get() = if (bakeStatusKnown) eligibleBakeIds(artworkInventory, selectedArtworkIds) else emptyList()
    var bakeBusy by mutableStateOf(false); private set
    var bakeMessage by mutableStateOf<String?>(null); private set
    var artMessage by mutableStateOf<String?>(null); private set
    var selectedArtwork by mutableStateOf<ArtworkItem?>(null); private set
    var paintingForm by mutableStateOf(PaintingForm())
    var editorMessage by mutableStateOf<String?>(null); private set
    var removalStaged by mutableStateOf(false); private set

    var chosenUris by mutableStateOf<List<Uri>>(emptyList()); private set
    var addMessage by mutableStateOf<String?>(null); private set

    var siteContent by mutableStateOf<SiteContent?>(null); private set
    var siteMessage by mutableStateOf<String?>(null); private set

    var dedupReport by mutableStateOf<DedupReport?>(null); private set
    var dedupBusy by mutableStateOf(false); private set
    var dedupMessage by mutableStateOf<String?>(null); private set
    var dedupFailure by mutableStateOf(false); private set
    private var dedupDisplayedRunId: Long? = null
    private var dedupExpectedRequestId: String? = null
    private var dedupRequestedAt: Long = 0
    private var dedupPollingJob: Job? = null
    private var dedupPollStep = 0

    var unpublishedChanges by mutableStateOf(false); private set
    var publishBusy by mutableStateOf(false); private set
    var publishMessage by mutableStateOf<String?>(null); private set
    var publishFailure by mutableStateOf(false); private set
    private var publishPollingJob: Job? = null

    var bandPreviews by mutableStateOf<List<BandPreview>>(emptyList()); private set
    var bandHidden by mutableStateOf<Set<Int>>(emptySet()); private set
    var bandMessage by mutableStateOf<String?>(null); private set
    var bandLoading by mutableStateOf(false); private set
    var theaterMeta by mutableStateOf<TheaterMeta?>(null); private set

    var availableUpdate by mutableStateOf<UpdateInfo?>(null); private set
    var updateBusy by mutableStateOf(false); private set
    var updateMessage by mutableStateOf<String?>(null); private set
    private var downloadedUpdateFile: java.io.File? = null

    init {
        checkForUpdates(silent = true)
        if (authenticated) {
            refreshPaintings()
            refreshUnpublishedState()
        }
    }

    fun checkForUpdates(silent: Boolean = false) {
        if (updateBusy) return
        updateBusy = true
        if (!silent) updateMessage = "Checking GitHub Releases…"
        viewModelScope.launch {
            try {
                val update = updater.checkForUpdate()
                availableUpdate = update
                updateMessage = when {
                    update != null -> "Update " + update.version + " is available."
                    silent -> null
                    else -> "You already have the latest release."
                }
            } catch (e: Exception) {
                if (!silent) updateMessage = e.message ?: "Update check failed."
            } finally {
                updateBusy = false
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val update = availableUpdate ?: return
        if (updateBusy) return
        updateBusy = true
        updateMessage = "Downloading " + update.assetName + "…"
        viewModelScope.launch {
            try {
                val file = downloadedUpdateFile?.takeIf { it.exists() }
                    ?: updater.downloadAndValidate(update).also { downloadedUpdateFile = it }
                val installerLaunched = updater.launchInstaller(file)
                updateMessage = if (installerLaunched) {
                    "Android installer opened. Confirm the update to finish."
                } else {
                    "Allow installs from this app, then tap Install update again."
                }
            } catch (e: Exception) {
                updateMessage = e.message ?: "Update failed."
            } finally {
                updateBusy = false
            }
        }
    }

    fun dismissUpdate() {
        availableUpdate = null
        updateMessage = null
    }

    fun verifyAndSaveToken() {
        if (tokenInput.trim().isBlank()) {
            authMessage = "Enter a GitHub token."
            return
        }
        tokenStore.save(tokenInput.trim())
        busy = true
        authMessage = "Checking…"
        viewModelScope.launch {
            try {
                val x = api.verifyToken()
                when {
                    !x.canWrite ->
                        authMessage =
                            "Token works but has no write access to the repository (logged in as " +
                                x.login + ")."

                    !x.actionsOk ->
                        authMessage =
                            "Token can write Contents but cannot access Actions. Grant Actions: Read and write."

                    else -> {
                        authenticated = true
                        authMessage = "Verified — write access confirmed."
                        refreshPaintings()
                        refreshUnpublishedState()
                    }
                }
            } catch (e: Exception) {
                authenticated = false
                authMessage = e.message
            } finally {
                busy = false
            }
        }
    }

    fun clearToken() {
        artworkRefreshJob?.cancel()
        artworkFactsJob?.cancel()
        artworkFacts = emptyMap()
        factsCache.clear()
        tokenStore.clear()
        tokenInput = ""
        authenticated = false
        authMessage = null
        paintings = null
        bakeStatusKnown = false
        selectedArtworkIds = emptySet()
        artMessage = null
        bakeMessage = null
        selectedArtwork = null
        stopDedupPolling()
        dedupReport = null
        dedupDisplayedRunId = null
        dedupExpectedRequestId = null
        dedupMessage = null
        dedupFailure = false
        publishPollingJob?.cancel()
        publishPollingJob = null
        unpublishedChanges = false
        publishMessage = null
        publishFailure = false
    }

    fun refreshPaintings() {
        if (!authenticated) return
        artworkRefreshJob?.cancel()
        artworkFactsJob?.cancel()
        artworkFactsJob = null
        artworkFacts = emptyMap()
        factsCache.clear()
        bakeStatusKnown = false
        paintings = null
        selectedArtworkIds = emptySet()
        artMessage = "Loading complete photo inventory…"
        artworkRefreshJob = viewModelScope.launch {
            try {
                val source = repo.listSourcePaintings()
                val bakedResult = try { Result.success(repo.listBakedPaintings()) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { Result.failure(e) }
                val deployed = try { repo.listDeployedPaintings() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { null }
                bakeStatusKnown = bakedResult.isSuccess
                if (!bakeStatusKnown) bakeStatusFilter = BakeStatusFilter.All
                val bakedIds = bakedResult.getOrDefault(emptyList()).toSet()

                val merged = linkedMapOf<String, ArtworkItem>()
                source.forEach { item ->
                    if (item.id !in draft.removals) {
                        merged[item.id] = item.copy(baked = item.id in bakedIds, live = deployed?.contains(item.id))
                    }
                }
                bakedIds.forEach { id ->
                    if (id !in merged && id !in draft.removals) {
                        merged[id] = ArtworkItem(id = id, baked = true, live = deployed?.contains(id), uploaded = false)
                    }
                }
                paintings = merged.values.sortedBy { it.id.lowercase() }

                val metaResult = try { Result.success(repo.loadMeta()) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { Result.failure(e) }
                val combinedMeta = metaResult.getOrDefault(emptyMap()).toMutableMap()
                combinedMeta.putAll(draft.metaUpdates)
                draft.removals.keys.forEach(combinedMeta::remove)
                meta = combinedMeta

                val warnings = buildList {
                    if (deployed == null) add("Could not read the deployed gallery; live status is unknown.")
                    if (source.any { it.uploaded == null }) add("Could not compare main; uploaded status is unknown.")
                    bakedResult.exceptionOrNull()?.let {
                        add("Could not read the live theater manifest: " + (it.message ?: "unknown error"))
                    }
                    metaResult.exceptionOrNull()?.let {
                        add("Could not read painting metadata: " + (it.message ?: "unknown error"))
                    }
                }
                artMessage = if (warnings.isEmpty()) {
                    "Loaded " + source.size + " source photos; " + bakedIds.size + " baked."
                } else {
                    "Loaded " + source.size + " source photos. " + warnings.joinToString(" ")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                paintings = emptyList()
                artMessage = e.message ?: "Could not load the photo inventory."
            }
        }
    }

    fun toggleArtworkSelection(item: ArtworkItem) {
        selectedArtworkIds = selectedArtworkIds.toMutableSet().apply {
            if (!add(item.id)) remove(item.id)
        }
    }

    fun clearArtworkSelection() {
        selectedArtworkIds = emptySet()
    }

    /** Queues one confirmed group of unbaked source photos, retaining selection on failure. */
    fun bakeSelected() {
        if (bakeBusy) return
        if (!bakeStatusKnown) {
            bakeMessage = "Cannot verify which photos are baked. Refresh Art and retry."
            return
        }
        val ids = selectedBakeIds
        if (ids.isEmpty()) {
            bakeMessage = "Select source photos that have not been baked."
            return
        }

        bakeBusy = true
        bakeMessage = "Queueing " + ids.size + " source photo(s) for Theater Bake…"
        viewModelScope.launch {
            try {
                repo.dispatchTheaterBake(ids)
                selectedArtworkIds = selectedArtworkIds - ids.toSet()
                bakeMessage = "Submitted " + ids.size +
                    " photo(s) to Theater Bake. It runs in HereLiesAz/workflows (about ten minutes per 20 photos); " +
                    "Refresh Art after it finishes to see updated status."
            } catch (e: Exception) {
                bakeMessage = dispatchFailure("Theater Bake", e)
            } finally {
                bakeBusy = false
            }
        }
    }

    fun stageSelectedForRemoval() {
        if (selectedArtworkIds.isEmpty()) return

        val byId = artworkInventory.associateBy { it.id }
        val targets = selectedArtworkIds.mapNotNull(byId::get)
        if (targets.isEmpty()) {
            selectedArtworkIds = emptySet()
            return
        }

        stageArtworkRemoval(targets)
        selectedArtworkIds = emptySet()
        artMessage = "Local uploads discarded; repository removals await Submit All."
    }

    /** Discard local uploads and stage remote removals; never upload and delete the same ID. */
    private fun stageArtworkRemoval(targets: List<ArtworkItem>) {
        val ids = targets.mapTo(linkedSetOf()) { it.id }
        val removedUploads = draft.uploads.filter { it.id in ids }
        val removals = draft.removals.toMutableMap()
        targets.filter { it.remotePresent }.forEach { item ->
            removals[item.id] = StagedRemoval(
                id = item.id,
                sourceFilename = item.sourceFilename,
                sourceIsSymlink = item.sourceIsSymlink,
            )
        }

        persistDraft(
            draft.copy(
                metaUpdates = draft.metaUpdates.filterKeys { it !in ids },
                bandUpdates = draft.bandUpdates.filterKeys { it !in ids },
                uploads = draft.uploads.filterNot { it.id in ids },
                removals = removals,
            ),
        )
        removedUploads.forEach { File(it.localPath).delete() }
        meta = meta.filterKeys { it !in ids }
        paintings = paintings?.filterNot { it.id in ids }
    }

    /** Stage reversible visibility changes without deleting source files or bake outputs. */
    fun stageArtworkVisibility(ids: Set<String>, disabled: Boolean) {
        if (submitBusy) return
        val currentIds = artworkInventory.mapTo(hashSetOf()) { it.id }
        val changes = ids.filter { it in currentIds && it !in draft.removals }.associateWith { id ->
            (draft.metaUpdates[id] ?: meta[id] ?: PaintingMeta()).copy(disabled = disabled)
        }
        if (changes.isEmpty()) return
        persistDraft(draft.copy(metaUpdates = draft.metaUpdates + changes))
        meta = meta + changes
        val message = if (disabled) "Staged disable; source and bake retained." else "Staged enable."
        if (selectedArtwork != null) editorMessage = message else artMessage = message
    }

    fun startDedupPolling() {
        if (dedupPollingJob?.isActive == true) return
        dedupPollStep = 0
        dedupPollingJob = viewModelScope.launch {
            while (true) {
                try { pollDedupStatus() }
                catch (e: CancellationException) { throw e }
                catch (error: Exception) {
                    dedupFailure = true
                    dedupBusy = false
                    dedupExpectedRequestId = null
                    dedupMessage = "Central dedup report unavailable: " + (error.message ?: "unknown error") +
                        ". Check Actions read access to HereLiesAz/workflows."
                }

                val delayMs = when (dedupPollStep) {
                    0 -> 5_000L
                    1 -> 10_000L
                    else -> 20_000L
                }
                dedupPollStep = (dedupPollStep + 1).coerceAtMost(2)
                delay(delayMs)
            }
        }
    }

    fun stopDedupPolling() {
        dedupPollingJob?.cancel()
        dedupPollingJob = null
    }

    fun scanForDuplicates() {
        if (dedupBusy) return

        val requestId = UUID.randomUUID().toString()
        dedupExpectedRequestId = requestId
        dedupRequestedAt = android.os.SystemClock.elapsedRealtime()
        dedupBusy = true
        dedupFailure = false
        dedupMessage =
            if (dedupReport == null) {
                "Queueing dedup scan…"
            } else {
                "Queueing a newer dedup scan. Showing the latest completed report meanwhile."
            }

        viewModelScope.launch {
            try {
                repo.dispatchDedupScan(requestId)
                stopDedupPolling()
                startDedupPolling()
            } catch (e: Exception) {
                dedupExpectedRequestId = null
                dedupBusy = false
                dedupFailure = true
                dedupMessage = dispatchFailure("the dedup scan", e)
            }
        }
    }

    private suspend fun pollDedupStatus() {
        val expected = dedupExpectedRequestId
        if (expected != null) {
            val snapshot = repo.loadRequestedDedupReport(expected)
            if (snapshot != null) {
                if (dedupExpectedRequestId != expected) return
                showDedupSnapshot(snapshot)
                dedupExpectedRequestId = null
                dedupBusy = false
                dedupFailure = false
                dedupMessage = dedupSummary(dedupReport)
            } else if (android.os.SystemClock.elapsedRealtime() - dedupRequestedAt >= 45 * 60_000L) {
                dedupExpectedRequestId = null
                dedupBusy = false
                dedupFailure = true
                dedupMessage = "No matching central dedup report arrived. Check the central workflow and rescan."
            } else {
                dedupBusy = true
                dedupFailure = false
                dedupMessage = "Waiting for this request's report in HereLiesAz/workflows…"
            }
            return
        }
        val runs = repo.listDedupRuns()
        if (dedupExpectedRequestId != null) return
        val successful = runs.filter { it.status == "completed" && it.conclusion == "success" }
        if (successful.firstOrNull()?.id != dedupDisplayedRunId) {
            repo.latestAvailableDedupReport(successful)?.let { snapshot ->
                if (dedupExpectedRequestId == null && snapshot.runId != dedupDisplayedRunId) showDedupSnapshot(snapshot)
            }
        }
        if (dedupExpectedRequestId != null) return
        val latest = runs.firstOrNull()
        dedupBusy = false
        when {
            latest == null -> {
                dedupFailure = false
                dedupMessage = "No central dedup scans have run yet."
            }
            latest.status != "completed" -> {
                dedupFailure = false
                dedupMessage = "Central scan is ${latest.status}; showing the last available report."
            }
            latest.conclusion != "success" -> {
                dedupFailure = true
                dedupMessage = "Central scan ended: ${latest.conclusion ?: "unknown"}. Showing the last available report."
            }
            else -> {
                dedupFailure = false
                dedupMessage = if (dedupReport == null) "No retained central dedup report. Start a new scan." else dedupSummary(dedupReport)
            }
        }
    }

    private fun showDedupSnapshot(snapshot: DedupReportSnapshot) {
        dedupDisplayedRunId = snapshot.runId
        dedupReport = snapshot.report
    }

    private fun dedupSummary(report: DedupReport?): String {
        report ?: return "No dedup report is available yet."
        return "Latest completed scan: " +
            report.exactCount + " exact, " +
            report.compressedCount + " compressed-copy, and " +
            report.similarCount + " similar-image pair" +
            (if (report.similarCount == 1) "" else "s") + "."
    }

    fun stageDedupRemoval(image: DedupImage) {
        val alreadyStaged = image.id in draft.removals
        val removal = StagedRemoval(
            id = image.id,
            sourceFilename = image.filename,
            sourceIsSymlink = image.sourceIsSymlink,
        )
        persistDraft(
            draft.copy(
                removals = draft.removals + (image.id to removal),
            ),
        )
        meta = meta - image.id
        paintings = paintings?.filterNot { it.id == image.id }
        dedupMessage =
            if (alreadyStaged) {
                image.id + " is already queued for deletion."
            } else {
                "Staged " + image.id + " for deletion. Nothing is deleted until Submit All."
            }
    }

    fun undoDedupRemoval(image: DedupImage) {
        if (image.id !in draft.removals) {
            dedupMessage = image.id + " is not queued for deletion."
            return
        }

        persistDraft(
            draft.copy(
                removals = draft.removals - image.id,
            ),
        )
        dedupMessage =
            "Unstaged " + image.id + ". It will not be deleted when Submit All is pressed."
        refreshPaintings()
    }

    fun stageAllSuggestedDuplicates() {
        val report = dedupReport ?: return
        val imagesById = buildMap {
            report.pairs.forEach { pair ->
                put(pair.left.id, pair.left)
                put(pair.right.id, pair.right)
            }
        }
        val ids = report.pairs
            .asSequence()
            .filter { it.kind == DedupKind.Exact || it.kind == DedupKind.Compressed }
            .mapNotNull { it.suggestedRemoveId }
            .distinct()
            .filter { it !in draft.removals }
            .toList()

        if (ids.isEmpty()) {
            dedupMessage = "No new duplicate-removal suggestions to stage."
            return
        }

        var next = draft
        ids.forEach { id ->
            val image = imagesById[id] ?: return@forEach
            next = next.copy(
                removals = next.removals + (
                    id to StagedRemoval(
                        id = id,
                        sourceFilename = image.filename,
                        sourceIsSymlink = image.sourceIsSymlink,
                    )
                ),
            )
        }
        persistDraft(next)
        val idSet = ids.toSet()
        meta = meta.filterKeys { it !in idSet }
        paintings = paintings?.filterNot { it.id in idSet }
        dedupMessage =
            "Staged " + ids.size + " suggested duplicate" +
                (if (ids.size == 1) "" else "s") +
                " for deletion. Review the draft, then Submit All."
    }

    fun selectPainting(item: ArtworkItem) {
        selectedArtwork = item
        editorMessage = null
        removalStaged = item.id in draft.removals
        bandPreviews.forEach { runCatching { it.bitmap.recycle() } }
        bandPreviews = emptyList()
        bandHidden = emptySet()
        theaterMeta = null

        val x = draft.metaUpdates[item.id] ?: meta[item.id] ?: PaintingMeta()
        paintingForm = PaintingForm(
            title = x.title,
            description = x.description,
            tags = x.tags.joinToString(", "),
            forSale = x.forSale,
            price = x.price
                ?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }
                .orEmpty(),
            currency = x.currency,
        )
    }

    fun closePainting() {
        selectedArtwork = null
        editorMessage = null
        removalStaged = false
        bandPreviews.forEach { runCatching { it.bitmap.recycle() } }
        bandPreviews = emptyList()
        theaterMeta = null
    }

    fun savePainting() {
        val item = selectedArtwork ?: return
        val id = item.id
        if (paintingForm.forSale && paintingForm.price.isBlank()) {
            editorMessage = "Marked “for sale” needs a price."
            return
        }
        val price = paintingForm.price.toDoubleOrNull()
        if (paintingForm.forSale && (price == null || price < 0)) {
            editorMessage = "Price must be a non-negative number."
            return
        }

        val entry = PaintingMeta(
            title = paintingForm.title.trim(),
            description = paintingForm.description.trim(),
            tags = paintingForm.tags.split(',').map { it.trim() }.filter { it.isNotBlank() },
            forSale = paintingForm.forSale,
            price = if (paintingForm.forSale) price else null,
            currency = paintingForm.currency.trim().uppercase().ifBlank { "USD" },
            disabled = (draft.metaUpdates[id] ?: meta[id])?.disabled == true,
        )
        persistDraft(
            draft.copy(
                metaUpdates = draft.metaUpdates + (id to entry),
                removals = draft.removals - id,
            ),
        )
        meta = meta + (id to entry)
        removalStaged = false
        editorMessage = "Staged. Nothing has been sent to GitHub yet."
    }

    fun removePainting() {
        if (submitBusy) return
        val item = selectedArtwork ?: return
        stageArtworkRemoval(listOf(item))
        if (!item.remotePresent) {
            closePainting()
            return
        }
        removalStaged = true
        editorMessage = "Removal staged. Nothing will be deleted from GitHub until Submit All."
    }

    fun chooseUris(uris: List<Uri>) {
        chosenUris = uris
        addMessage = null
    }

    fun uploadChosen(resolver: ContentResolver) {
        if (chosenUris.isEmpty()) return

        busy = true
        addMessage = "Copying photos into the local draft…"
        viewModelScope.launch {
            try {
                val files = chosenUris.map { uri ->
                    val name = displayName(resolver, uri) ?: "photo"
                    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: error("Could not read $name")
                    PickedFile(name, bytes)
                }
                val next = draftStore.stageUploads(draft, files)
                persistDraft(next)
                artworkFactsJob?.cancel()
                artworkFactsJob = null
                artworkFacts = emptyMap()
                chosenUris = emptyList()
                addMessage =
                    "Staged " + files.size + " photo" +
                        (if (files.size == 1) "" else "s") +
                        ". Nothing has been uploaded yet."
            } catch (e: Exception) {
                addMessage = e.message ?: "Could not stage the selected photos."
            } finally {
                busy = false
            }
        }
    }

    fun loadSite() {
        if (siteContent != null) return
        draft.siteContent?.let {
            siteContent = it
            return
        }
        viewModelScope.launch {
            siteContent = runCatching { repo.loadSiteContent() }.getOrDefault(SiteContent())
        }
    }

    fun setSite(x: SiteContent) {
        siteContent = x
        if (siteMessage?.startsWith("Staged") == true) siteMessage = null
    }

    fun saveSite() {
        val x = siteContent ?: return
        persistDraft(draft.copy(siteContent = x))
        siteMessage = "Staged. Nothing has been sent to GitHub yet."
    }

    fun loadBands() {
        val item = selectedArtwork ?: return
        if (!item.baked) {
            bandMessage = "This source photo has not been baked into the live theater yet."
            return
        }
        if (bandLoading || bandPreviews.isNotEmpty()) return

        bandLoading = true
        bandMessage = "Loading layers…"
        viewModelScope.launch {
            try {
                val t = repo.fetchTheaterMeta(item.id)
                    ?: error("This painting has no theater metadata.")
                val remoteHidden = repo.loadBandOverrides()[item.id].orEmpty()
                val hidden = draft.bandUpdates[item.id] ?: remoteHidden
                theaterMeta = t
                bandHidden = hidden
                bandPreviews = repo.buildBandPreviews(item.id, t, hidden)
                bandMessage = if (item.id in draft.bandUpdates) {
                    "These layer changes are staged locally."
                } else {
                    null
                }
            } catch (e: Exception) {
                bandMessage = e.message
            } finally {
                bandLoading = false
            }
        }
    }

    fun toggleBand(index: Int) {
        bandHidden = bandHidden.toMutableSet().apply {
            if (!add(index)) remove(index)
        }
        bandPreviews = bandPreviews.map { it.copy(hidden = it.index in bandHidden) }
        if (bandMessage?.startsWith("Staged") == true) bandMessage = null
    }

    fun saveBands() {
        val id = selectedArtwork?.id ?: return
        if (bandPreviews.isNotEmpty() && bandHidden.size >= bandPreviews.size) {
            bandMessage = "At least one layer must stay visible."
            return
        }
        persistDraft(
            draft.copy(
                bandUpdates = draft.bandUpdates + (id to bandHidden),
                removals = draft.removals - id,
            ),
        )
        removalStaged = false
        bandMessage = "Staged. Nothing has been sent to GitHub yet."
    }

    fun submitChanges() {
        val toSubmit = draft
        if (toSubmit.isEmpty || submitBusy) return

        submitBusy = true
        submitMessage =
            "Submitting " + toSubmit.changeCount + " staged change" +
                (if (toSubmit.changeCount == 1) "" else "s") +
                " as one Git commit…"

        viewModelScope.launch {
            try {
                val uploads = toSubmit.uploads.associate { staged ->
                    staged.id to draftStore.readUpload(staged)
                }
                val result = repo.submitDraft(toSubmit, uploads)

                draftStore.clear(toSubmit)
                draft = AdminDraft()
                selectedArtworkIds = emptySet()
                removalStaged = false
                dedupReport = null
                dedupDisplayedRunId = null

                unpublishedChanges = true
                submitMessage = if (result.dispatchWarnings.isEmpty()) {
                    "Submitted " + toSubmit.changeCount +
                        " changes in one staging commit. Nothing is live until Publish Site."
                } else {
                    "Submitted in one staging commit. " +
                        result.dispatchWarnings.joinToString(" ") +
                        " Nothing is live until Publish Site."
                }

                siteContent = null
                closePainting()
                refreshPaintings()
                if (tab == AdminTab.Site) loadSite()
            } catch (e: Exception) {
                submitMessage =
                    (e.message ?: "Submit failed.") +
                        " Your staged changes are still saved on this device."
            } finally {
                submitBusy = false
            }
        }
    }

    fun refreshUnpublishedState() {
        if (!authenticated) return
        viewModelScope.launch {
            unpublishedChanges = runCatching { repo.hasUnpublishedChanges() }
                .getOrDefault(unpublishedChanges)
        }
    }

    fun publishSite() {
        if (publishBusy) return
        if (!draft.isEmpty) {
            publishFailure = true
            publishMessage = "Submit the local staged changes first; Publish Site only publishes submitted changes."
            return
        }

        publishBusy = true
        publishFailure = false
        val requestId = UUID.randomUUID().toString()
        publishMessage = "Queueing publication…"

        viewModelScope.launch {
            try {
                repo.publishSite(requestId)
            } catch (e: Exception) {
                publishBusy = false
                publishFailure = true
                publishMessage = dispatchFailure("publication", e)
                return@launch
            }

            publishPollingJob?.cancel()
            publishPollingJob = viewModelScope.launch poll@{
                var step = 0
                while (true) {
                    val runs = runCatching { repo.listPublishRuns() }
                        .getOrElse { error ->
                            publishBusy = false
                            publishFailure = true
                            publishMessage =
                                "Could not check publication status: " +
                                    (error.message ?: "unknown error")
                            return@poll
                        }

                    val run = runs.firstOrNull { it.displayTitle.contains(requestId) }
                    if (run == null) {
                        publishMessage = "Publication is queued; waiting for GitHub Actions to start it…"
                    } else if (run.status != "completed") {
                        publishMessage =
                            when (run.status) {
                                "queued" -> "Publication is queued."
                                "in_progress" -> "Publishing staged changes…"
                                else -> "Publication is " + run.status + "."
                            }
                    } else if (run.conclusion == "success") {
                        publishBusy = false
                        publishFailure = false
                        publishMessage = "Publication completed successfully."
                        refreshUnpublishedState()
                        refreshPaintings()
                        return@poll
                    } else {
                        publishBusy = false
                        publishFailure = true
                        publishMessage =
                            "Publication failed: " +
                                (run.conclusion ?: "unknown failure") +
                                ". The submitted staging changes were kept and can be published again."
                        return@poll
                    }

                    val delayMs = when (step) {
                        0 -> 5_000L
                        1 -> 10_000L
                        else -> 20_000L
                    }
                    step = (step + 1).coerceAtMost(2)
                    delay(delayMs)
                }
            }
        }
    }

    fun discardDraft() {
        val old = draft
        if (old.isEmpty || submitBusy) return
        draftStore.clear(old)
        draft = AdminDraft()
        selectedArtworkIds = emptySet()
        submitMessage = "Discarded local staged changes."
        siteContent = null
        closePainting()
        if (authenticated) refreshPaintings()
        if (tab == AdminTab.Site) loadSite()
    }

    suspend fun bitmap(url: String, maxDimension: Int = 1024): Bitmap? =
        repo.loadBitmap(url, maxDimension)

    fun artworkUrl(item: ArtworkItem): String = repo.artworkUrl(item)
    fun dedupImageUrl(image: DedupImage): String = repo.dedupImageUrl(image)
    fun paintingUrl(id: String): String = repo.paintingUrl(id)
    fun depthUrl(): String? = theaterMeta?.let { repo.depthUrl(it.depthFile) }

    /** A readable reason for a failed workflow dispatch; the raw message is an API path and status. */
    private fun dispatchFailure(what: String, e: Exception): String {
        val reason = when ((e as? GitHubApiException)?.status) {
            401 -> "GitHub rejected the token. Open Settings and save a valid one."
            403 -> "The token is not allowed to run workflows. It needs Actions: Read and write on this repository."
            404 -> "GitHub could not find that workflow on the main branch."
            422 -> "GitHub refused the request (the workflow may not accept these inputs): " + (e.message ?: "")
            0 -> e.message ?: "No connection to GitHub."
            else -> e.message ?: "unknown error"
        }
        return "Could not queue $what: $reason"
    }

    private fun persistDraft(next: AdminDraft) {
        draft = next
        draftStore.save(next)
        submitMessage = null
    }

    private fun displayName(resolver: ContentResolver, uri: Uri): String? {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val column = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && c.moveToFirst()) return c.getString(column)
        }
        return uri.lastPathSegment
    }
}
