# Phase 5 — Google Photos-style library features

## Implemented in this branch

- **Original device backup:** SAF folder picking, recursive photo discovery, SHA-256 duplicate detection, persistent retry state, Wi-Fi/charging constraints, TDLib document upload progress, and verified-only space cleanup. Uploads use `inputMessageDocument` + `inputDocument` + `inputFileLocal`, preserving source bytes and EXIF rather than creating compressed `messagePhoto` posts. A sent message ID is persisted before verification; retry verifies that ID instead of blindly posting a duplicate.
- **Library organization:** favorites, user-created local albums, native Telegram albums, and automatic caption-hashtag albums. Locked and trashed items are excluded from ordinary library, search, timeline, albums, and memories.
- **Search:** caption, original file name, local/remote identifiers, ML labels, and OCR text, with optional `yyyy-MM-dd` and `yyyy-MM` ranges.
- **On-device intelligence:** bundled ML Kit image labeling and Latin text recognition run in a charging-constrained WorkManager request. Results are stored in Room and are searchable without sending photos to a server.
- **Memories:** same-day previous-year photos and a current-month auto-playing pan/zoom reel.
- **Non-destructive editing:** crop, 90-degree rotation, brightness, contrast, saturation, and filters render to a new app-owned JPEG. Common EXIF tags are copied when supported; the source item is not overwritten.
- **Trash and recovery:** moving an item to trash does not immediately delete channel content. Restore is blocked after the strict 30-day recovery boundary; permanent deletion becomes available only after that boundary. Touching an already-trashed row does not restart the clock. A daily worker purges only expired rows and retains them if channel deletion fails.
- **Biometric locked folder:** strong-biometric authentication gates the locked folder. Locked rows are excluded from search and memory queries.
- **Sharing/downloads:** single and multiple selection, TDLib original download when necessary, `FileProvider` sharing, and public Pictures downloads.
- **Compressed-photo honesty:** `messagePhoto` items are marked separately from original image documents. The info sheet and editor explicitly state that only the posting date exists and Telegram supplied no EXIF for the compressed post.

## Validation performed here

- Compared the retained Room 1→2 and 2→3 migrations with the pre-Phase-5 file. The 3→4 migration rebuilds the media table into a canonical v4 schema, copies every existing row, and aligns SQL defaults with `@ColumnInfo`; it also creates the backup table.
- Verified the pinned TDLib v1.8.72 schema signatures for `inputFileLocal`, `inputDocument`, `inputMessageDocument`, `sendMessage`, `getMessage`, `downloadFile`, and `deleteMessages`.
- Verified the AndroidX EXIF constants/methods used by the editor and the folder-picker contract against official sources.
- Added core tests for hashtag albums, locked-item exclusion, memories/date ranges, and the exact 30-day trash boundary; extended mapper tests for compressed photos and document filenames and added a smart-index invalidation regression test.
- Ran tree-sitter parsing over 80 Kotlin files, whitespace/diff checks, XML parsing, and focused schema/column consistency checks. Executed the complete 3→4 SQL statement sequence against a synthetic SQLite v3 database, including row copying, all indexes, backup-table creation, and new-column defaults. **No Gradle build, Kotlin/Android compilation, Android lint, APK install, or device test has run in this sandbox because a full JDK, the Android SDK platform, and ADB are unavailable; attempts to obtain a toolchain were blocked by the sandbox network.**

## Required validation notes

### Channel rights and backup

1. Use a channel where an administrator explicitly allows document posting. Confirm the app reads `can_send_documents` before queueing.
2. Back up a JPEG and a PNG from a picked folder. Confirm Telegram receives original documents, not compressed photo messages; compare source and uploaded bytes/EXIF where Telegram exposes them.
3. Interrupt an upload after the message is sent. Retry and confirm it verifies the existing message rather than creating a second post.
4. Try **Free up space** before verification (must fail) and after verification (original may be removed). Test both SAF write permission and denial.

TDLib verification checks the sent message/remote identity, upload completion, and byte count. It does not independently re-hash the remote bytes; the local SHA-256 value is used for duplicate detection and source-change safeguards.

### ML Kit

1. Sync photos containing a dog and a receipt while the device is charging.
2. Confirm `smart_labels` and `smart_text` are populated on-device and that `dog` / `receipt` searches find the expected items.
3. Confirm indexing does not run on battery and that a missing/corrupt image does not stop other items.

### Biometrics

1. Enroll a strong device biometric, lock a photo, and verify it disappears from timeline, search, albums, and memories.
2. Unlock the locked folder and confirm only authenticated access reveals it; re-lock and repeat.

### Device and library behavior

1. Test single and multiple share/download actions with both cached and remote originals.
2. Edit crop/rotation/adjustments/filters and confirm a new copy is saved while the original remains unchanged.
3. Move an item to trash, restore it before 30 days, and verify no channel deletion occurs. After expiry, verify cleanup and failure retention.
4. Check “On this day” and monthly auto-play, including pan/zoom motion and locked-item exclusion.

## Environment notes

- Custom album titles/memberships are local app preferences; native Telegram album IDs are not overwritten.
- Verified cleanup of a content URI requires the persistable write grant. If Android denies it, the original remains and the error is shown. Cleanup rejects unsupported source paths and TDLib cache directories; trash deletion only removes files from the app-owned `edited-copies` directory.
- Public downloads use MediaStore on Android 10+; older supported devices use the legacy Pictures directory permission declared in the manifest.
