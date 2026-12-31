package com.hereliesaz.admin

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Mirrors src/tokens.css (--ink, --field); scripts/verify-tokens.mjs fails the
// build if they drift. Bone ink on black, no hues: failure and success are
// marked with a glyph and a rule style (see StatusText, DangerButton), not colour.
private val Ink = Color(0xFFF4F0E6)
private val Void = Color(0xFF000000)
private val Panel = Void
private val Danger = Void
private val DangerInk = Ink
private val Good = Ink

@Composable fun HereLiesAzAdminTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(primary = Ink, onPrimary = Void, background = Void, onBackground = Ink, surface = Panel, onSurface = Ink, error = DangerInk),
        typography = MaterialTheme.typography.copy(
            bodyLarge = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            bodyMedium = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            labelLarge = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
            titleLarge = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace),
            titleMedium = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
        ),
        // Square corners, like the web admin; Material3's pills and 28 dp dialogs
        // are not part of this design (AESTHETIC.md §3).
        shapes = Shapes(
            extraSmall = RoundedCornerShape(0.dp),
            small = RoundedCornerShape(0.dp),
            medium = RoundedCornerShape(0.dp),
            large = RoundedCornerShape(0.dp),
            extraLarge = RoundedCornerShape(0.dp),
        ),
        content = content,
    )
}

/** The same names the web admin's tabs use. */
private fun tabLabel(tab: AdminTab): String = when (tab) {
    AdminTab.Art -> "paintings"
    AdminTab.Add -> "add"
    else -> tab.name.lowercase()
}

@Composable fun AdminApp(vm: AdminViewModel = viewModel()) {
    var confirmDiscard by remember { mutableStateOf(false) }
    BackHandler(enabled = vm.authenticated && (vm.selectedArtwork != null || vm.multiSelectionActive || vm.tab != AdminTab.Art)) {
        when {
            vm.tab != AdminTab.Art -> vm.tab = AdminTab.Art
            vm.selectedArtwork != null -> vm.closePainting()
            vm.multiSelectionActive -> vm.clearArtworkSelection()
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard staged changes?") },
            text = { Text("This only discards the local draft. Nothing has been submitted to GitHub yet.") },
            confirmButton = {
                DangerButton({
                    confirmDiscard = false
                    vm.discardDraft()
                }) { Text("discard") }
            },
            dismissButton = {
                TextButton({ confirmDiscard = false }) { Text("keep") }
            },
        )
    }

    vm.availableUpdate?.let { update ->
        AlertDialog(
            onDismissRequest = vm::dismissUpdate,
            title = { Text("Update available") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(update.name.ifBlank { update.tag })
                    Text("Installed: " + BuildConfig.VERSION_NAME + "   Available: " + update.version)
                    if (update.notes.isNotBlank()) Text(update.notes.take(900))
                    vm.updateMessage?.let { StatusText(it) }
                }
            },
            confirmButton = {
                Button(onClick = vm::downloadAndInstallUpdate, enabled = !vm.updateBusy) {
                    Text(if (vm.updateBusy) "working…" else "install update")
                }
            },
            dismissButton = {
                TextButton(onClick = vm::dismissUpdate, enabled = !vm.updateBusy) { Text("later") }
            },
        )
    }

    if (!vm.authenticated) {
        Surface(Modifier.fillMaxSize().safeDrawingPadding(), color = Void) {
            TokenScreen(vm, Modifier.padding(16.dp))
        }
        return
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        containerColor = Void,
        topBar = {
            Column(Modifier.background(Void)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AdminTab.entries.forEach { item ->
                        if (vm.tab == item) {
                            Button({ vm.tab = item; if (item == AdminTab.Site) vm.loadSite() }) {
                                Text(tabLabel(item))
                            }
                        } else {
                            OutlinedButton({ vm.tab = item; if (item == AdminTab.Site) vm.loadSite() }) {
                                Text(tabLabel(item))
                            }
                        }
                    }
                }

                if (vm.pendingCount > 0) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            vm.pendingCount.toString() + " staged",
                            modifier = Modifier.weight(1f),
                            color = Good,
                        )
                        TextButton(
                            onClick = { confirmDiscard = true },
                            enabled = !vm.submitBusy,
                        ) {
                            Text("discard")
                        }
                        Button(
                            onClick = vm::submitChanges,
                            enabled = !vm.submitBusy,
                        ) {
                            Text(if (vm.submitBusy) "submitting…" else "submit all")
                        }
                    }
                }

                if (vm.unpublishedChanges || vm.publishBusy) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            if (vm.publishBusy) "publication in progress" else "submitted changes are not live",
                            modifier = Modifier.weight(1f),
                            color = if (vm.publishFailure) DangerInk else Ink.copy(alpha = 0.75f),
                        )
                        Button(
                            onClick = vm::publishSite,
                            enabled = !vm.publishBusy && vm.pendingCount == 0,
                        ) {
                            Text(if (vm.publishBusy) "publishing…" else "publish site")
                        }
                    }
                }

                vm.submitMessage?.let {
                    StatusText(it, Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                }
                vm.publishMessage?.let {
                    Text(
                        it,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        color = if (vm.publishFailure) DangerInk else Ink.copy(alpha = 0.78f),
                    )
                }
                HorizontalDivider(color = Ink.copy(alpha = 0.18f))
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp)) {
            when (vm.tab) {
                AdminTab.Art -> PaintingsScreen(vm)
                AdminTab.Dedup -> DedupScreen(vm)
                AdminTab.Add -> AddPaintingScreen(vm)
                AdminTab.Site -> SiteContentScreen(vm)
                AdminTab.Settings -> TokenScreen(vm)
                AdminTab.Photos -> PhotoAutomationScreen()
            }
        }
    }
}

