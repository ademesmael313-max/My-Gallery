# Phase 1 foundation hardening handoff

## Status

This is a bounded source patch to the existing project, not a new scaffold and not a claim that all
product acceptance criteria are complete. Telegram credentials were not read, generated, or
committed. The sandbox-root `local.properties` is absent; the Windows configuration was not
accessed.

## Complete files changed in this phase

The complete source files are saved at these workspace paths (new files are marked):

- `app/src/main/java/com/mygallery/MyGalleryApplication.kt`
- `app/src/main/java/com/mygallery/backup/BackupManager.kt`
- `app/src/main/java/com/mygallery/backup/TrashManager.kt`
- `app/src/main/java/com/mygallery/tdlib/AndroidTdlibController.kt`
- `app/src/main/java/com/mygallery/tdlib/TdlibConfig.kt`
- `app/src/main/java/org/drinkless/tdlib/JsonClient.java`
- `core/src/main/java/com/mygallery/core/backup/BackupContracts.kt`
- `core/src/main/java/com/mygallery/core/domain/DeletionConfirmation.kt` (new)
- `core/src/main/java/com/mygallery/core/tdlib/TelegramConfig.kt` (new)
- `core/src/test/java/com/mygallery/core/domain/DeletionConfirmationTest.kt` (new)
- `core/src/test/java/com/mygallery/core/tdlib/TelegramConfigTest.kt` (new)
- `data/src/main/java/com/mygallery/data/repository/GalleryRepository.kt`
- `feature/src/main/java/com/mygallery/feature/ui/library/LibrarySections.kt`
- `feature/src/main/java/com/mygallery/feature/ui/library/LibraryViewModel.kt`
- `README.md`
- `PHASE_5.md`
- `PHASE_6.md`
- `docs/TDLIB.md`
- `PHASE_1_HARDENING.md` (this handoff)

## Implemented and audited

- Telegram `api_id`, `api_hash`, and `invite_link` still come only from ignored root
  `local.properties`; parsing now trims values and leaves malformed IDs to the existing safe
  startup validation. No credential values are logged by the new parser.
- Permanent photo deletion and verified local-original cleanup now require an explicit confirmation
  argument at the repository/backup boundaries and a confirmation dialog in the library UI.
- The legacy daily trash purge is cancelled and its compatibility worker is a no-op. The 30-day
  recovery window, restore guards, app-owned-file checks, and remote-failure row retention remain.
- The official TDLib v1.8.72 JSONJava binding is restored byte-for-byte. Its SHA-256 matches the
  build script. The pinned schema hash and the used method signatures were checked against the
  official v1.8.72 source archive; GitHub's tag listing reported v1.8.72 as the newest stable tag
  on 2026-12-29.
- Existing Room/Paging grid rendering, gallery/detail loading/empty/error/offline handling, and
  exact `FLOOD_WAIT_<seconds>` delay-before-retry code were inspected. These are source audits,
  not device test results.

## Build steps on a Java/Android-equipped workstation

```bash
cp local.properties.example local.properties
# Fill telegram.api_id, telegram.api_hash, and telegram.invite_link locally.
# Never commit local.properties or paste its values into chat.

export ANDROID_SDK_ROOT="$HOME/Android/Sdk"  # adjust for the installation
./scripts/build-tdlib-android.sh

./gradlew :core:testDebugUnitTest :data:testDebugUnitTest \
  :feature:testDebugUnitTest :app:testDebugUnitTest \
  :app:lintDebug :app:assembleDebug

adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The native build needs the JDK, Android platform, NDK, CMake, and other tools listed in
`docs/TDLIB.md`. No Gradle build, APK, native library, or device installation was produced here
because Java and the Android SDK are unavailable.

## Test checklist

### Checks completed in this workspace

- [x] `git diff --check`.
- [x] Delimiter scan over all 14 changed source files.
- [x] TOML parsing and static assertions for configuration loading, confirmation guards, flood-wait
  delay, ignore rules, and the official binding hash.
- [x] Official TDLib v1.8.72 schema/archive inspection and required method-signature checks.

### Unit/build checks still to run

- [ ] Run the commands above, including `TelegramConfigTest`, `DeletionConfirmationTest`, and the
  existing `FloodWaitPolicyTest`.
- [ ] Build the official native libraries and debug APK; install on API 26 and a current API device.
- [ ] Verify missing/incompatible native-library errors remain safe and do not expose local paths.

### Device acceptance checklist

- [ ] Render cached Room photos before channel synchronization; verify loading, empty, error, and
  offline states on every destination, including Library, People, Discover, and Login.
- [ ] Sign in with the user's account and one configured invite channel; confirm there is no channel
  picker and no Bot API path.
- [ ] Interrupt channel sync, kill the process, and restart; verify the persisted cursor resumes
  without duplicate indexing. **Currently a known gap:** channel sync uses the application
  coroutine scope and is not WorkManager/process-death recovery.
- [ ] Exercise a controlled `FLOOD_WAIT_<seconds>` response and verify the stated wait before retry.
- [ ] Move a photo to trash and restore it before 30 days; confirm no channel deletion occurs.
- [ ] After expiry, dismiss/cancel the permanent-delete dialog and verify nothing is deleted. Confirm
  deletion and verify remote failure retains the row. Verify no daily automatic purge runs after
  restart.
- [ ] Verify “Free up space” requires confirmation, remains blocked before verification, and preserves
  the original when deletion is denied.
- [ ] Profile 20,000+ photos and measure 60/120 fps where supported. **Not measured; no performance
  claim is made.**

## Remaining acceptance gates

- Durable WorkManager channel-history recovery and process-death testing.
- Telegram-driven delete updates still remove the corresponding Room index row to mirror the
  channel; they do not delete original local files. If the confirmation rule is intended to cover
  synchronization-driven cache removal as well as user-initiated deletion, that needs a separate
  policy change.
- Complete four-state UI coverage on secondary screens.
- Independent latest-stable resolution of every Gradle dependency; existing pins were not changed.
- Full Gradle/Android compilation, native build, device tests, and measured large-gallery
  performance.
