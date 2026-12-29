# Phase 7 — Smart search and resumable on-device indexing

## Implemented in this branch

- **Offline Room search:** caption, original file name, ML Kit labels, Latin OCR text, identifiers,
  favorites, and optional `yyyy-MM-dd` / `yyyy-MM` ranges. Locked and trashed photos remain excluded.
  Search reads Room directly and does not require TDLib or network access.
- **Search controls:** field filter chips, a persistent search bar, recent-search entries, and
  suggested categories derived from visible indexed photos. Suggestions include label and OCR terms
  such as `dog` and `receipt`, plus caption, file-name, and favorites shortcuts.
- **Durable history:** recent requests are stored in the new Room `search_history` table, including
  their field filter and date/month criteria. Repeating a request moves it to the front and history
  is bounded to eight entries. Local cache clearing on logout also clears this history.
- **Motion:** `AnimatedContent` transitions between recent/suggested content and the results grid
  beneath the persistent search bar. The transition respects Android's animator-duration setting.
- **Room v6:** `MIGRATION_5_6` adds durable ML attempt count, next retry time, and error state to
  existing media rows and creates the recent-search table/index. The migration is registered with
  the existing v1→v5 migrations.
- **Charging-constrained indexing:** ML Kit image labeling and Latin text recognition run in
  `SmartIndexWorker` with charging constraints. Results are stored locally for offline search.
- **Resume and retry:** `PENDING`, interrupted `INDEXING`, and retryable `FAILED` rows remain
  durable. Interrupted rows are recovered on the next run; failed rows wait for their persisted
  backoff; attempts are capped at four. Missing files use the same durable failure/backoff path,
  so a later retry or download can resume them; a parked row can also be explicitly requeued when
  a download makes the file available. Scheduling uses `ExistingWorkPolicy.KEEP` rather than
  replacing active work.

## Validation performed in this workspace

- Kotlin grammar parsing passed for all 19 changed/new Kotlin files; XML parsing passed for all 14
  project XML files; `git diff --check` passed.
- The actual DAO query strings were extracted and executed against an in-memory SQLite schema.
  Eight cases covered offline caption/file/label/OCR searches, favorites, date bounds, and
  locked/trashed exclusion. Interrupted-index recovery SQL passed both requeue and attempt-cap
  cases.
- The exact five `MIGRATION_5_6` statements were executed against a synthetic v5 database. The
  existing media row and its values were preserved, new columns received their defaults, and the
  history table/index/defaults were verified.
- Added JUnit regression sources for suggestion derivation, retry/backoff eligibility, recent-search
  mapping, and smart retry-field mapping. **These JUnit tests have not been executed in this
  sandbox.** The requested Gradle test command stopped before execution with `JAVA_HOME is not set
  and no 'java' command could be found in your PATH`; there is also no Android SDK or ADB.
- No full Gradle build, Room compiler run, Compose compile, APK install, ML Kit model test, or
  device/process-death test has run. Syntax and SQLite checks are not substitutes for those tests.

## Required device acceptance

1. With the device charging, index photos containing a dog and a receipt. Confirm on-device labels
   and Latin OCR are stored, then search `dog` and `receipt` with the Labels and OCR chips.
2. Enable airplane mode after indexing and repeat caption, file-name, date, and month searches.
   Confirm results and recent searches still work without TDLib or a network connection.
3. Apply each filter chip and verify date/month bounds, locked-item exclusion, suggestions, and the
   animated transition to results. Restart the app and confirm recent searches remain available.
4. Stop the process/worker during an `INDEXING` row and restart while charging. Confirm that row is
   recovered rather than skipped. Verify transient failures honor their durable retry time and the
   four-attempt cap; verify a missing file is requeued after its download completes.
5. Confirm indexing does not run on battery and that one corrupt image does not prevent other
   photos from being indexed.

## Environment notes

- ML Kit model availability is device/Play-services dependent. Once labels/OCR are stored in Room,
  search is offline; this branch does not claim that a missing ML model can be downloaded offline.
- WorkManager's exponential retry schedules worker attempts, while the durable per-photo timestamp
  controls when ML processing is actually eligible. A worker retry is not an extra ML attempt.
- The recent-search table is local user data and is removed with the other local cache data on
  logout. No cloud search or indexing service is used.