@Composable private fun TokenScreen(vm: AdminViewModel, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("GitHub access", style = MaterialTheme.typography.titleLarge)
        Text("Save a gh_token for HereLiesAz/hereliesaz.github.io with Contents: Read and write and Actions: Read and write. It persists on this device encrypted with Android Keystore. The app never borrows GitHub Actions credentials.")
        OutlinedTextField(
            vm.tokenInput,
            { vm.tokenInput = it },
            label = { Text("gh_token") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(vm::verifyAndSaveToken, enabled = vm.tokenInput.isNotBlank() && !vm.busy) {
                Text(if (vm.busy) "checking…" else "save & verify")
            }
            if (vm.authenticated || vm.tokenInput.isNotBlank()) {
                DangerButton(vm::clearToken, !vm.busy) { Text("clear token") }
            }
        }
        vm.authMessage?.let { StatusText(it) }

        HorizontalDivider(color = Ink.copy(alpha = 0.18f))
        Text("App updates", style = MaterialTheme.typography.titleMedium)
        Text("The app automatically checks the latest GitHub Release when it starts.", color = Ink.copy(alpha = 0.65f))
        OutlinedButton(onClick = { vm.checkForUpdates(silent = false) }, enabled = !vm.updateBusy) {
            Text(if (vm.updateBusy) "checking…" else "check for updates")
        }
        vm.updateMessage?.let { StatusText(it) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun PaintingsScreen(vm: AdminViewModel) {
    vm.selectedArtwork?.let {
        PaintingEditorScreen(vm, it)
        return
    }

    var confirmBulkBake by remember { mutableStateOf(false) }
    if (confirmBulkBake) {
        val count = vm.selectedBakeIds.size
        AlertDialog(
            onDismissRequest = { confirmBulkBake = false },
            title = { Text("Bake $count source photos?") },
            text = {
                Text(
                    "This queues the selected unbaked photos for Paper Theater processing on GitHub Actions. Model quotas may apply.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmBulkBake = false
                        vm.bakeSelected()
                    },
                    enabled = count > 0 && !vm.bakeBusy,
                ) { Text("queue bake") }
            },
            dismissButton = {
                TextButton({ confirmBulkBake = false }) { Text("cancel") }
            },
        )
    }

    var confirmBulkRemove by remember { mutableStateOf(false) }
    if (confirmBulkRemove) {
        val count = vm.selectedArtworkIds.size
        AlertDialog(
            onDismissRequest = { confirmBulkRemove = false },
            title = { Text("Stage $count for deletion?") },
            text = {
                Text(
                    "Local draft uploads will be discarded. Repository photos are queued for deletion until Submit All.",
                )
            },
            confirmButton = {
                DangerButton({
                    confirmBulkRemove = false
                    vm.stageSelectedForRemoval()
                }) {
                    Text("stage deletion")
                }
            },
            dismissButton = {
                TextButton({ confirmBulkRemove = false }) { Text("cancel") }
            },
        )
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Art (" + (if (vm.paintings == null) "…" else "${vm.visibleArtwork.size}/${vm.artworkInventory.size}") + ")",
                style = MaterialTheme.typography.titleLarge,
            )
            OutlinedButton(
                vm::refreshPaintings,
                enabled = vm.paintings != null && !vm.multiSelectionActive,
            ) {
                Text(if (vm.paintings == null) "refreshing…" else "refresh")
            }
        }

        if (vm.multiSelectionActive) {
            Column(
                Modifier.fillMaxWidth().background(Panel).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        vm.selectedArtworkIds.size.toString() + " selected",
                        modifier = Modifier.weight(1f),
                        color = Good,
                    )
                    TextButton(vm::clearArtworkSelection) { Text("clear") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { confirmBulkBake = true },
                        enabled = vm.selectedBakeIds.isNotEmpty() && !vm.bakeBusy,
                    ) {
                        Text(if (vm.bakeBusy) "queueing…" else "bake " + vm.selectedBakeIds.size + " unbaked")
                    }
                    OutlinedButton({ vm.stageArtworkVisibility(vm.selectedArtworkIds, true) }, enabled = !vm.submitBusy) { Text("disable") }
                    OutlinedButton({ vm.stageArtworkVisibility(vm.selectedArtworkIds, false) }, enabled = !vm.submitBusy) { Text("enable") }
                    DangerButton({ confirmBulkRemove = true }, !vm.submitBusy) { Text("delete selected") }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Text(
            if (vm.multiSelectionActive) {
                "Tap photos to add or remove them from the selection."
            } else {
                "Long-press a photo to start multi-selection."
            },
            color = Ink.copy(alpha = 0.65f),
        )

        vm.artMessage?.let {
            Spacer(Modifier.height(6.dp))
            StatusText(it)
        }
        vm.bakeMessage?.let {
            Spacer(Modifier.height(6.dp))
            StatusText(it)
        }
        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            vm.filter,
            { vm.filter = it },
            label = { Text("filter") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BakeStatusFilter.entries.forEach { status ->
                FilterChip(
                    selected = vm.bakeStatusFilter == status,
                    enabled = vm.bakeStatusKnown || status == BakeStatusFilter.All,
                    onClick = { vm.bakeStatusFilter = status },
                    label = {
                        Text(when (status) {
                            BakeStatusFilter.All -> "all"
                            BakeStatusFilter.Baked -> "baked"
                            BakeStatusFilter.NotBaked -> "not baked"
                        })
                    },
                )
            }
        }

        var showFilters by remember { mutableStateOf(false) }
        OutlinedButton({ showFilters = !showFilters }) {
            Text("${vm.artworkState.label} · ${vm.artworkShape.label} · ${vm.artworkSort.label} ${if (vm.artworkDescending) "↓" else "↑"}")
        }
        if (showFilters) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ArtworkState.entries.forEach { state ->
                    FilterChip(selected = vm.artworkState == state, onClick = { vm.artworkState = state }, label = { Text(state.label) })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ArtworkShape.entries.forEach { shape ->
                    FilterChip(selected = vm.artworkShape == shape, onClick = { vm.artworkShape = shape }, label = { Text(shape.label) })
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ArtworkSort.entries.forEach { sort ->
                    FilterChip(selected = vm.artworkSort == sort, onClick = {
                        if (vm.artworkSort == sort) vm.artworkDescending = !vm.artworkDescending
                        else { vm.artworkSort = sort; vm.artworkDescending = false }
                    }, label = { Text(sort.label + if (vm.artworkSort == sort) (if (vm.artworkDescending) " ↓" else " ↑") else "") })
                }
                OutlinedButton({ vm.artworkDescending = !vm.artworkDescending }) { Text("reverse") }
            }
        }
        val needsFacts = vm.artworkShape != ArtworkShape.All || vm.artworkSort in setOf(ArtworkSort.Pixels, ArtworkSort.Date, ArtworkSort.Ratio)
        LaunchedEffect(needsFacts, vm.paintings, vm.draft.uploads) {
            if (needsFacts) vm.loadArtworkFacts()
        }
        if (needsFacts && vm.artworkFactsBusy) Text("Reading photo metadata…")
        if (needsFacts && !vm.artworkFactsBusy && vm.artworkInventory.any { item ->
            val facts = vm.artworkFacts[item.id]
            (vm.artworkShape != ArtworkShape.All && facts?.ratio == null) ||
                when (vm.artworkSort) {
                    ArtworkSort.Ratio -> facts?.ratio == null
                    ArtworkSort.Pixels -> facts?.pixels == null
                    ArtworkSort.Date -> facts?.date == null
                    else -> false
                }
        }) Text("Some photos have unknown metadata; unknown sort values appear last.", color = Ink.copy(alpha = 0.6f))
        val visible = vm.visibleArtwork
        if (visible.isEmpty() && vm.paintings != null && !vm.artworkFactsBusy) Text("No artwork matches these filters.")

        LazyVerticalGrid(
            columns = GridCells.Adaptive(132.dp),
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(visible, key = { it.id }) { item ->
                val selected = item.id in vm.selectedArtworkIds
                Column(
                    Modifier
                        .background(if (selected) Good.copy(alpha = 0.12f) else Panel)
                        .border(
                            width = if (selected) 2.dp else 0.dp,
                            color = if (selected) Good else Color.Transparent,
                        )
                        .combinedClickable(
                            onClick = {
                                if (vm.multiSelectionActive) {
                                    vm.toggleArtworkSelection(item)
                                } else {
                                    vm.selectPainting(item)
                                }
                            },
                            onLongClick = {
                                vm.toggleArtworkSelection(item)
                            },
                        )
                        .padding(6.dp),
                ) {
                    NetworkImage(
                        vm.artworkUrl(item),
                        vm,
                        Modifier.fillMaxWidth().aspectRatio(1f),
                    )
                    Text(vm.meta[item.id]?.title?.ifBlank { item.id } ?: item.id)
                    if (selected) {
                        Text("selected", color = Good)
                    } else {
                        Text(
                            buildList {
                                add(if (!vm.bakeStatusKnown) "bake unknown" else if (item.baked) "baked" else "not baked")
                                add(when (item.live) { true -> "live"; false -> "not live"; null -> "live unknown" })
                                if (vm.isArtworkStaged(item.id)) add("staged")
                                if (item.uploaded == true) add("uploaded")
                                if (vm.meta[item.id]?.disabled == true) add("disabled")
                            }.joinToString(" · "),
                            color = Ink.copy(alpha = 0.7f),
                        )
                    }
                    if (vm.meta[item.id]?.forSale == true) Text("for sale", color = Good)
                }
            }
        }
    }
}

@Composable private fun PaintingEditorScreen(vm: AdminViewModel, item: ArtworkItem) {
    val id = item.id
    var showBands by remember(id) { mutableStateOf(false) }
    var confirmRemove by remember(id) { mutableStateOf(false) }
    val form = vm.paintingForm

    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove $id?") },
            text = { Text(if (item.remotePresent) "This stages the repository removal until Submit All; any local replacement is discarded." else "Discard this local draft upload?") },
            confirmButton = {
                DangerButton({ confirmRemove = false; vm.removePainting() }) { Text("remove") }
            },
            dismissButton = { TextButton({ confirmRemove = false }) { Text("cancel") } },
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(id, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            OutlinedButton(vm::closePainting) { Text("close") }
        }

        NetworkImage(vm.artworkUrl(item), vm, Modifier.fillMaxWidth().height(380.dp))
        Text(
            if (!item.remotePresent) "local staged upload" else if (!vm.bakeStatusKnown) "bake status unavailable" else if (item.baked) "baked" else "source photo — not yet in the theater manifest",
            color = if (item.baked) Good else Ink.copy(alpha = 0.6f),
        )

        OutlinedTextField(
            form.title,
            { vm.paintingForm = form.copy(title = it) },
            label = { Text("Title") },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            form.description,
            { vm.paintingForm = form.copy(description = it) },
            label = { Text("Description") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            form.tags,
            { vm.paintingForm = form.copy(tags = it) },
            label = { Text("Tags (comma-separated)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(form.forSale, { vm.paintingForm = form.copy(forSale = it) })
            Text("For sale")
        }
        if (form.forSale) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    form.price,
                    { vm.paintingForm = form.copy(price = it) },
                    label = { Text("Price") },
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    form.currency,
                    { vm.paintingForm = form.copy(currency = it) },
                    label = { Text("Currency") },
                    modifier = Modifier.width(120.dp),
                )
            }
        }

        Text("Depth layers", style = MaterialTheme.typography.titleMedium)
        if (item.baked) {
            OutlinedButton({
                showBands = !showBands
                if (showBands) vm.loadBands()
            }) {
                Text(if (showBands) "hide layer editor" else "edit layers")
            }
            if (showBands) BandEditor(vm, id)
        } else {
            Text("No depth layers yet. This source photo becomes editable here after its theater bake is published.", color = Ink.copy(alpha = 0.6f))
        }

        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(vm::savePainting, enabled = !vm.busy && !vm.removalStaged && !vm.submitBusy) {
                Text("stage details")
            }
            val disabled = vm.meta[id]?.disabled == true
            OutlinedButton({ vm.stageArtworkVisibility(setOf(id), !disabled) }, enabled = !vm.busy && !vm.removalStaged && !vm.submitBusy) {
                Text(if (disabled) "enable" else "disable")
            }
            DangerButton({ confirmRemove = true }, !vm.busy && !vm.removalStaged && !vm.submitBusy) {
                Text(if (vm.removalStaged) "removal staged" else "delete")
            }
        }

        vm.editorMessage?.let { StatusText(it) }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable private fun BandEditor(vm: AdminViewModel, id: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (vm.bandLoading) Text("loading layers…")
        vm.theaterMeta?.let {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    NetworkImage(vm.paintingUrl(id), vm, Modifier.fillMaxWidth().height(220.dp))
                    Text("painting", color = Ink.copy(alpha = 0.6f))
                }
                Column(Modifier.weight(1f)) {
                    vm.depthUrl()?.let { url ->
                        NetworkImage(url, vm, Modifier.fillMaxWidth().height(220.dp))
                    }
                    Text("depth map", color = Ink.copy(alpha = 0.6f))
                }
            }
            Text(
                "Each tile is one depth layer, darkest/farthest first. Hidden layers fold into a visible neighbor instead of leaving a gap.",
                color = Ink.copy(alpha = 0.65f),
            )
        }

        vm.bandPreviews.chunked(2).forEach { bandRow ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                bandRow.forEach { band ->
                    Column(
                        Modifier.weight(1f).background(Panel).clickable { vm.toggleBand(band.index) }.padding(5.dp),
                    ) {
                        Image(
                            band.bitmap.asImageBitmap(),
                            "layer " + band.index,
                            Modifier.fillMaxWidth(),
                            contentScale = ContentScale.Fit,
                            alpha = if (band.hidden) 0.35f else 1f,
                        )
                        Text("layer " + band.index + if (band.hidden) " — hidden" else "")
                    }
                }
                if (bandRow.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        if (vm.bandPreviews.isNotEmpty()) {
            Button(vm::saveBands, enabled = !vm.busy && vm.bandHidden.size < vm.bandPreviews.size) {
                Text("stage layers")
            }
        }
        vm.bandMessage?.let { StatusText(it) }
    }
}

