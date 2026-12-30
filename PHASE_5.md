# Phase 5 — Google Photos-style library features

## Implemented in this branch

- **Original device backup:** SAF folder picking, recursive photo discovery, SHA-256 duplicate detection, durable pause/resume, Wi-Fi/charging constraints, TDLib document upload progress, and verified-only space cleanup. Uploads use `inputMessageDocument` + `inputDocument` + `inputFileLocal`, preserving source bytes and EXIF rather than creating compressed `messagePhoto` posts. Each queue row has a stable caption marker and durable send-attempt state. Before every new send, recovery checks TDLib local outgoing history and channel/document search; ambiguous attempts stay reconcile-only instead of blindly posting again. WorkManager backoff and application restart hooks resume durable work without overriding pause.
- **Library organization:** favorites, user-created local albums, native Telegram albums, and automatic caption-hashtag albums. Locked and trashed items are excluded from ordinary library, search, timeline, albums, and memories.
- **Search:** caption, original file name, local/remote identifiers, ML labels, and OCR text, with optional `yyyy-MM-dd` and `yyyy-MM` ranges.
- **On-device intelligence:** bundled ML Kit image labeling and Latin text recognition run in a charging-constrained WorkManager request. Results are stored in Room and are searchable without sending photos to a server.
- **Memories:** same-day previous-year photos and a current-month auto-playing pan/zoom reel.
- **Non-destructive editing:** crop, 90-degree rotation, brightness, contrast, saturation, and filters render to a new app-owned JPEG. Common EXIF tags are copied when supported; the source item is not overwritten.
- **Trash and recovery:** moving an item to trash does not immediately delete channel content. Restore is blocked after the strict 30-day recovery boundary; permanent deletion becomes available only after that boundary and requires a fresh explicit confirmation. Touching an already-trashed row does not restart the clock. The legacy daily purge is cancelled; expired rows remain recoverable until the user confirms deletion, and a failed remote deletion retains the row.
- **Biometric locked folder:** strong-biometric authentication gates the locked folder. Locked rows are excluded from search and memory queries.
- **Sharing/downloads:** single and multiple selection, TDLib original download when necessary, `FileProvider` sharing, and public Pictures downloads.
- **Compressed-photo honesty:** `messagePhoto` items are marked separately from original image documents. The info sheet and editor explicitly state that only the posting date exists and Telegram supplied no EXIF for the compressed post.

## Validation performed here

- Compared the retained Room 1→2 and 2→3 migrations with the pre-Phase-5 file. The 3→4 migration rebuilds the media table into a canonical v4 schema, copies every existing row, and aligns SQL defaults with `@ColumnInfo`; it also creates the backup table.
- Verified the pinned TDLib v1.8.72 schema signatures for `inputFileLocal`, `inputDocument`, `inputMessageDocument`, `sendMessage`, `getMessage`, `getChatHistory`, `searchChatMessages`, `searchOutgoingDocumentMessages`, `resendMessages`, `downloadFile`, and `deleteMessages`. The pinned source also confirms that the message database restores interrupted sends and that temporary IDs use TDLib's encoded `MessageId` representation; positive temporary IDs are not treated as persistent.
- Verified the AndroidX EXIF constants/methods used by the editor and the folder-picker contract against official sources.
- Added core tests for hashtag albums, locked-item exclusion, memories/date ranges, exact trash boundaries, stable backup idempotency markers, and persistent-versus-temporary TDLib message IDs; extended mapper/entity tests and added a smart-index invalidation regression test.
- Ran tree-sitter parsing over 85 Kotlin files, whitespace/diff checks, XML parsing, and focused schema/column consistency checks. Executed the earlier complete 3→4 SQL sequence against a synthetic SQLite v3 database and the new 4→5 sequence against a synthetic v4 database, including recovery-column defaults, conservative legacy attempt flags, and the new index.
- Focused Kotlin 2.5.0 JVM compilation passed for the backup contracts/helper, TDLib contracts/message-ID helper, migration source, entity mapping, `BackupManager`, `LibraryWorker` retry policy, and `AndroidTdlibController` with temporary Android/WorkManager/Room stubs. Four idempotency tests, one entity-mapping test, and two message-ID tests passed in a lightweight JVM harness. Eight in-memory queue simulations passed: normal verified upload, pause/resume, lost-response reconciliation without a duplicate, ambiguous no-match staying reconcile-only, pre-send transient retry, duplicate suppression, confirmed explicit resend, and send-again adoption of an existing post. Additional pause-during-send and temporary-to-persistent-ID simulations passed. **No full Gradle build, Android/Room runtime compilation, Android lint, APK install, or device test has run because the Android SDK platform and ADB are unavailable; the stub/JVM checks are not a substitute for those tests.**

## Required validation notes

### Channel rights and backup

1. Use a channel where an administrator explicitly allows document posting. Confirm the app reads `can_send_documents` before queueing.
2. Back up a JPEG and a PNG from a picked folder. Confirm Telegram receives original documents, not compressed photo messages; compare source and uploaded bytes/EXIF where Telegram exposes them.
3. Interrupt an upload after the message is sent, then kill/restart the app and drop/restore the network. Confirm local-history/marker reconciliation verifies the existing message rather than creating a second post. Repeat with **Pause** during upload and after an app restart; resume must preserve the pause state and reconcile before sending.
4. If an interrupted send remains ambiguous, confirm that automatic retry does not post a duplicate. Use **Send again** only after checking the channel and confirming no matching post is visible; this explicit override is the escape hatch, not an automatic retry.
5. Try **Free up space** before verification (must fail) and after verification (original may be removed). Test both SAF write permission and denial.

TDLib verification checks the sent message/remote identity, upload completion, and byte count, and requires a persistent TDLib message ID before local cleanup. Temporary IDs remain recovery hints until TDLib resolves them; they are never accepted as permanent IDs. Verification does not independently re-hash the remote bytes; the local SHA-256 value is used for duplicate detection and source-change safeguards. The stable idempotency marker is the final line of the document caption and is visible to channel readers; it does not modify the uploaded source bytes or EXIF.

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
3. Move an item to trash, restore it before 30 days, and verify no channel deletion occurs. After expiry, verify that no automatic deletion occurs; then confirm permanent deletion and test remote-failure retention.
4. Check “On this day” and monthly auto-play, including pan/zoom motion and locked-item exclusion.

## Environment notes

- Phase 5 used Room v5. The 4→5 migration adds the stable backup marker and send-attempt flag;
  legacy nonterminal rows are conservatively marked for reconciliation. Phase 7 upgrades the
  database to v6 for durable recent searches and resumable ML indexing; see [PHASE_7.md](PHASE_7.md).
- Pause/resume is stored synchronously in the device-backup preferences so it survives process restart. Wi-Fi-only and charging-only constraints remain independently persisted.
- Transient backup worker retries are capped at five attempts per scheduled run with exponential backoff. An exhausted row remains durable for manual retry or application-restart recovery; ordinary queue drainage is not capped.
- Custom album titles/memberships are local app preferences; native Telegram album IDs are not overwritten.
- Verified cleanup of a content URI requires the persistable write grant. If Android denies it, the original remains and the error is shown. Cleanup rejects unsupported source paths and TDLib cache directories; trash deletion only removes files from the app-owned `edited-copies` directory.
- Public downloads use MediaStore on Android 10+; older supported devices use the legacy Pictures directory permission declared in the manifest.
