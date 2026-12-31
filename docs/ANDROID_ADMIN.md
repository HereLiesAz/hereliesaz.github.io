# HereLiesAz Admin — Android

This is the native Kotlin/Jetpack Compose rewrite of the web `/admin` surface.

Package: `com.hereliesaz.admin`

Feature parity includes GitHub token verification; live painting listing; metadata and for-sale editing; depth-layer previews and visibility overrides; multi-image source upload and batch Theater Bake selection; serialized painting removal; and site About/menu editing.

The GitHub PAT is encrypted at rest with Android Keystore (AES/GCM). The app talks directly to GitHub's REST API and live theater data. It is not a WebView wrapper.

The web admin remains available as a fallback until explicitly retired.

Tabs: **paintings**, **dedup**, **photos**, **add**, **site**, **settings**. The **photos** destination is a device-local media and automation workspace; it does not alter the repository artwork dedup workflow.

## Where the work runs

The app only stages files, edits metadata and dispatches workflows. Bakes, removals, publishing and duplicate scans run in [`HereLiesAz/workflows`](https://github.com/HereLiesAz/workflows); the workflow files in this repository (`theater_bake.yml`, `publish_admin_staging.yml`, `remove_painting.yml`, `dedup_scan.yml`) are hand-off trackers. See `WORKFLOW.md`, "Where things run".

Two consequences:

- The app's message after **Bake N** means *queued*. The bake itself runs centrally, at about ten minutes per 20 photos, and the run shown in this repository's Actions tab is only the hand-off. Watch [HereLiesAz/workflows Actions](https://github.com/HereLiesAz/workflows/actions), then **Refresh** the paintings tab.
- Baked paintings are published to the `art-data` branch, which does not start a site deploy. They appear on the live site at the next `deploy.yml` run (on a three-hour schedule, or dispatch it from the web admin's "deploy now").

If dispatches do nothing, check that the repository's webhook is reaching the controller (**Settings → Webhooks → Recent deliveries**): central runs start from that webhook. The app reports dispatch failures in words (token rejected, token lacks Actions permission, workflow not found on `main`) rather than as an API path.

While `scripts/hinge_graph.skip` exists, bakes do not update the hinge graph; see `HINGE_GRAPH.md`.

## Artwork batches and baked-status filtering

In the **paintings** tab, baked status comes from `art-data/theater/_manifest.json`; **live** is determined separately from the deployed gallery manifest and metadata. **Staged** means local draft uploads or artwork edits; **Uploaded** means a source differs from `main` on `admin-staging`. Text, orientation, publication and bake filters combine. Sort by name, original file bytes, pixel area, EXIF capture date, or width/height in either direction. Exact 1:1 images sit between portrait and landscape; unknown measurements sort last and never match a specific orientation. Original headers are read on demand, with bounded reads. Missing or unsupported metadata stays unknown. Local-only uploads are visible but cannot be baked until submitted.

**Disable** and **Enable** stage reversible gallery visibility changes using the `disabled` metadata flag, retaining source images and bakes. Submit and publish to make these changes live. Back returns to Art, closes the editor, or clears selection before leaving the app. Delete discards local-only uploads and stages repository removals. The bake filter is disabled if the manifest cannot be verified, and bulk baking remains blocked.

Long-press a photo to start selection, then tap additional photos. **Bake N unbaked** queues exactly the selected source-backed, not-yet-baked IDs in a single `theater_bake.yml` dispatch against `admin-staging`, after confirmation. Selected baked-only entries are excluded. A failed dispatch leaves the selection intact. This queues processing; it does not claim the bake has finished.

**add** can pick multiple images, which are copied into the persistent local draft. **choose photos** opens Android’s image-only Photo Picker, including Google Photos cloud images when enabled as the device’s cloud media provider. The app requests persistent read access to the selected URIs, not the entire photo library. **browse files** retains the document browser, also used as an AndroidX fallback. **Submit All** commits that batch to `admin-staging`; **Publish Site** is the separate flow for staged changes: it dispatches `publish_admin_staging.yml`, which bakes the staged additions, processes the removals, merges `admin-staging` into `main` and resets staging. Locally staged files cannot be selected for a direct bake until they have been submitted to the repository.

The **dedup** tab dispatches `dedup_scan.yml` (read-only, runs `scripts/dedup_scan.py`) and reads artifacts from the actual central `HereLiesAz/workflows` execution rather than the target repository hand-off. The request UUID must match the report artifact name exactly. The token needs Actions read access to the central repository in addition to dispatch access to the target. Missing requested reports time out after 45 minutes, and access errors are surfaced. The scan itself changes nothing; removals you pick from the report are staged like any other change.


## Photo Automation Studio

The native **photos** destination combines device-local media indexing with a reusable accessibility macro system.

### Device media inventory

- Requests Android media permissions at runtime. Android 14+ supports partial photo/video access; the inventory only includes media Android makes visible to this app.
- Scans image and video MediaStore collections, recording filename, MIME type, file size, modified/capture time and dimensions.
- **Scan + hash + similarity** streams each selected media file through SHA-256 in bounded memory and computes a sampled 64-bit difference hash for images. Exact duplicate groups use matching SHA-256 hashes; visually similar pairs use a Hamming-distance threshold and are suggestions only. No files are deleted or changed.
- Burst groups are inferred from adjacent image capture times within 1.5 seconds. This is a heuristic, not a guarantee that every group is a camera burst.
- Sorts by date, size, name, pixel area and EXIF camera make/model. Filters can combine name/MIME/metadata search, image-vs-video, camera text, minimum/maximum bytes and minimum pixel area. Media that lacks a value remains unknown rather than being treated as a real zero-sized or zero-date asset.
- Local scan is not a complete Google Photos cloud-library index. Cloud items must be selected through the Picker flow.

### Google Photos Picker

The app uses Google Identity Services' Android AuthorizationClient to request only the Google Photos Picker media-items-readonly scope. It creates a Picker session, opens the returned pickerUri, polls the session, follows media-item pagination, downloads selected bytes, then deletes the session after successful import.

Google Cloud setup is required before this feature can authorize:
1. Create or select a Google Cloud project and enable the **Google Photos Picker API**.
2. Configure the OAuth consent screen. Add your Google account as a test user while the app is in testing mode.
3. Run ./gradlew signingReport to obtain the debug SHA-1 fingerprint. Create an **Android OAuth client** for package com.hereliesaz.admin and register the SHA-1 certificate fingerprints used to sign the installed APK (debug and release keys differ).
4. Install a build signed by one of those registered certificates and use **connect + import from Google Photos** in the photos destination.

The Picker API does **not** enumerate the entire account. It only returns items explicitly selected in the Google Photos picker. Picker media download URLs expire after 60 minutes, so the app downloads them immediately into app-private files/google-photos storage. Transient download failures are retried, session IDs and completed item IDs are persisted, and an interrupted import can be cancelled and resumed after reauthorization. Google documents image downloads with the =d parameter (which omits location metadata) and video downloads with the =dv parameter (a high-quality transcoded video). Those semantics mean the API cannot promise bit-for-bit originals or preservation of GPS metadata. See [Google Picker API authorization](https://developers.google.com/photos/overview/authorization), [session lifecycle](https://developers.google.com/photos/picker/guides/sessions), and [media download parameters](https://developers.google.com/photos/picker/guides/media-items).

### Accessibility macros and overlay

- Enable **HereLiesAz Admin Macro Service** under Android Settings → Accessibility. This grants access to accessibility node labels/view IDs and click/gesture actions in apps you target.
- Grant **Display over other apps** from the photos destination to show the floating pause/resume and stop panel over Google Photos.
- Start recording with the target package (Google Photos defaults to com.google.android.apps.photos), switch to that app and click through the workflow, then return to the admin app and stop/save. The recorder stores semantic text, content-description and view-ID click actions plus approximate delays.
- Saved macros can be replayed against their configured target package. Playback launches that app, waits briefly for the handoff, and stops if the foreground package changes or a semantic target cannot be found.
- The multi-step editor supports semantic taps, coordinate taps, long presses, swipes, back, waits, text-presence conditions and bounded nested loops. Macro validation rejects unbalanced loops, invalid targets and unsafe conditional jumps; playback has a hard step-count cap. Destructive delete/trash actions are intentionally absent. The floating panel can pause/resume or stop playback, and a bounded local execution log records macro lifecycle and failures.
- Accessibility and overlay access are powerful permissions. They are opt-in through Android Settings and should remain enabled only while using automation. The current implementation does not require root and does not attempt to bypass Google Photos account/API restrictions.

Imported cloud media is stored privately inside the app and can be batch-exported to a user-selected Storage Access Framework folder. The photos inventory supports combined metadata filters. Picker imports persist the active session and completed media IDs so an interrupted batch can be resumed after reauthorization. Media-item pagination is consumed one page at a time, with each page downloaded before the next page is requested; this avoids retaining the full selection in memory and reduces the time later-page download URLs sit unused. A resumed import re-reads the selection from the retained Picker session and skips items already recorded as complete. The import currently processes one media item at a time, deliberately keeping network and file I/O bounded.

## Build

~~~sh
chmod +x gradlew
./gradlew assembleDebug
~~~

The wrapper pins Gradle 9.7.1 (`gradle/wrapper/gradle-wrapper.properties`). The repository's `android-verify.yml` workflow runs `testDebugUnitTest` and `assembleDebug` with JDK 21 on pull requests and relevant pushes, then runs `npm run verify`. You can run the same checks locally:

## Releases and self-updates

The in-app Release tab and the APK build workflow no longer exist, so the app does not publish releases itself. Publish an APK as a GitHub Release named `admin-vX.Y.Z` by hand for the updater to find.

The Android app checks the repository's latest GitHub Release automatically at startup and also exposes a manual **check for updates** action in Settings.

When a newer `admin-vX.Y.Z` release contains an APK asset, the app can download it, verify GitHub's SHA-256 asset digest (an asset without one is refused, never installed unverified), confirm the APK package name, confirm its Android signing certificate matches the installed app, confirm its version code is newer, and then hand it to Android's package installer.

Android does not allow a normal third-party app to silently replace itself. On first use, Android may require enabling **Install unknown apps** for HereLiesAz Admin; after that, the system installer still presents the update confirmation.

### Stable signing requirement

Self-updates require all release APKs to use the same signing key. The Gradle build enforces this: any release-variant build (`assembleRelease`, `bundleRelease`, …) fails at `preReleaseBuild` unless `ANDROID_KEYSTORE_FILE`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD` are set. Debug builds need none of them. R8 minification is intentionally off for release builds (see the comment in `app/build.gradle.kts`).

These are Android signing material only, not GitHub credentials.

## Look and feel

The app mirrors the web admin: black field, bone ink, monospace, square corners, no hues. Success and failure are marked with a check or cross, a disabled button has a dashed outline and a destructive one a double rule. The two colours are copied from `src/tokens.css` into `AdminUi.kt` and `themes.xml`, and `scripts/verify-tokens.mjs` (part of `npm run verify`) fails if they drift. See `AESTHETIC.md`, section 9.

## Gradle dependency submission compatibility

GitHub's repository-level **Automatic Dependency Submission (Gradle)** job expects standard Gradle wrapper metadata. This repository keeps its lightweight `gradlew` bootstrapper but also checks in `gradle/wrapper/gradle-wrapper.properties` (Gradle 9.7.1), so GitHub can detect the Gradle version instead of failing with “Cannot locate Gradle wrapper properties file”.
