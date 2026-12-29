# Phase 4 — Adaptive navigation

## Implementation

- The authenticated gallery now has a nested, type-safe navigation graph with **Photos**, **Search**,
  **Albums**, and **Library** destinations. Tab changes use `saveState` and `restoreState` with a
  single-top launch, preserving each destination's back stack and Compose lazy-list state.
- Compact screens use a floating pill navigation bar. A spring-animated pill and color transition
  mark the active destination. Nested scrolling hides the bar for downward content movement and
  brings it back for upward movement; fling movement is handled as well.
- Selection is owned above the tab navigator and shared with `TimelineGrid`. The navigation surface
  cross-fades into a selection action toolbar with the selected count, Clear, and Done. Back exits
  selection mode before navigating away, opening the viewer leaves selection mode, and opening
  another tab from the rail also leaves it.
- Screens at least 600 dp wide use a Material 3 navigation rail. This covers tablets and unfolded
  foldables while folded/narrow devices retain the pill. Rail and pill content account for system
  bar insets.
- The existing Photos viewer, shared transitions, paging, timeline gestures, and download ownership
  remain in the Photos destination. Search, Albums, and Library are currently lightweight destination
  shells; their data-driven features are not part of this navigation phase.

## Source checks

- Kotlin parser scan: 63 repository Kotlin files, no syntax errors.
- XML parsing: 13 resource/manifest files passed.
- Feature string-reference and duplicate-import scans passed.
- `git diff --check` passed.

These are source checks, not an Android build or device test.

## Validation still required

The sandbox has no usable JDK, Android SDK, or Gradle distribution, so Android compilation, lint,
APK installation, and device testing have not run. The compile attempt stopped before Gradle
startup with `JAVA_HOME is not set and no 'java' command could be found in your PATH`. On an
Android-equipped workstation:

1. Run `./gradlew :core:testDebugUnitTest :data:testDebugUnitTest :feature:testDebugUnitTest :app:assembleDebug`.
2. Verify phone pill navigation, tablet/foldable rail navigation, and the active indicator at each
   breakpoint.
3. Scroll down and up in both directions, including a fling, and confirm the bar hides and returns
   without consuming list movement.
4. Switch among all four tabs after scrolling and navigating within a tab; confirm scroll positions
   and back stacks are restored. Repeat after process recreation where supported.
5. Long-press and drag-select photos, then verify Clear, Done, Back, and viewer opening. Repeat with
   animator duration scale set to zero.

The earlier Phase 2 and Phase 3 Android/device validation gates remain pending as well.
