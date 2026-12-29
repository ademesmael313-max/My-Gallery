# Phase 2 — Timeline grid and image pipeline

## Implementation

- **Timeline:** `core/timeline/Timeline.kt` builds reverse-chronological day, month, and year layouts. `TimelineGrid.kt` uses lazy rows and real `stickyHeader` month/year headers. A lightweight Room metadata stream supplies stable IDs and dates for every item, including items whose full Paging page is not loaded.
- **Continuous zoom:** a pinch-only pointer detector observes the initial pointer pass and consumes motion only for two-pointer gestures. One-finger scrolling remains with `LazyColumn`. Tile dimensions interpolate continuously, and representative media keys remain stable when day/month/year aggregation changes.
- **Scrubber and selection:** the scrubber maps a drag fraction to a tile row, shows a mode-appropriate floating date, emits haptic ticks, and cancels superseded scroll jobs. Long press starts multi-selection; drag hit-tests visible tile bounds and auto-scrolls near either edge.
- **Countable paging:** `GalleryRepository` enables placeholders, a 240-item jump threshold, and a 500-item memory bound. Visible tiles use indexed Paging access to request their page; off-screen tiles are not composed. Placeholder tiles are skeletons and cannot be opened or selected.
- **Progressive images:** TDLib minithumbnail bytes are decoded and blurred in a tiny bitmap operation on every supported API level. thumbnail and full-file Coil layers sit above that miniature, with a persistent icon/skeleton fallback. Photo grids use a smaller `photoSize`; image documents use `document.thumbnail`.
- **Persistence:** Room schema v3 adds independent minithumbnail and thumbnail columns through `MIGRATION_2_3`. Existing full-image paths and download states are preserved independently when refreshed messages omit metadata. Numeric TDLib file IDs and string remote unique IDs remain distinct.
- **Visible downloads:** indexing no longer downloads the whole history. The visible grid supplies full/thumbnail file IDs; queued work uses TDLib's valid 1–32 priority range, thumbnails receive higher priority, and off-window requests are cancelled with `only_if_pending=false` so active requests also stop. Request generations prevent stale queued work from affecting a newer visible-window request. Failed files are not retried continuously; leaving and re-entering the window permits a retry.

## TDLib pin

The JSON integration remains pinned to TDLib **v1.8.72**, commit `54c71aa51458b0e4ab6cab2fda1fb61a35ccf607`. The authoritative `td_api.tl` archive was checked directly: photo sizes and `minithumbnail` are on `photo`, while document thumbnails are on `document.thumbnail`.

Schema SHA-256: `9d1976eb178f1c62adac7397e6b88c70b8975ab1dfe42d2eb6176d22aec6e8ab`.

## Checks performed

- XML parsing passed.
- Kotlin delimiter scan passed.
- `git diff --check` passed.
- The v2→v3 migration SQL was extracted and executed against an in-memory SQLite v2 schema: all 11 statements passed, new columns/indexes were created, and a cached row retained its data with progressive defaults.
- Unit coverage was added for timeline grouping/scrub targets, placeholder metadata, visible-window priority/cancellation policy, progressive entity mapping/preservation, and TDLib photo/document JSON mapping.

## Validation still required

`./gradlew test --no-daemon` could not start because this sandbox has no Java runtime (`JAVA_HOME` is unset and `java` is absent). No Android compilation, APK installation, profiling, or device test has been performed. Therefore the requested “flinging through thousands of photos shows no blank tiles or visible stutter” criterion is **not yet validated**.

On a Java/Android-equipped workstation, run the unit tests and a debug build, then validate on API 26 and a current API device with a large synced channel: fling and scrub across thousands of items, pinch through all three layouts, long-press/drag selection with edge auto-scroll, and profile blank tiles, dropped frames, memory, and off-screen TDLib cancellation. Existing credential exclusions in `.gitignore` remain unchanged.