private enum class DedupFilter {
    All,
    Duplicates,
    Similar,
}

@Composable private fun DedupScreen(vm: AdminViewModel) {
    DisposableEffect(vm) {
        vm.startDedupPolling()
        onDispose { vm.stopDedupPolling() }
    }

    var filter by remember { mutableStateOf(DedupFilter.All) }
    val report = vm.dedupReport

    Column(
        Modifier.fillMaxSize().padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Dedup", style = MaterialTheme.typography.titleLarge)
            OutlinedButton(
                onClick = vm::scanForDuplicates,
                enabled = !vm.dedupBusy,
            ) {
                Text(if (vm.dedupBusy) "scanning…" else if (report == null) "scan" else "rescan")
            }
        }

        Text(
            "Exact copies, compressed/resized copies, and visually similar images. " +
                "Nothing is deleted here; deletions are only staged for Submit All.",
            color = Ink.copy(alpha = 0.65f),
        )

        vm.dedupMessage?.let {
            if (vm.dedupFailure) {
                Text(it, color = DangerInk)
            } else {
                StatusText(it)
            }
        }

        if (report == null) {
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = vm::scanForDuplicates,
                enabled = !vm.dedupBusy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (vm.dedupBusy) "scanning photo library…" else "scan for duplicates")
            }
            return
        }

        Text(
            report.imageCount.toString() + " images · " +
                report.exactCount + " exact · " +
                report.compressedCount + " compressed copies · " +
                report.similarCount + " similar pairs",
            color = Good,
        )

        if (report.scanErrorCount > 0) {
            Text(
                report.scanErrorCount.toString() + " image(s) could not be visually decoded; exact file matching still ran where possible.",
                color = DangerInk,
            )
        }

        if (report.exactCount + report.compressedCount > 0) {
            Button(
                onClick = vm::stageAllSuggestedDuplicates,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("stage all duplicate suggestions")
            }
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            DedupFilter.entries.forEach { option ->
                FilterChip(
                    selected = filter == option,
                    onClick = { filter = option },
                    label = {
                        Text(
                            when (option) {
                                DedupFilter.All -> "all"
                                DedupFilter.Duplicates -> "duplicates"
                                DedupFilter.Similar -> "similar"
                            },
                        )
                    },
                )
            }
        }

        val visiblePairs = report.pairs.filter { pair ->
            when (filter) {
                DedupFilter.All -> true
                DedupFilter.Duplicates ->
                    pair.kind == DedupKind.Exact || pair.kind == DedupKind.Compressed
                DedupFilter.Similar -> pair.kind == DedupKind.Similar
            }
        }

        if (visiblePairs.isEmpty()) {
            Text("No matches in this view.", color = Ink.copy(alpha = 0.6f))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(
                    items = visiblePairs,
                    key = { index, pair ->
                        pair.left.id + "::" + pair.right.id + "::" + index
                    },
                ) { _, pair ->
                    DedupPairCard(vm, pair)
                }
            }
        }
    }
}

