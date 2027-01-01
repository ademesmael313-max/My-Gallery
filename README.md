# My-Gallery

A private, offline-first Android photo gallery backed by a user's Telegram channel through the
official TDLib library. This branch contains the Phase 0 modular foundation, Phase 1 authentication
and synchronization, the Phase 2 timeline/progressive-image pipeline, the Phase 3 photo viewer,
the Phase 4 adaptive navigation shell, the Phase 5 library/backup feature set, Phase 6
albums/library hardening, Phase 7 smart search/resumable indexing, Phase 8 People/faces source, and
Phase 9 memory stories/non-destructive editing.
Device acceptance remains pending; see [PHASE_1.md](PHASE_1.md), [PHASE_2.md](PHASE_2.md), [PHASE_3.md](PHASE_3.md),
[PHASE_4.md](PHASE_4.md), [PHASE_5.md](PHASE_5.md), [PHASE_6.md](PHASE_6.md),
[PHASE_7.md](PHASE_7.md), [PHASE_8.md](PHASE_8.md), and [PHASE_9.md](PHASE_9.md).
Phase 12 security/privacy hardening and its remaining device gates are documented in
[PHASE_12.md](PHASE_12.md).

## Modules

| Module | Responsibility |
| --- | --- |
| `app` | Application/activity entry point, build-time local configuration, Hilt binding, official JSONJava TDLib implementation, message mapping, and background sync/downloads |
| `core` | Domain models, connectivity contract, TDLib state/sync contracts, color/typography/shape/spacing/motion tokens, and Material 3 themes |
| `data` | Room v10 database/DAO/entities/migrations, including legacy duplicate recovery, encrypted People/face records, countable Paging repository, timeline metadata, backup records, durable recent searches, and Android connectivity implementation |
| `feature` | Animated login, adaptive navigation, timeline/detail screens, smart search/filter chips/recents/suggestions, albums, favorites, memories, backup/library controls, biometric lock, trash, editor, sharing/downloads, MVVM ViewModels, gestures/selection, and UI states |

The project uses Kotlin, Compose, Material 3, dynamic color on supported devices, minSdk 26,
MVVM/UDF-style state flows, Coroutines/Flow, Hilt, Room, Paging 3, Coil 3, type-safe Navigation
Compose, and `SharedTransitionLayout`. Channel history uses WorkManager with durable Room pass,
cursor, and observed-message state; the application coroutine scope handles live updates and
downloads. Process-death and device verification remain pending. The device-backup queue separately
uses durable Room state and WorkManager restart/backoff recovery. The performance target remains
60/120 fps with 20,000+ photos and is not measured yet.

## Phase 0 foundation

- `app`, `core`, `data`, and `feature` Gradle modules with a shared version catalog.
- Official TDLib **v1.8.72** JSONJava integration, pinned to commit
  `54c71aa51458b0e4ab6cab2fda1fb61a35ccf607`.
- Native build support for exactly `arm64-v8a` and `armeabi-v7a`, including ELF and 16 KB
  alignment checks. See [docs/TDLIB.md](docs/TDLIB.md).
- Light, dark, and pure-black Material 3 themes, optional dynamic color, and edge-to-edge
  activity rendering.
- Color, typography, shape, spacing, duration, easing, and spring tokens.
- Asynchronous TDLib initialization with configuration/native error states and exact
  `FLOOD_WAIT_<seconds>` delay handling.
- Existing Room-first gallery/detail behavior, loading, empty, error, and offline states.
- No channel-photo delete operation in the Phase 0 foundation; Phase 5 adds recovery-window- and confirmation-guarded deletion.

## Phase 1 source included

- Animated phone, code, and 2FA password login screens.
- Invite-link resolution with direct joining when TDLib reports no pre-join chat access, and a
  membership-error fallback for visible chats.
- Resumable WorkManager `searchChatMessages` passes for photos and image documents, with attempted
  cursors persisted before requests, normalized to TDLib server-ID boundaries, and each observed
  page committed transactionally. Ordinary Saved Messages history uses exclusive offset-zero
  anchors; repeated or boundary-colliding cursors fail closed instead of authorizing partial
  reconciliation or deletion.
- Message ID, native file ID, remote unique file ID, date/edit date, size, dimensions, caption,
  album ID, MIME type, local path, and download state in Room v2.
