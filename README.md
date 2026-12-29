# My-Gallery

A private, offline-first Android photo gallery backed by a user's Telegram channel through the
official TDLib library. This branch contains the **Phase 0 application foundation**: a
multi-module Android project, design tokens/themes, and a guarded TDLib bootstrap. It does not
yet synchronize channel photos or expose destructive actions.

## Modules

| Module | Responsibility |
| --- | --- |
| `app` | Application/activity entry point, build-time local configuration, Hilt binding, and official JSONJava TDLib implementation |
| `core` | Domain models, connectivity contract, TDLib state contract, color/typography/shape/spacing/motion tokens, and Material 3 themes |
| `data` | Room database/DAO/entities, Paging repository, and Android connectivity implementation |
| `feature` | Gallery/detail screens, MVVM ViewModels, type-safe Navigation Compose routes, shared transitions, Coil images, and UI states |

The project uses Kotlin, Compose, Material 3, dynamic color on supported devices, minSdk 26,
MVVM/UDF-style state flows, Coroutines/Flow, Hilt, Room, Paging 3, Coil 3, WorkManager as a
dependency for the later sync phase, type-safe Navigation Compose, and `SharedTransitionLayout`.
The performance target remains 60/120 fps with 20,000+ photos; it is not claimed as measured yet.

## Phase 0 included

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
- No delete operation and no automatic deletion of local or channel photos.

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
# Fill telegram.api_id, telegram.api_hash, and telegram.invite_link locally.
# The values come from https://my.telegram.org; do not commit this file.
```

The invite link is reserved for the later channel synchronization phase. API ID/hash are needed
for TDLib initialization. No real credentials are included in this repository.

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

Install it with `adb install -r app/build/outputs/apk/debug/app-debug.apk`. The complete Phase 0
test checklist and current validation status are in [PHASE_0.md](PHASE_0.md).

## Current implementation boundary

The app can show its local gallery and TDLib status without pretending that synchronization has
happened. Telegram phone/code/password authentication UI, invite-link resolution, channel
history sync, media downloads, WorkManager scheduling, confirmed deletion, and the 20,000-item
performance test remain later phases. A clean checkout needs the native build step before
TDLib can initialize on a device.

## Phase history

- **Phase 0 (current):** modules, themes/tokens, and guarded official TDLib bootstrap.
- **Phase 1 foundation (merged):** the original offline Room/Paging/Compose skeleton, retained in
  the module split above.
- **Later:** authentication and sync, media delivery, hardening, and performance validation.