@Composable private fun DedupPairCard(vm: AdminViewModel, pair: DedupPair) {
    val kindLabel = when (pair.kind) {
        DedupKind.Exact -> "exact duplicate"
        DedupKind.Compressed -> "compressed / resized copy"
        DedupKind.Similar -> "similar"
    }
    val certainty = String.format(java.util.Locale.US, "%.1f%%", pair.certainty)
    val suggestedRemove = pair.suggestedRemoveId

    Column(
        Modifier.fillMaxWidth().background(Panel).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(kindLabel, style = MaterialTheme.typography.titleMedium)
            Text("certainty " + certainty, color = Good)
        }

        if (pair.reasons.isNotEmpty()) {
            Text(pair.reasons.joinToString(" · "), color = Ink.copy(alpha = 0.62f))
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DedupImageCard(vm, pair.left, pair, Modifier.weight(1f))
            DedupImageCard(vm, pair.right, pair, Modifier.weight(1f))
        }

        if (suggestedRemove != null && suggestedRemove !in vm.draft.removals) {
            val image = if (pair.left.id == suggestedRemove) pair.left else pair.right
            OutlinedButton(
                onClick = { vm.stageDedupRemoval(image) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("queue suggested removal")
            }
        }
    }
}

@Composable private fun DedupImageCard(
    vm: AdminViewModel,
    image: DedupImage,
    pair: DedupPair,
    modifier: Modifier = Modifier,
) {
    val queued = image.id in vm.draft.removals
    val keep = pair.suggestedKeepId == image.id
    val remove = pair.suggestedRemoveId == image.id

    Column(
        modifier.background(Void).padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        NetworkImage(
            vm.dedupImageUrl(image),
            vm,
            Modifier.fillMaxWidth().aspectRatio(1f),
        )
        Text(image.id, maxLines = 2)

        val dimensions =
            if (image.width != null && image.height != null) {
                image.width.toString() + "×" + image.height
            } else {
                "dimensions unknown"
            }
        Text(
            dimensions + " · " + formatBytes(image.bytes),
            color = Ink.copy(alpha = 0.6f),
        )

        when {
            queued -> Text("queued for deletion", color = DangerInk)
            keep -> Text("suggested keep", color = Good)
            remove -> Text("suggested remove", color = DangerInk)
        }

        if (queued) {
            OutlinedButton(
                onClick = { vm.undoDedupRemoval(image) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("undo")
            }
        } else {
            DangerButton(
                onClick = { vm.stageDedupRemoval(image) },
            ) {
                Text("delete")
            }
        }
    }
}

private fun formatBytes(bytes: Long): String =
    when {
        bytes >= 1024L * 1024L ->
            String.format(
                java.util.Locale.US,
                "%.1f MB",
                bytes.toDouble() / (1024.0 * 1024.0),
            )
        bytes >= 1024L ->
            String.format(
                java.util.Locale.US,
                "%.0f KB",
                bytes.toDouble() / 1024.0,
            )
        else -> bytes.toString() + " B"
    }

@Composable private fun AddPaintingScreen(vm: AdminViewModel) {
    val context = LocalContext.current
    // Both pickers grant read access to the selected URIs, not the whole library.
    val onPhotosPicked: (List<Uri>) -> Unit = { uris ->
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        if (uris.isNotEmpty()) vm.chooseUris(uris)
    }
    // The platform Photo Picker includes enabled cloud providers; retain the document browser too.
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(), onPhotosPicked,
    )
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(), onPhotosPicked,
    )

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Add art", style = MaterialTheme.typography.titleLarge)
        Text("Pick one or more artwork images. They stay on this device until you tap Submit All.")
        OutlinedButton(
            { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            enabled = !vm.busy,
        ) { Text("choose photos") }
        OutlinedButton({ filePicker.launch(arrayOf("image/*")) }, enabled = !vm.busy) { Text("browse files") }
        Text(vm.chosenUris.size.toString() + " selected")
        Button(
            { vm.uploadChosen(context.contentResolver) },
            enabled = vm.chosenUris.isNotEmpty() && !vm.busy,
        ) {
            Text(if (vm.busy) "working…" else "stage " + vm.chosenUris.size)
        }
        if (vm.draft.uploads.isNotEmpty()) {
            Text(vm.draft.uploads.size.toString() + " photo(s) staged in this draft.", color = Good)
        }
        vm.addMessage?.let { StatusText(it) }
    }
}