- Live new, edited, deleted, and file-completion updates.
- Confirmed logout of the TDLib session and clearing of the local gallery/sync cache.

## Phase 2 source included

- Date-grouped day/month/year timeline with sticky headers, continuous pinch zoom, a haptic scrubber,
  and long-press/drag multi-selection with edge auto-scroll.
- Countable Paging placeholders and bounded jump loading for large galleries.
- Blurred minithumbnail → thumbnail → full-image layers, with independent Room v3 source metadata.
- Visible-window download priorities, active off-screen cancellation, and stale-request protection.

See [PHASE_2.md](PHASE_2.md) for implementation details and the remaining device/profile gate.

## Phase 3 source included

- Shared tile/viewer transitions with a mounted grid, ordered paging, pinch/double-tap zoom,
  bounded fling, and interruptible swipe-down dismissal.
- Predictive back, an animated metadata/EXIF sheet, ambient photo color, spring motion, haptics,
  and system animation-scale handling.
- Bounded viewer metadata windows and explicit grid/viewer download handoff. See
  [PHASE_3.md](PHASE_3.md) for the interaction model and remaining device checks.

## Phase 4 source included

- Floating pill and tablet/foldable rail navigation with a morphing active indicator.
- Scroll-direction bar visibility and a selection action toolbar backed by shared grid state.
- Type-safe tab routes with saved back stacks and restored lazy-list state. See
  [PHASE_4.md](PHASE_4.md) for the destination-content boundary and remaining device checks.

## Phase 5 source included

- Original-document device backup with durable pause/resume, duplicate detection, progress,
  Wi-Fi/charging options, marker-based restart/network reconciliation, and verified-only cleanup.
- Search, custom/native/hashtag albums, favorites, on-device ML Kit labels/OCR, memories, and
  biometric locked-folder behavior.
- Non-destructive editing, 30-day trash recovery with confirmation-only permanent deletion, and
  single/multiple sharing and downloads. Compressed Telegram photo info sheets explicitly disclose
  the lack of EXIF.

See [PHASE_5.md](PHASE_5.md) for implementation details and the separate channel-rights, ML Kit,
biometric, and device validation gates.

## Phase 7 source included

- Offline caption/file-name/label/OCR search with date/month ranges and field filter chips.
- Durable recent searches, indexed-label/OCR suggestions, and an animated results transition.
- Room v6 recent-history and resumable-indexing migrations, charging-constrained ML Kit work,
  durable retry/backoff state, and interrupted-item recovery. See [PHASE_7.md](PHASE_7.md) for
  validation limits and the required device/process-death checks.

## Phase 8 source included

- Opt-in ML Kit face detection and verified-on-device TensorFlow Lite embedding pipeline.
- Room v7 encrypted People/face storage, durable manual corrections, background retry state, and
  logout cleanup.
- People tab, person pages/search, shared face-circle transition, and one-tap group deletion.
- No recognition weights are bundled; model provenance and checksum gates are documented in
  [FACE_MODEL.md](docs/FACE_MODEL.md). See [PHASE_8.md](PHASE_8.md) for validation limits.

## Toolchain pins

| Component | Version |
| --- | --- |
| Gradle | 9.9.4 (wrapper SHA-256 pinned) |
| Android Gradle Plugin | 9.5.3 |
| Kotlin / Compose compiler | 2.5.0 |
| KSP | 2.3.16 |
| Hilt / Dagger | 2.61 |
| Compose BOM | 2026.12.00 |
| Core | 1.20.0 |
| Room | 2.8.5 |
| Paging | 3.5.3 |
| Navigation Compose | 2.10.2 |
| AndroidX Activity Compose | 1.13.1 |
| AndroidX ExifInterface | 1.4.2 |
| WorkManager | 2.12.0 |
| Coil | 3.7.0 |
| Coroutines | 1.11.0 |
| kotlinx.serialization | 1.13.0 |
| compileSdk | 37.1 |
| targetSdk / minSdk | 37 / 26 |

AGP 9 provides built-in Kotlin support, so there is intentionally no separate
`org.jetbrains.kotlin.android` plugin.

## Build steps

### 1. Install the Android toolchain

