# Phase 6 — Albums and library

## Implemented

- **Albums and favorites:** custom album titles and memberships are committed to local app
  preferences and published through a `StateFlow`, so open screens update immediately and a new
  process reads the saved albums. Favorites, lock state, trash timestamps, and local-copy state
  remain in Room and are preserved when TDLib refreshes a message. Native Telegram albums and
  automatic caption-hashtag albums exclude locked and trashed rows.
- **Multi-select actions:** Photos long-press/drag selection now has Share and Download actions.
  Search, Albums, and Library use the same shared selection toolbar. Actions reload the selected
  rows, reject locked/trashed/unsupported or missing entries, and use the existing original-file
  download, `FileProvider` share, and Pictures download implementations. Pre-Android-10 storage
  permission handling is retained.
- **Trash and recovery:** moving to trash does not delete channel content. Restore remains guarded
  by the strict 30-day interval in both the UI and Room update. After that interval, permanent
  deletion requires fresh explicit confirmation; the legacy automatic purge is cancelled and a
  failed remote deletion retains the row.
- **Locked folder:** strong-biometric authentication gates access. Search results are refiltered
  against current locked/trashed collections, ordinary detail reads exclude trash, and viewer
  candidates no longer retain a trashed full image. There is no app-widget provider in this
  repository; the public timeline/library/search queries exclude locked rows, so no widget path
  exposes them.

## Validation performed in this workspace

- `git diff --check` and XML parsing passed.
- Delimiter/structural checks passed for every edited Kotlin file, including the new selection
  toolbar.
- A SQLite simulation of the DAO restore predicate passed immediately before the 30-day boundary,
  rejected restoration exactly at the boundary, and confirmed that touching an already-trashed row
  does not restart its clock.
- Added regression coverage for hashtag exclusion of locked/trashed items, Room mapping of
  favorite/lock/trash/local-copy fields, and preservation of those fields across TDLib refreshes.

## Not run / device acceptance still required

No Java runtime, Android SDK, ADB, or usable Gradle distribution is available in this sandbox, so
the new Kotlin/JUnit tests and a full Android build have **not** been executed. The SQLite and
structural checks are not substitutes for Room, Compose, biometric, or TDLib device tests.

1. Create a custom album from several selected photos, favorite one, restart the app, and verify
   both survive; synchronize a caption edit and verify the favorite remains.
2. In Photos, Search, Albums, and Library, select multiple cached and remote photos and verify
   multi-share and multi-download, including permission denial on an older supported Android.
3. Move a photo to trash and confirm its channel post remains. Restore it before 30 days and verify
   that it returns without a channel deletion. Check the exact expiry boundary, verify that no
   automatic purge occurs, and test confirmed deletion and remote-failure retention on a
   device/test channel.
4. Lock a photo and verify it is absent from search, memories, timeline, albums, and any future
   widget query. Unlock with a strong biometric, re-lock, and repeat.
