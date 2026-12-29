# Phase 10 — Unique visual discovery

## Implemented source

- **Cloud glow:** `CloudStatusRing` adds a compact cloud/download/offline badge to timeline,
  library, memory, and color-result tiles. Cloud state is observed separately from timeline dates,
  so downloads do not rebuild timeline grouping. Offline means a real local path exists.
- **Year river:** the Photos Discover action opens a lazy horizontal month timeline. Segment
  thickness uses square-root-scaled photo counts; tapping a month opens a photo-only filtered
  `MonthRoute` in the existing virtualized gallery.
- **Color search:** a Discover palette classifies sampled thumbnail colors into broad color
  families. Sampling runs on I/O in bounded batches with partial results and a lazy results grid;
  full-resolution photos are not decoded for the index. Results open the existing detail viewer.
- **Ambient frame:** a read-only detail viewer advances every five seconds only while Android
  reports charging. It pauses when charging stops, shows playing/paused status, and retains Back.
- **Performance:** the main timeline remains paged and lazy. Timeline metadata stays lightweight;
  cloud state and discovery miniatures use separate projections. Color filtering is dispatched
  away from the main thread.

## Validation performed in this workspace

- Tree-sitter grammar parsing passed for all changed/new Kotlin files.
- XML parsing, string-reference checks, and `git diff --check` passed.
- Added pure Kotlin regression tests for cloud states, month grouping/thickness, color classification,
  photo-only filtering, and placeholder metadata preservation.

These are static checks, not Android compilation or runtime validation. Java/Gradle/Android SDK and
an emulator or physical device are unavailable in this workspace, so the new JUnit tests and
Compose/Room/device behavior have not been executed.

## Device acceptance still required

1. Open Photos → Discover. Confirm all three entry points and return navigation.
2. Verify cloud-only, downloading (including thumbnail-only), and saved-offline rings on timeline,
   library, memory, and color-result tiles. Confirm tiles without a cloud source have no ring.
3. Scroll the main timeline and color results with a large library; confirm lazy rendering and no
   timeline rebuild on download updates. Tap several river months and verify only that month's photos
   appear, then use Back.
4. Tap each color and confirm matching photo results open in the viewer. Confirm videos, locked rows,
   trashed rows, and unknown color samples are excluded.
5. Open Ambient frame on battery and on a charger. Confirm it advances only while charging, pauses
   immediately when charging stops, resumes when charging returns, and can be dismissed with Back.