Install JDK 17+, Android Platform 37.1, Build Tools 37, NDK `23.2.8568313`, and CMake
`3.22.1`. The native build also needs Bash, Git, curl/wget, Make, Perl, PHP CLI, gperf, and
Ninja. See [docs/TDLIB.md](docs/TDLIB.md) for the official SDK package commands.

### 2. Supply local configuration (never commit it)

```bash
cp local.properties.example local.properties
# Optionally fill telegram.invite_link locally if your channel requires it.
# Do not commit this file. API ID/hash are entered inside My Gallery instead.
```

The invite link is used after authorization to resolve the configured channel. API ID/hash are
entered on My Gallery’s **Connect Telegram** screen and encrypted in private on-device storage;
they are not required in `local.properties` or source. No real credentials are included here.

### 3. Generate the official native libraries

```bash
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"  # adjust for your installation
./scripts/build-tdlib-android.sh
```

This clones and hash-checks the pinned official source, builds static OpenSSL and TDLib JSONJava,
and writes:

```text
app/src/main/jniLibs/arm64-v8a/libtdjsonjava.so
app/src/main/jniLibs/armeabi-v7a/libtdjsonjava.so
```

These generated files are ignored by Git. The script stops if the source/schema pin, ABI, or
16 KB `arm64-v8a` alignment is wrong. Do not substitute the standard `libtdjni.so` binding or an
unverified third-party archive.

### 4. Build and test

```bash
./gradlew :core:testDebugUnitTest :data:testDebugUnitTest \
  :feature:testDebugUnitTest :app:testDebugUnitTest \
  :app:lintDebug :app:assembleDebug
```

Debug APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Install it with `adb install -r app/build/outputs/apk/debug/app-debug.apk`. The Phase 0 and Phase 1
checklists and current validation boundaries are in [PHASE_0.md](PHASE_0.md) and
[PHASE_1.md](PHASE_1.md).

## Current implementation boundary

The source now contains Phase 1 authentication, sync, live-update, download, and logout paths,
the Phase 2 timeline and progressive-image pipeline, the Phase 3 photo viewer, the Phase 4
adaptive navigation shell, the Phase 5 library/backup feature set, Phase 6 albums/library
hardening, Phase 7 smart search/resumable indexing, and Phase 8 People/faces source. A clean checkout still needs the native
build step before TDLib can initialize on a device. This workspace has no Android SDK or full
Android Gradle toolchain. Kotlin grammar parsing and focused SQLite/migration checks passed;
full Android/Gradle compilation, APK generation, installation, Phase 7 JUnit execution, and device
acceptance tests have not run in this workspace. No synchronization, “new post within seconds,”
or large-gallery performance result is claimed without a configured-device test. See
`PHASE_7.md` for current Phase 7 checks, `PHASE_6.md` for earlier hardening, and `PHASE_5.md` for
recovery checks; the 20,000-item performance test remains a later gate.

## Phase history

- **Phase 0 (merged):** modules, themes/tokens, and guarded official TDLib bootstrap.
- **Phase 1 foundation (merged):** the original offline Room/Paging/Compose skeleton, retained in
  the module split above.
- **Phase 1 source:** authentication, channel sync, Room v2, live updates, downloads, and logout.
- **Phase 2 (merged):** timeline gestures, countable paging, progressive images, Room v3, and
  visible-window downloads; Android/device acceptance remains pending.
- **Phase 3 (merged):** photo viewer gestures, shared transitions, predictive back,
  metadata/EXIF sheet, ambient color, and animation-scale handling; device acceptance pending.
- **Phase 7 (current branch):** offline smart search, recent/filter/suggestion UI, animated
  results, Room v6 history, and resumable charging-constrained indexing; build and device
  acceptance pending.
- **Phase 6 (merged):** persistent custom-album updates, multi-select share/download across
  gallery destinations, trash restoration hardening, and locked/trashed viewer filtering.
- **Phase 5 (merged):** library organization, backup, ML indexing, memories, editing, trash recovery,
  biometric lock, and sharing/downloading.
- **Phase 4 source:** adaptive pill/rail navigation, scroll-aware bar visibility, selection actions,
  and saved tab state.
- **Later:** remaining hardening, process-death recovery for other background features, and
  performance validation.
