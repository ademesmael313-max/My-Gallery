# Phase 1 foundation hardening handoff

## Status

This is a bounded source patch to the existing project, not a new scaffold and not a claim that all
product acceptance criteria are complete. The current reconciliation hardening is uncommitted.
Focused Kotlin compilation and unit tests were run with a temporary compiler and platform stubs;
full Gradle, Android, native, Room annotation-processing, and device validation remains pending.
Telegram credentials were not read, generated, or committed. The sandbox-root `local.properties`
is absent; the Windows configuration was not accessed.

## Key files changed in this phase

The relevant source files are saved at these workspace paths (new files are marked):

- `app/src/main/java/com/mygallery/MyGalleryApplication.kt`
- `app/src/main/java/com/mygallery/backup/BackupManager.kt`
- `app/src/main/java/com/mygallery/backup/TrashManager.kt`
- `app/src/main/java/com/mygallery/tdlib/AndroidTdlibController.kt`
- `app/src/main/java/com/mygallery/tdlib/TdlibMessageMapper.kt`
- `app/src/main/java/com/mygallery/tdlib/TdlibConfig.kt`
- `app/src/main/java/org/drinkless/tdlib/JsonClient.java`
- `core/src/main/java/com/mygallery/core/backup/BackupContracts.kt`
- `core/src/main/java/com/mygallery/core/domain/DeletionConfirmation.kt` (new)
- `core/src/main/java/com/mygallery/core/tdlib/TelegramConfig.kt` (new)
- `core/src/main/java/com/mygallery/core/tdlib/DownloadIdentity.kt` (new)
- `core/src/test/java/com/mygallery/core/tdlib/ReconciliationCursorTest.kt` (new)
- `core/src/test/java/com/mygallery/core/domain/DeletionConfirmationTest.kt` (new)
- `core/src/test/java/com/mygallery/core/tdlib/TelegramConfigTest.kt` (new)
- `data/src/main/java/com/mygallery/data/repository/GalleryRepository.kt`
- `data/src/main/java/com/mygallery/data/local/ChannelReconciliationEntity.kt` (new)
- `data/src/main/java/com/mygallery/data/local/LegacyMediaItemDuplicateEntity.kt` (new)
- `data/src/main/java/com/mygallery/data/local/MediaDatabase.kt`
- `data/src/main/java/com/mygallery/data/local/MediaDatabaseMigration.kt`
- `data/src/main/java/com/mygallery/data/di/DatabaseModule.kt`
- `data/src/test/java/com/mygallery/data/local/MediaRefreshSnapshotTest.kt` (new)
- `feature/src/main/java/com/mygallery/feature/ui/library/LibrarySections.kt`
- `feature/src/main/java/com/mygallery/feature/ui/library/LibraryViewModel.kt`
- `README.md`
- `PHASE_5.md`
- `PHASE_6.md`
- `docs/TDLIB.md`
- `PHASE_1_HARDENING.md` (this handoff)

## Implemented and audited

### Current reconciliation hardening

- Channel history now runs through `ChannelSyncWorker`; the worker waits for the authorized TDLib
  client instead of racing application startup. Durable pass, cursor, and observed-message tables
  are registered in Room v10 with additive 8→9 and 9→10 migrations. The 1→2 migration also preserves
  non-canonical v1 duplicate rows in `legacy_media_item_duplicates` instead of failing the unique
  chat/message index or discarding their cached data.
- Attempted cursors are persisted before network requests and normalized to TDLib server-ID
  boundaries. The pinned ordinary `getChatHistory` iterator excludes an exact offset-zero anchor;
  short pages continue, while a repeated nonzero cursor is rejected instead of accepting partial
  history. Filtered `searchChatMessages` passes independently reject repeated or boundary-colliding
  cursors and start a fresh observation pass rather than authorizing deletion. Only a complete,
  error-free two-filter pass can delete
  channel-missing rows; every candidate is checked with `getMessage`, and local-only edited copies
  are excluded.
- TDLib refreshes use update-existing/insert-new upserts rather than media-row `REPLACE`. Favorites,
  trash, locked/capsule state, cached files, and local-copy identity are preserved during merges.
  History/live writes require complete full and applicable thumbnail identities, including positive
  native IDs; download refresh may resolve a missing native ID before its final check. Unknown or
  malformed content is protected rather than treated as non-media deletion proof.
  Native album membership follows a supplied TDLib value; an omitted value is retained only for the
  same full file, not after a file identity change. Custom album memberships remain separate in
  `CustomAlbumStore`. Pre-download `getMessage` merges reject omitted or mismatched persistent
  identities.
- Gallery downloads verify persistent remote IDs, resolve missing native IDs through verified
  `getRemoteFile` responses, reject ambiguous rows, and apply file/failure updates only to the
  expected stable row, remote identity, and native file generation. Local/portable rows are excluded
  from channel upserts and identity-checked download updates.
