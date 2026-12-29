# My-Gallery

A private, offline-first Android photo gallery backed by a Telegram channel through TDLib.

## Phase 1 — offline gallery foundation

This phase contains the Android application shell and the local gallery experience:

- Kotlin, Jetpack Compose, Material 3, and dynamic color (Android 12+).
- Hilt dependency injection and MVVM with `StateFlow` / `Flow`.
- Room media index with Paging 3 and Coil 3 image rendering.
- Type-safe Navigation Compose routes and `SharedTransitionLayout` image transitions.
- Gallery and detail screens with loading, empty, error, and offline states.
- Cached photos remain visible when connectivity or a refresh fails.
- No delete operation is exposed. No photo or channel content is deleted by this phase.
- WorkManager is included as a dependency; background Telegram synchronization is phase 2.

**Not complete yet:** Telegram account authentication, invite-link resolution, channel history sync, TDLib downloads, background jobs, and confirmed deletion. The app does not pretend to sync in this phase.

## Toolchain

Verified stable pins as of 2026-12-29:

| Component | Version |
| --- | --- |
| Gradle | 9.9.4 |
| Android Gradle Plugin | 9.5.3 |
| Kotlin | 2.5.0 |
| KSP | 2.3.16 |
| Hilt / Dagger | 2.61 |
| Compose BOM | 2026.12.00 |
| Room | 2.8.5 |
| Paging | 3.5.3 |
| Navigation Compose | 2.10.2 |
| WorkManager | 2.12.0 |
| Coil | 3.7.0 |
| compileSdk | 37.1 |
| targetSdk / minSdk | 37 / 26 |

AGP 9 uses built-in Kotlin support, so there is intentionally no `org.jetbrains.kotlin.android` plugin.

## Local setup

Requirements:

- JDK 17 or newer.
- Android SDK Platform 37.1 and Build Tools 37.
- Android Studio Meerkat or a compatible command-line SDK installation.

```bash
cp local.properties.example local.properties
# Fill in local.properties only when phase 2 is implemented.
# Never commit local.properties.

./gradlew :app:assembleDebug
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

For a release build:

```bash
./gradlew :app:assembleRelease
```

Release minification is intentionally disabled in phase 1 until the complete app and TDLib native integration have been tested.

## Tests and static checks

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleDebug
```

### Phase 1 test checklist

- [ ] Cold start shows the gallery loading state, then the Room-backed empty state.
- [ ] Insert test media through the Room test suite and confirm the grid renders from the local index.
- [ ] Toggle airplane mode: the offline banner appears and cached items remain usable.
- [ ] Restore connectivity: the offline banner clears without losing the scroll position.
- [ ] Simulate a Room/paging failure: the full error state and Retry action appear.
- [ ] Simulate a refresh failure with cached items: the grid stays visible and the inline error appears.
- [ ] Open a photo and return: the shared image transition runs and back navigation works.
- [ ] Open a missing media ID: the detail empty state appears.
- [ ] Rotate and change dark/light mode: state is retained and dynamic color is used on supported devices.
- [ ] Confirm there is no delete button, delete DAO method, or unconfirmed destructive action.
- [ ] Run the 20,000-item scroll test in the later performance phase; measure jank and memory.

## Phases

1. **Offline foundation** — this phase.
2. **TDLib and sync** — user-account authentication, invite-link resolution, channel history, FLOOD_WAIT handling, Room upserts, and WorkManager.
3. **Media delivery and hardening** — thumbnail/full downloads, viewer actions, explicit-confirmation deletion, performance validation, and release signing.

See [docs/TDLIB.md](docs/TDLIB.md) for the verified TDLib schema and native-build constraints.
