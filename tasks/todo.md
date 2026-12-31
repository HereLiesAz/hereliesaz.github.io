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
- Macro playback has a floating pause/stop control, a hard execution-step limit, and a bounded execution log. Destructive delete/trash actions are not implemented.
- Root is not used or required. Accessibility and overlay permissions are the only privileged device capabilities in this implementation.
- Google Identity Services authorizes through an Android OAuth client registered in Google Cloud for the app package and signing-certificate SHA-1. No client secret is embedded in the APK. Keep Google credentials separate from the GitHub PAT.
- Store imported bytes in app-private storage first. Export via the Storage Access Framework. Do not modify source files. Google Picker's documented download transformations are not guaranteed bit-for-bit originals.
- Process media incrementally with bounded memory. SHA-256 for exact duplicates; perceptual hashes are candidate grouping only and must never auto-delete. EXIF/video metadata is best-effort and missing values remain unknown.

## Work plan

- [x] Read repository instructions, Android architecture, existing tests, and current main head. Checked for prior task/lesson docs; no lessons file exists.
- [x] Add architecture notes and the dedicated photos destination while preserving existing tabs.
- [x] Implement accessibility service, overlay permission flow, draggable floating panel, macro model/store/editor/recorder/playback, semantic and coordinate gestures, conditional steps, bounded nested loops, pause/stop, and bounded execution logs.
- [x] Implement Google Identity authorization and Picker session create-poll-list-download flow with pagination, transient download retries, persisted session/item progress, resumable cancellation and app-private imports.
- [x] Change Picker media retrieval to consume one page at a time and download that page before requesting the next, avoiding full-selection accumulation and reducing URL aging for later pages.
- [x] Implement local MediaStore inventory, EXIF camera metadata, multi-condition filtering, sorting, streaming SHA-256 exact matching, sampled perceptual hashing and capture-time burst grouping.
- [x] Add SAF folder selection and batch export of imported Google Photos files. Retry/resume and cancellation remain.
- [x] Add unit tests for macro action modeling, loop/conditional validation, exact-hash grouping, and perceptual Hamming distance. Sorting/filtering and Picker response tests remain.
- [x] Update `docs/ANDROID_ADMIN.md` with permissions, OAuth setup, API limitations, macro safety, and build instructions.
- [ ] Add focused tests for Picker page parsing and import resume/error paths; inspect pagination edge cases.
- [x] Fix Android verification workflow dependency setup: install the pinned `scripts/verification-requirements.txt` before `npm run verify`, matching the deploy workflow.
- [ ] Re-run Android unit tests, debug build, and `npm run verify` in CI; inspect the full diff against `main`.

## Results review

Initial native implementation is on draft PR #99. It includes the photos destination, MediaStore/EXIF scanner, SHA-256 and perceptual duplicate candidates, burst grouping, combined filters, Google Photos Picker OAuth/session/download client, SAF batch export, accessibility macro editor/recorder/player, overlay pause/stop controls, and execution logs. The first CI attempt exposed a pre-existing Compose shape type error; the theme now uses zero-radius RoundedCornerShape values. Verification of the current head is queued. Known incomplete scope: Picker API error-path coverage, multi-session batch orchestration, and physical-device testing are still required. Incremental page processing has since been added; automated verification remains pending.


## Verification workflow follow-up

- [x] Root cause identified from the failed Android CI log: `scripts/test_validate_output.py` imports Pillow, but `.github/workflows/android-verify.yml` ran `npm run verify` without installing `scripts/verification-requirements.txt`. The deploy workflow already installs that file.
- [ ] Confirm the corrected Android verification workflow passes end-to-end, including Python unit tests.


## Theater Bake empty pending queue (2026-12-31)

- [x] Treat `--pending` with zero eligible images as a successful no-op, preserving seeded art-data for graph rebuild and validation.
- [x] Add a regression test proving an empty pending queue returns success without invoking the baker.
- [ ] Verify the central Theater Bake workflow on this branch and confirm it does not publish a shrunken corpus.


## Theater Bake re-verification (2026-12-31)

- [x] After the empty `--pending` queue fix merged, update the inert tracker to trigger the existing narrow push-on-tracker-change dispatch.
- [x] Verify central Theater Bake run [#53049581616](https://github.com/HereLiesAz/workflows/actions/runs/53049581616): empty pending queue returned success, validation/no-shrink passed, and deployment completed without changing the existing `art-data` commit.


## Results review — Theater Bake no-op fix (2026-12-31)

- PR #104 merged the empty-pending no-op and regression test.
- PR #105 retriggered the central workflow after the implementation change; central run #53049581616 completed successfully.
- Existing `art-data` content was retained; no new bake was attempted because the pending queue was empty.