- Direct gallery and archive downloads share native-request generation guards. Cancellation keeps
  ownership handles alive until native cancellation finishes, rechecks replacement requests before
  cache deletion, and fails closed during client teardown. Cache cleanup skips empty or protected
  path ownership, excludes edited/portable rows and canonical-path aliases, and rechecks file
  eligibility before deletion and Room clearing. Archive downloads remain non-gallery updates and
  require persistent server message IDs, verified remote identity when available, matching
  upload responses, and final SHA-256 verification.
- Focused regression tests cover remote identity matching, complete gallery identities, unknown
  content, repeated/ambiguous cursors, omitted full/thumbnail identities, changed identities, and
  preservation of local library state. With the temporary Kotlin 2.5.0 compiler, 43 core TDLib,
  31 data, and 7 mapper tests passed. The controller, worker, fake controller, and database module
  also type-checked with temporary Android/Room/WorkManager stubs. These are focused checks, not a
  Gradle or Room annotation-processing run; the wrapper's distribution download still failed with
  an SSL handshake error.

### Earlier hardening

- Earlier builds read Telegram `api_id`, `api_hash`, and `invite_link` only from ignored root
  `local.properties`. The current app enters API ID/hash in its Connection setup screen and stores
  them with Android Keystore; only the invite link remains a build-time value.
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
# Optionally fill telegram.invite_link locally; enter API ID/hash inside My Gallery.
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
because the Gradle distribution could not be downloaded and the Android SDK is unavailable.

## Test checklist

### Checks completed in this workspace

- [x] `git diff --check` and tree-sitter parsing of all 166 Kotlin files with zero syntax errors.
  These are syntax checks, not a substitute for the focused compilation described above.
- [x] Focused Kotlin 2.5.0 compilation of the pure domain/TDLib sources, Room/data sources with
  API stubs, the controller, worker, fake controller, and database module; 43 core, 31 data, and
  7 mapper tests passed. The compiler came from the integrity-verified npm distribution because
  the official release-asset redirect was outside the sandbox network allowlist.
- [x] A Gradle wrapper attempt using a temporary Java runtime; it failed while downloading
  `gradle-9.9.4-bin.zip` with `SSLHandshakeException`, so no Gradle task ran.
- [x] Executable cursor models for exclusive-anchor paging, short pages, normalization, repeated
  cursor rejection, strict collisions, and ambiguous resume detection.
- [x] TOML parsing and static assertions for configuration loading, confirmation guards, flood-wait
  delay, ignore rules, and the official binding hash.
- [x] Official TDLib v1.8.72 schema/archive inspection and required method-signature checks. The
  ordinary offset-zero exclusion was checked in pinned `OrderedMessage.cpp`; filtered-search cursor
  rounding and filtered-page advancement were checked in pinned `MessagesManager.cpp`.
- [x] SQLite execution of the complete Room 1→10 migration chain, actual DAO identity-update/failure
  SQL, reconciliation cleanup SQL, retention/proof checks, and a duplicate-v1 fixture proving that
  canonical and recovery rows are both preserved. This is not a Room annotation-processor or device
  migration test.
- [x] Pinned-source review of the ordinary empty-page race and filtered continuation behavior. The
  ordinary archive pager is explicitly best-effort; deletion reconciliation uses filtered cursors
  plus per-candidate `getMessage` verification.

### Unit/build checks still to run

- [ ] Run the full Gradle test/lint/assemble commands above on a Java/Android-equipped workstation.
  The focused tests above do not replace Gradle, Room annotation processing, or Android resource
  and dependency validation.
- [ ] Build the official native libraries and debug APK; install on API 26 and a current API device.
- [ ] Verify missing/incompatible native-library errors remain safe and do not expose local paths.

### Device acceptance checklist

- [ ] Render cached Room photos before channel synchronization; verify loading, empty, error, and
  offline states on every destination, including Library, People, Discover, and Login.
- [ ] Sign in with the user's account and one configured invite channel; confirm there is no channel
  picker and no Bot API path.
- [ ] Interrupt channel sync, kill the process, and restart; verify the WorkManager pass resumes
  from durable state without duplicate indexing or unsafe deletion. Implementation is present;
  this device test remains pending.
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

- WorkManager channel-history process-death and device testing, including an actual v1→v10 Room
  migration with duplicate legacy rows. Non-canonical duplicates are preserved in
  `legacy_media_item_duplicates` but intentionally remain inert gallery data pending manual recovery;
  no new Telegram identity is invented and no duplicate file row is silently discarded.
- Device verification of archive-listing behavior during an empty-page/getHistory race; the ordinary
  pager is best-effort and must not be treated as a complete-history proof.
- The refresh/`getRemoteFile` race remains unproven. Request generations, response identity checks,
  and row-ownership guards reduce stale-update risk, but focused stub tests do not establish that
  the native TDLib interleaving is fixed.
- Telegram-driven delete updates schedule a complete reconciliation instead of immediately deleting
  the corresponding Room index row. Row removal requires a clean pass and protects local-only
  edited copies; original local files are not deleted by reconciliation. Device verification of
  this behavior remains pending.
- Complete four-state UI coverage on secondary screens.
- Independent latest-stable resolution of every Gradle dependency; existing pins were not changed.
- Full Gradle/Android compilation, native build, device tests, and measured large-gallery
  performance.