@Composable private fun SiteContentScreen(vm: AdminViewModel) {
    LaunchedEffect(Unit) { vm.loadSite() }
    val content = vm.siteContent ?: run {
        Text("loading…", modifier = Modifier.padding(vertical = 12.dp))
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Site", style = MaterialTheme.typography.titleLarge)
        Text(
            "Submitted changes are held off production until Publish Site is pressed. " +
                "Photo processing and deployment happen as one explicit publication.",
            color = Ink.copy(alpha = 0.65f),
        )
        OutlinedButton(
            onClick = vm::publishSite,
            enabled = !vm.publishBusy && vm.pendingCount == 0 && vm.unpublishedChanges,
        ) {
            Text(if (vm.publishBusy) "publishing…" else "publish site")
        }
        vm.publishMessage?.let {
            Text(it, color = if (vm.publishFailure) DangerInk else Ink.copy(alpha = 0.78f))
        }
        OutlinedTextField(
            content.about,
            { vm.setSite(content.copy(about = it)) },
            label = { Text("About text") },
            minLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Menu links", style = MaterialTheme.typography.titleMedium)

        content.menuLinks.forEachIndexed { index, link ->
            Column(Modifier.fillMaxWidth().background(Panel).padding(8.dp)) {
                OutlinedTextField(
                    link.label,
                    { value ->
                        val links = content.menuLinks.toMutableList()
                        links[index] = link.copy(label = value)
                        vm.setSite(content.copy(menuLinks = links))
                    },
                    label = { Text("label") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    link.href,
                    { value ->
                        val links = content.menuLinks.toMutableList()
                        links[index] = link.copy(href = value)
                        vm.setSite(content.copy(menuLinks = links))
                    },
                    label = { Text("href") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        link.external,
                        { value ->
                            val links = content.menuLinks.toMutableList()
                            links[index] = link.copy(external = value)
                            vm.setSite(content.copy(menuLinks = links))
                        },
                    )
                    Text("new tab")
                    Spacer(Modifier.weight(1f))
                    DangerButton({
                        vm.setSite(
                            content.copy(
                                menuLinks = content.menuLinks.filterIndexed { i, _ -> i != index },
                            ),
                        )
                    }) { Text("remove") }
                }
            }
        }

        OutlinedButton({
            vm.setSite(content.copy(menuLinks = content.menuLinks + MenuLink()))
        }) { Text("+ add link") }

        Button(vm::saveSite, enabled = !vm.busy) {
            Text("stage site")
        }
        vm.siteMessage?.let { StatusText(it) }
        Spacer(Modifier.height(40.dp))
    }
}

@Composable private fun NetworkImage(url: String, vm: AdminViewModel, modifier: Modifier = Modifier) {
    // A failed load must not look like a slow one: "…" forever hid broken images.
    val state by produceState<Pair<android.graphics.Bitmap?, Boolean>>(Pair(null, false), url) {
        val result = runCatching { vm.bitmap(url) }
        value = Pair(result.getOrNull(), result.isFailure)
    }
    val (bitmap, failed) = state
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Text(
                if (failed) "unavailable" else "…",
                color = if (failed) DangerInk else Ink.copy(alpha = 0.4f),
            )
        }
    }
}

@Composable private fun DangerButton(onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    Button(
        onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = DangerInk),
        // Destructive actions are an outlined button with a heavy rule, not a red one.
        border = BorderStroke(3.dp, Ink),
        content = { content() },
    )
}

@Composable private fun StatusText(message: String, modifier: Modifier = Modifier) {
    val loadedCleanly =
        message.startsWith("Loaded") && !message.contains("Could not", ignoreCase = true)
    val good =
        message.startsWith("Verified") ||
        message.startsWith("Staged") ||
        message.startsWith("Submitted") ||
        message.startsWith("Discarded") ||
        loadedCleanly
    // Failures read as failures, not as neutral status.
    val failed = message.contains("Could not", ignoreCase = true) || message.contains("failed", ignoreCase = true)
    Text(
        (if (failed) "\u2715 " else if (good) "\u2713 " else "") + message,
        modifier = modifier,
        color = when {
            failed -> DangerInk
            good -> Good
            else -> Ink.copy(alpha = 0.78f)
        },
    )
}

