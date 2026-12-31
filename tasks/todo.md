# Android Photo Automation Studio

## Scope

Implement inside the native Kotlin/Jetpack Compose app under `app/` only. Do not modify the web admin. Preserve all existing artwork, dedup workflow, add, site, settings, updater, and draft behavior.

The feature combines:
- A reusable Android accessibility-driven macro engine with a floating overlay that can be shown over Google Photos and other apps.
- A Google Photos Picker API integration using Google's documented OAuth scope and session flow.
- Local media import, indexing, metadata sorting, exact and perceptual duplicate analysis, and bulk export.
- Explicit safety gates for destructive actions and clear handling of unavailable permissions/API configuration.

Google Photos API boundary: Picker sessions expose only items explicitly selected by the user. They do not enumerate the entire Google Photos account. Use the existing Android Photo Picker / MediaStore for device-local media. Do not scrape private Google endpoints or bypass Google's authorization/session model. Picker download URLs expire; download selected content promptly and persist it locally.

## Design

- Add a dedicated `photos` destination without repurposing the existing repository artwork `dedup` workflow.
- Keep macro definitions local and versioned. Macro actions are semantic-first (accessibility node text/view ID/content description), with coordinate actions as an explicit fallback.
- Accessibility service performs actions only while enabled by the user in Android Settings. Overlay permission is separately requested with `ACTION_MANAGE_OVERLAY_PERMISSION`.
- Macro playback has a foreground notification, pause/stop controls, per-step timeout, cancellation, and execution log. Never auto-confirm delete/trash/permanent-delete actions; require an explicit confirmation checkpoint.
- Root is optional and capability-detected; no root command is required for core functionality. Root support must never silently escalate a destructive operation.
- OAuth uses a public Android OAuth client ID supplied at build/configuration time; no client secret is embedded in the APK. Keep Google credentials separate from the GitHub PAT.
- Store imported bytes in app-private storage first. Export via Storage Access Framework / MediaStore. Preserve originals; no destructive file operations without explicit selection and confirmation.
- Process media incrementally with bounded memory. SHA-256 for exact duplicates; perceptual hashes are candidate grouping only and must never auto-delete. EXIF/video metadata is best-effort and missing values remain unknown.

## Work plan

- [ ] Read repository instructions, Android architecture, existing tests, and current main head. Check for prior task/lesson docs; create them only if absent.
- [ ] Add architecture notes and the photo destination while preserving current tab contracts.
- [ ] Implement accessibility service, overlay permission flow, draggable floating panel, macro model/store/editor/recorder/playback, pause/stop, and execution logging.
- [ ] Implement Google Photos Picker OAuth/session create-poll-list-download-delete flow with pagination, expiry handling, retry, and persisted imports.
- [ ] Implement local media inventory, metadata extraction, multi-key sorting/filtering, SHA-256 duplicate grouping, perceptual similarity candidates, and burst grouping.
- [ ] Implement bulk download/export and progress/retry/cancellation with SAF destination selection.
- [ ] Add unit tests for macro serialization/validation, sort/filter behavior, hashing/grouping, and API response parsing.
- [ ] Update `docs/ANDROID_ADMIN.md` with permissions, OAuth setup, API limitations, macro safety, and build instructions.
- [ ] Run `./gradlew testDebugUnitTest`, `./gradlew assembleDebug`, and `npm run verify`; inspect the full diff against `main`. If local execution is unavailable, do not claim tests passed and report the exact verification gap.

## Results review

Pending implementation and verification.
