# Phase 3 — Photo viewer and transitions

## Implementation

- The gallery and viewer share a `SharedTransitionLayout`. The grid stays mounted beneath the
  detail overlay so the current representative tile remains available for the return transition,
  including after paging to another photo. Caller-managed shared visibility keeps one source/target
  participant during a real transition; a non-shared tile copy remains behind the open viewer so
  touch dismissal can reveal it without starting an unintended return. Tile and viewer images use
  the same ID key, crop mode, and corner treatment.
- `PhotoViewer` provides horizontal paging, pinch and double-tap zoom, bounded pan/fling, and
  swipe-down dismissal. Dismissal progress is shared by touch and predictive back; the image
  follows the gesture, scales down, and reveals the grid through the overlay fade.
- Pager, pan, zoom, info-sheet, and dismissal animations are cancellable. A real drag or pinch
  cancels in-flight motion and rebases its starting coordinates; a simple tap does not cancel a
  settle. Positional springs do not bounce past a page or sheet boundary.
- Swipe-up opens an animated information sheet with capture date, byte size, dimensions, caption,
  and locally read EXIF fields when available. The sheet supports interruptible drag dismissal.
- Predictive back is enabled in the manifest and handled through `PredictiveBackHandler`. Ordinary
  back uses the shared-element return; a completed predictive gesture uses the same dismissal
  progress as touch. Back while the information sheet is open closes only the sheet.
- Ambient color is sampled from a bounded bitmap, with full-file → thumbnail → minithumbnail
  fallback. It is cross-faded as the current photo changes.
- `ANIMATOR_DURATION_SCALE == 0` switches viewer, sheet, shared-bounds, and color motion specs to
  zero-duration specs. A content observer updates when the system setting changes.
- Viewer metadata is loaded in a bounded ordered window. The sequence captured from the timeline
  layout at open time is retained for paging and return navigation. Lightweight timeline
  placeholders keep unloaded photos pageable; selecting one loads its full Room entity, and
  placeholders are excluded from TDLib visible-download forwarding. Full entities take precedence
  over placeholders when both are available.
- The focused tile is retained only while the viewer session is active and is cleared after the
  overlay exits. Grid touch and predictive back are consumed during that exit so another session
  cannot be started or navigation can fall through mid-transition. Visible-download ownership is
  handed from the grid to the viewer and back only after the overlay exit settles.

## Source checks

- Kotlin parser scan: no syntax errors in repository `.kt` files.
- `ViewerMathTest`: five tests passed using the temporary Kotlin compiler and a temporary
  JUnit-compatible assertion runner in `/tmp`.
- Additional viewer-math harness checks passed, including edge resistance, bounded windows,
  extreme aspect ratios, and non-finite input.
- XML parsing, feature string-reference scan, duplicate-import scan, and `git diff --check`
  passed.

These are source and pure-Kotlin checks, not an Android build or device test.

## Validation still required

The sandbox has no Android SDK or full JDK/Gradle Android toolchain, so Android compilation, lint,
APK installation, profiling, and device tests have not run. On an Android-equipped workstation:

1. Run `./gradlew :core:testDebugUnitTest :feature:testDebugUnitTest :app:assembleDebug`.
2. On API 26 and a current predictive-back device, verify tile open/return after several swipes,
   interrupted pager/zoom/dismissal gestures, info-sheet drag reversal, and predictive-back
   cancellation/completion.
3. Repeat with animator duration scale set to zero and confirm no motion remains.
4. Profile a large synced channel and recheck Phase 2 paging, placeholder, progressive-image, and
   visible-download behavior.

The Phase 2 Android/device validation gate remains pending as well.