@Composable private fun OpenLinkButton(label: String, url: String) {
    val context = LocalContext.current
    OutlinedButton({ context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) { Text(label) }
}


@Composable private fun PhotoAutomationScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var media by remember { mutableStateOf<List<LocalMedia>>(emptyList()) }
    var similarPairs by remember { mutableStateOf<List<SimilarPair>>(emptyList()) }
    var burstGroups by remember { mutableStateOf<List<BurstGroup>>(emptyList()) }
    var macros by remember { mutableStateOf(MacroStore(context).all()) }
    var macroLogs by remember { mutableStateOf(MacroStore(context).recentLogs()) }
    var sort by remember { mutableStateOf(MediaSort.Newest) }
    var mediaSearch by remember { mutableStateOf("") }
    var cameraFilter by remember { mutableStateOf("") }
    var kindFilter by remember { mutableStateOf(MediaKindFilter.All) }
    var minBytesFilter by remember { mutableStateOf("") }
    var maxBytesFilter by remember { mutableStateOf("") }
    var minPixelsFilter by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Local media has not been indexed.") }
    var macroName by remember { mutableStateOf("Google Photos review") }
    var targetText by remember { mutableStateOf("com.google.android.apps.photos") }
    var actionText by remember { mutableStateOf("More options") }
    var delayText by remember { mutableStateOf("700") }
    var repeatText by remember { mutableStateOf("3") }
    var skipText by remember { mutableStateOf("1") }
    var xText by remember { mutableStateOf("500") }
    var yText by remember { mutableStateOf("800") }
    var x2Text by remember { mutableStateOf("500") }
    var y2Text by remember { mutableStateOf("300") }
    var selectedAction by remember { mutableStateOf(MacroAction.TapText) }
    var editorSteps by remember { mutableStateOf<List<MacroStep>>(emptyList()) }
    val filteredMedia = filterLocalMedia(
        items = media,
        search = mediaSearch,
        kind = kindFilter,
        camera = cameraFilter,
        minBytes = minBytesFilter.toLongOrNull(),
        maxBytes = maxBytesFilter.toLongOrNull(),
        minPixelArea = minPixelsFilter.toLongOrNull(),
    )
    val macroActions = listOf(
        MacroAction.TapText, MacroAction.TapDescription, MacroAction.TapViewId,
        MacroAction.TapCoordinates, MacroAction.SwipeCoordinates, MacroAction.LongPressCoordinates,
        MacroAction.Back, MacroAction.Wait, MacroAction.IfTextExists, MacroAction.IfTextMissing,
        MacroAction.LoopStart, MacroAction.LoopEnd,
    )

    val mediaPermissions = remember {
        if (Build.VERSION.SDK_INT >= 34) arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        ) else if (Build.VERSION.SDK_INT >= 33) arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
        ) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    var googleBusy by remember { mutableStateOf(false) }
    var googleStatus by remember { mutableStateOf("Google Photos is not connected.") }
    var googleDownloads by remember {
        mutableStateOf(java.io.File(context.filesDir, "google-photos").listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty())
    }
    var pendingPickerSessionId by remember { mutableStateOf(GooglePickerSessionStore(context).load()) }
    var resumePendingPicker by remember { mutableStateOf(false) }
    var pickerImportJob by remember { mutableStateOf<Job?>(null) }
    val authorizationClient = remember(context) { Identity.getAuthorizationClient(context) }

    fun importGooglePhotos(accessToken: String, resumePending: Boolean = false) {
        pickerImportJob = scope.launch {
            googleBusy = true
            googleDownloads = java.io.File(context.filesDir, "google-photos").listFiles()
                ?.filter { it.isFile }?.map { it.name }.orEmpty()
            try {
                val client = GooglePhotosPickerClient(accessToken, context.filesDir)
                val store = GooglePickerSessionStore(context)
                val session = withContext(Dispatchers.IO) {
                    if (resumePending) {
                        val id = store.load() ?: throw IllegalStateException("There is no pending Picker session to resume.")
                        client.getSession(id)
                    } else {
                        client.createSession().also { store.save(it.id) }
                    }
                }
                pendingPickerSessionId = session.id
                if (!session.mediaItemsSet) {
                    googleStatus = if (resumePending) "Reopening the pending Google Photos selection…" else
                        "Opening Google Photos. Select the media to import."
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.pickerUri)))
                }
                var current = session
                var elapsed = 0L
                while (!current.mediaItemsSet && elapsed < session.timeoutMs) {
                    delay(current.pollIntervalMs)
                    current = withContext(Dispatchers.IO) { client.getSession(session.id) }
                    elapsed += current.pollIntervalMs
                    googleStatus = if (current.mediaItemsSet) "Selection complete. Retrieving selected media…" else
                        "Waiting for your selection in Google Photos… ${elapsed / 1000}s"
                }
                if (!current.mediaItemsSet) {
                    withContext(Dispatchers.IO) { client.deleteSession(session.id) }
                    store.clear()
                    pendingPickerSessionId = null
                    googleStatus = "Picker session timed out. Start a new selection."
                    return@launch
                }
                var downloadedNow = 0
                var processedCount = 0
                var pageToken: String? = null
                var selectedCount = 0
                do {
                    // Fetch one page, then download it before requesting another page.
                    // Picker URLs expire, so retaining the whole selection before downloading
                    // needlessly ages later pages and scales memory with the batch size.
                    val page = withContext(Dispatchers.IO) {
                        client.listMediaItemsPage(session.id, pageToken)
                    }
                    selectedCount += page.items.size
                    val completedIds = store.completedMediaIds()
                    for (item in page.items) {
                        processedCount++
                        if (item.id !in completedIds) {
                            googleStatus = "Downloading selected item $processedCount: ${item.filename}"
                            withContext(Dispatchers.IO) { client.download(item) }
                            store.markMediaCompleted(item.id)
                            downloadedNow++
                            googleDownloads = java.io.File(context.filesDir, "google-photos").listFiles()
                                ?.filter { it.isFile }?.map { it.name }.orEmpty()
                        } else {
                            googleStatus = "Resuming selected item $processedCount: ${item.filename}"
                        }
                    }
                    pageToken = page.nextPageToken
                } while (pageToken != null)
                if (selectedCount == 0) {
                    withContext(Dispatchers.IO) { client.deleteSession(session.id) }
                    store.clear()
                    pendingPickerSessionId = null
                    googleStatus = "No media items were selected."
                    return@launch
                }
                runCatching { withContext(Dispatchers.IO) { client.deleteSession(session.id) } }
                store.clear()
                pendingPickerSessionId = null
                googleStatus = "Processed $selectedCount selected item(s); downloaded $downloadedNow new file(s)."
            } catch (cancelled: CancellationException) {
                googleStatus = "Picker import paused. The current session is retained for resume."
                throw cancelled
            } catch (error: Exception) {
                googleStatus = "Google Photos import failed: ${error.message ?: "unknown error"}. " +
                    if (pendingPickerSessionId != null) "The Picker session is retained; use resume to retry." else ""
            } finally {
                googleBusy = false
                pickerImportJob = null
            }
        }
    }

    val authorizationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            runCatching { authorizationClient.getAuthorizationResultFromIntent(result.data!!) }
                .onSuccess { authorization ->
                    val token = authorization.accessToken
                    if (!token.isNullOrBlank()) {
                        val resume = resumePendingPicker
                        resumePendingPicker = false
                        importGooglePhotos(token, resume)
                    } else googleStatus = "Google did not return a Photos access token."
                }
                .onFailure { error -> googleStatus = "Google authorization failed: ${error.message ?: "unknown error"}" }
        } else {
            resumePendingPicker = false
            googleStatus = "Google Photos authorization was cancelled."
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        if (treeUri != null) {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            scope.launch {
                val sourceFiles = java.io.File(context.filesDir, "google-photos").listFiles()?.filter { it.isFile }.orEmpty()
                if (sourceFiles.isEmpty()) {
                    googleStatus = "There are no imported Google Photos files to export."
                    return@launch
                }
                googleBusy = true
                var exported = 0
                try {
                    sourceFiles.forEachIndexed { index, file ->
                        googleStatus = "Exporting ${index + 1} of ${sourceFiles.size}: ${file.name}"
                        withContext(Dispatchers.IO) {
                            val rootDocumentUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                                treeUri,
                                android.provider.DocumentsContract.getTreeDocumentId(treeUri),
                            )
                            val mime = java.net.URLConnection.guessContentTypeFromName(file.name) ?: "application/octet-stream"
                            val destination = android.provider.DocumentsContract.createDocument(
                                context.contentResolver,
                                rootDocumentUri,
                                mime,
                                file.name,
                            ) ?: throw IllegalStateException("Could not create ${file.name} in the selected folder.")
                            try {
                                file.inputStream().use { input ->
                                    context.contentResolver.openOutputStream(destination, "w")?.use { output ->
                                        input.copyTo(output, 64 * 1024)
                                    } ?: throw IllegalStateException("Could not write ${file.name}.")
                                }
                            } catch (error: Exception) {
                                runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, destination) }
                                throw error
                            }
                        }
                        exported++
                    }
                    googleStatus = "Exported ${exported} file(s) to the selected folder."
                } catch (error: Exception) {
                    googleStatus = "Export stopped after ${exported} file(s): ${error.message ?: "unknown error"}"
                } finally {
                    googleBusy = false
                }
            }
        }
    }

    fun authorizeGooglePhotos(resume: Boolean) {
        resumePendingPicker = resume
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(GooglePhotosPickerClient.SCOPE)))
            .build()
        authorizationClient.authorize(request)
            .addOnSuccessListener { authorization ->
                if (authorization.hasResolution()) {
                    val pendingIntent = authorization.pendingIntent
                    if (pendingIntent != null) {
                        authorizationLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                    } else {
                        resumePendingPicker = false
                        googleStatus = "Google authorization requires a resolution that was not returned."
                    }
                } else {
                    val token = authorization.accessToken
                    val shouldResume = resumePendingPicker
                    resumePendingPicker = false
                    if (!token.isNullOrBlank()) importGooglePhotos(token, shouldResume)
                    else googleStatus = "Google did not return a Photos access token."
                }
            }
            .addOnFailureListener { error ->
                resumePendingPicker = false
                googleStatus = "Google authorization unavailable: ${error.message ?: "check Google Play services"}"
            }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val granted = results.values.any { it }
        if (granted) status = "Media access granted. Scan the device library."
        else status = "Media permission was not granted."
    }

    fun scan(hashFiles: Boolean) {
        val imageGranted = if (Build.VERSION.SDK_INT >= 33) {
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                (Build.VERSION.SDK_INT >= 34 && context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)
        } else context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        val videoGranted = if (Build.VERSION.SDK_INT >= 33) {
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        } else imageGranted
        if (!imageGranted && !videoGranted) {
            permissionLauncher.launch(mediaPermissions)
            return
        }
        scope.launch {
            busy = true
            status = if (hashFiles) "Hashing media for exact duplicates…" else "Indexing local media…"
            try {
                val library = PhotoLibrary(context.contentResolver)
                val indexed = withContext(Dispatchers.IO) {
                    library.scan(includeImages = imageGranted, includeVideos = videoGranted).let { found ->
                        if (hashFiles) found.map { item ->
                            val exif = library.readExif(item)
                            item.copy(
                                sha256 = library.hash(item),
                                perceptualHash = library.perceptualHash(item),
                                cameraMake = exif?.make,
                                cameraModel = exif?.model,
                                exifDateTime = exif?.dateTimeOriginal,
                            )
                        } else found
                    }
                }
                val nearMatches = withContext(Dispatchers.IO) { library.similarPairs(indexed) }
                val bursts = withContext(Dispatchers.IO) { library.burstGroups(indexed) }
                media = sortLocalMedia(indexed, sort)
                similarPairs = nearMatches
                burstGroups = bursts
                val duplicateCount = library.exactDuplicates(indexed).sumOf { it.items.size }
                status = "${indexed.size} items indexed · ${duplicateCount} exact-copy items · ${nearMatches.size} visually similar pairs · ${bursts.size} burst groups."
            } catch (error: SecurityException) {
                status = "Media access changed or is incomplete. Grant access again and rescan."
            } catch (error: Exception) {
                status = "Scan failed: ${error.message ?: "unknown error"}"
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Photo Automation Studio", style = MaterialTheme.typography.titleLarge)
        Text(
            "Local indexing, exact-file analysis, and user-defined macros. Google Photos cloud media must be selected through its official Picker flow; device indexing only sees media Android grants access to.",
            color = Ink.copy(alpha = 0.68f),
        )
        Button(
            onClick = { authorizeGooglePhotos(false) },
            enabled = !googleBusy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (googleBusy) "importing Google Photos…" else "connect + import from Google Photos") }
        if (pendingPickerSessionId != null) {
            OutlinedButton(
                onClick = { authorizeGooglePhotos(true) },
                enabled = !googleBusy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("resume pending Google Photos selection") }
        }
        StatusText(googleStatus)
        if (pickerImportJob != null) {
            TextButton(onClick = { pickerImportJob?.cancel() }) { Text("cancel import (resume later)") }
        }
        if (googleDownloads.isNotEmpty()) {
            Text("Imported files", style = MaterialTheme.typography.titleMedium)
            googleDownloads.forEach { name -> Text(name, color = Ink.copy(alpha = 0.72f)) }
            OutlinedButton(
                onClick = { exportLauncher.launch(null) },
                enabled = !googleBusy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("export imported files to folder") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { scan(false) }, enabled = !busy) { Text("scan device") }
            OutlinedButton(onClick = { scan(true) }, enabled = !busy) { Text("scan + hash + similarity") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Ink)
        StatusText(status)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MediaSort.entries.forEach { option ->
                FilterChip(
                    selected = sort == option,
                    onClick = {
                        sort = option
                        media = sortLocalMedia(media, option)
                    },
                    label = { Text(option.name.lowercase()) },
                )
            }
        }
        Text("Filters", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(mediaSearch, { mediaSearch = it }, label = { Text("name, file type or metadata contains") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(cameraFilter, { cameraFilter = it }, label = { Text("camera make/model contains") }, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MediaKindFilter.entries.forEach { option ->
                FilterChip(
                    selected = kindFilter == option,
                    onClick = { kindFilter = option },
                    label = { Text(option.name.lowercase()) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(minBytesFilter, { minBytesFilter = it.filter(Char::isDigit) }, label = { Text("min bytes") }, modifier = Modifier.weight(1f))
            OutlinedTextField(maxBytesFilter, { maxBytesFilter = it.filter(Char::isDigit) }, label = { Text("max bytes") }, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(minPixelsFilter, { minPixelsFilter = it.filter(Char::isDigit) }, label = { Text("minimum pixel area") }, modifier = Modifier.fillMaxWidth())
        Text("Camera metadata is read from image EXIF during scan + hash + similarity.", color = Ink.copy(alpha = 0.55f))
        if (media.isNotEmpty()) {
            val groups = media.filter { it.sha256 != null }.groupBy { it.sha256!! }.filterValues { it.size > 1 }
            Text("${filteredMedia.size} shown / ${media.size} indexed · ${groups.size} exact duplicate groups", color = Good)
            if (similarPairs.isNotEmpty()) {
                Text("Visually similar candidates (not automatically removed)", style = MaterialTheme.typography.titleMedium)
                similarPairs.take(50).forEach { pair ->
                    Text("${pair.first.name} ↔ ${pair.second.name} · distance ${pair.distance}", color = Ink.copy(alpha = 0.72f))
                }
            }
            if (burstGroups.isNotEmpty()) {
                Text("${burstGroups.size} burst groups detected by capture-time proximity.", color = Ink.copy(alpha = 0.72f))
            }
            filteredMedia.take(100).forEach { item ->
                Column(Modifier.fillMaxWidth().border(1.dp, Ink.copy(alpha = 0.18f)).padding(8.dp)) {
                    Text(item.name)
                    Text(
                        "${item.kind.name.lowercase()} · ${item.mimeType ?: "unknown type"} · " +
                            "${item.width ?: "?"}×${item.height ?: "?"} · ${item.sizeBytes} bytes",
                        color = Ink.copy(alpha = 0.62f),
                    )
                    Text(item.sha256?.take(16) ?: "not hashed", color = Ink.copy(alpha = 0.45f))
                    if (!item.cameraMake.isNullOrBlank() || !item.cameraModel.isNullOrBlank()) {
                        Text(listOfNotNull(item.cameraMake, item.cameraModel).joinToString(" "), color = Ink.copy(alpha = 0.55f))
                    }
                    item.exifDateTime?.let { Text("EXIF: " + it, color = Ink.copy(alpha = 0.45f)) }
                }
            }
            if (media.size > 100) Text("Showing first 100 items. Analysis covers the full indexed set.")
        }

        HorizontalDivider(color = Ink.copy(alpha = 0.18f))
        Text("Macro editor", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(macroName, { macroName = it }, label = { Text("macro name") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(targetText, { targetText = it }, label = { Text("target package") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(actionText, { actionText = it }, label = { Text("accessibility text to tap") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(delayText, { delayText = it }, label = { Text("delay after action (ms)") }, modifier = Modifier.fillMaxWidth())
        Text("step action")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            macroActions.forEach { action ->
                FilterChip(
                    selected = selectedAction == action,
                    onClick = { selectedAction = action },
                    label = { Text(action.name.lowercase()) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(repeatText, { repeatText = it }, label = { Text("loop count") }, modifier = Modifier.weight(1f))
            OutlinedTextField(skipText, { skipText = it }, label = { Text("conditional skip steps") }, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(xText, { xText = it }, label = { Text("x") }, modifier = Modifier.weight(1f))
            OutlinedTextField(yText, { yText = it }, label = { Text("y") }, modifier = Modifier.weight(1f))
            OutlinedTextField(x2Text, { x2Text = it }, label = { Text("x2") }, modifier = Modifier.weight(1f))
            OutlinedTextField(y2Text, { y2Text = it }, label = { Text("y2") }, modifier = Modifier.weight(1f))
        }
        OutlinedButton(
            onClick = {
                val step = MacroStep(
                    action = selectedAction,
                    value = if (selectedAction in setOf(
                        MacroAction.TapText, MacroAction.TapDescription, MacroAction.TapViewId,
                        MacroAction.IfTextExists, MacroAction.IfTextMissing,
                    )) actionText.trim() else "",
                    x = xText.toFloatOrNull() ?: Float.NaN,
                    y = yText.toFloatOrNull() ?: Float.NaN,
                    x2 = x2Text.toFloatOrNull() ?: Float.NaN,
                    y2 = y2Text.toFloatOrNull() ?: Float.NaN,
                    delayMs = delayText.toLongOrNull()?.coerceIn(0L, 30_000L) ?: 700L,
                    repeatCount = repeatText.toIntOrNull()?.coerceIn(1, 100) ?: 1,
                    skipCount = skipText.toIntOrNull()?.coerceIn(0, 500) ?: 1,
                )
                editorSteps = editorSteps + step
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("add selected step") }
        editorSteps.forEachIndexed { index, step ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}. ${step.action.name.lowercase()} ${step.value}".trim(), Modifier.weight(1f))
                TextButton(onClick = { editorSteps = editorSteps.toMutableList().also { it.removeAt(index) } }) {
                    Text("remove")
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                if (!context.isPhotoMacroServiceEnabled()) {
                    status = "Enable the macro accessibility service first."
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else {
                    context.sendBroadcast(
                        Intent(PhotoMacroAccessibilityService.ACTION_RECORD_START)
                            .setPackage(context.packageName)
                            .putExtra(PhotoMacroAccessibilityService.EXTRA_NAME, macroName)
                            .putExtra(PhotoMacroAccessibilityService.EXTRA_TARGET, targetText),
                    )
                    status = "Recording clicks in " + targetText + ". Switch to that app, interact, then return here to stop and save."
                }
            }) { Text("start recording") }
            OutlinedButton(onClick = {
                context.sendBroadcast(Intent(PhotoMacroAccessibilityService.ACTION_RECORD_STOP).setPackage(context.packageName))
                macros = MacroStore(context).all()
                macroLogs = MacroStore(context).recentLogs()
                status = "Recording stopped. Captured semantic actions were saved."
            }) { Text("stop + save") }
        }
        Button(
            onClick = {
                val steps = editorSteps.ifEmpty {
                    listOf(MacroStep(MacroAction.TapText, actionText.trim(), delayMs = delayText.toLongOrNull()?.coerceIn(0L, 30_000L) ?: 700L))
                }
                val problem = validateMacroSteps(steps)
                if (problem != null) {
                    status = problem
                } else {
                    val macro = PhotoMacro(name = macroName.trim().ifBlank { "Untitled macro" }, targetPackage = targetText.trim(), steps = steps)
                    MacroStore(context).save(macro)
                    macros = MacroStore(context).all()
                    editorSteps = emptyList()
                    status = "Saved macro: ${macro.name}"
                }
            },
            enabled = targetText.isNotBlank(),
        ) { Text("save macro") }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                Text("accessibility settings")
            }
            OutlinedButton(onClick = {
                if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(context)) {
                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                } else {
                    context.startService(Intent(context, PhotoMacroOverlayService::class.java))
                }
            }) { Text("show overlay") }
        }
        Text("Macros", style = MaterialTheme.typography.titleMedium)
        if (macros.isEmpty()) Text("No macros saved.")
        macros.forEach { macro ->
            Column(Modifier.fillMaxWidth().border(1.dp, Ink.copy(alpha = 0.25f)).padding(8.dp)) {
                Text(macro.name)
                Text("${macro.targetPackage} · ${macro.steps.size} step(s)", color = Ink.copy(alpha = 0.6f))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        if (!context.isPhotoMacroServiceEnabled()) {
                            status = "Enable the macro accessibility service before running macros."
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        } else if (!Settings.canDrawOverlays(context)) {
                            status = "Grant overlay permission before running macros so pause/stop controls remain available."
                            context.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
                            )
                        } else {
                            val targetIntent = context.packageManager.getLaunchIntentForPackage(macro.targetPackage)
                            if (targetIntent == null) {
                                status = "Target app is not installed: " + macro.targetPackage
                            } else {
                                val steps = JSONArray().apply {
                                    macro.steps.forEach { step ->
                                        put(JSONObject().apply {
                                            put("action", step.action.name)
                                            put("value", step.value)
                                            put("x", step.x.toDouble())
                                            put("y", step.y.toDouble())
                                            put("x2", step.x2.toDouble())
                                            put("y2", step.y2.toDouble())
                                            put("delayMs", step.delayMs)
                                            put("repeatCount", step.repeatCount)
                                            put("skipCount", step.skipCount)
                                        })
                                    }
                                }
                                context.sendBroadcast(
                                    Intent(PhotoMacroAccessibilityService.ACTION_RUN)
                                        .setPackage(context.packageName)
                                        .putExtra(PhotoMacroAccessibilityService.EXTRA_STEPS, steps.toString())
                                        .putExtra(PhotoMacroAccessibilityService.EXTRA_TARGET, macro.targetPackage)
                                        .putExtra(PhotoMacroAccessibilityService.EXTRA_NAME, macro.name),
                                )
                                context.startService(Intent(context, PhotoMacroOverlayService::class.java))
                                targetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(targetIntent)
                                status = "Macro queued. The target app is opening; playback begins after a short handoff."
                            }
                        }
                    }) { Text("run") }
                    TextButton(onClick = {
                        MacroStore(context).delete(macro.id)
                        macros = MacroStore(context).all()
                    }) { Text("delete") }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Execution log", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { macroLogs = MacroStore(context).recentLogs() }) { Text("refresh") }
        }
        macroLogs.take(20).forEach { entry ->
            Text(entry, color = Ink.copy(alpha = 0.58f))
        }
        Text(
            "Macros stop if the foreground package changes or a requested accessibility target cannot be found. Destructive actions are deliberately not built in. Coordinate taps, long presses, swipes, conditional branches and bounded loops are supported by the macro editor.",
            color = Ink.copy(alpha = 0.55f),
        )
    }
}


private fun android.content.Context.isPhotoMacroServiceEnabled(): Boolean {
    val component = ComponentName(this, PhotoMacroAccessibilityService::class.java)
    val enabled = Settings.Secure.getString(
        contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    return enabled.split(':').any {
        it.equals(component.flattenToString(), ignoreCase = true) ||
            it.equals(component.flattenToShortString(), ignoreCase = true)
    }
}
