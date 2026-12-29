# Phase 1 implementation manifest

## Status

Phase 1 source is implemented on `arena/f0195cd5-my-gallery`. **Android compilation, native
builds, installation, and device acceptance are still unverified in this workspace.** The
acceptance criterion “all channel images are listed and a new post appears within seconds while
the app is open” has not been tested and is not claimed as passed.

## Included source

- Animated phone-number, authentication-code, and 2FA password screens using the existing
  Compose/Material 3 navigation and theme.
- Official TDLib JSON requests for `setAuthenticationPhoneNumber`, `checkAuthenticationCode`,
  `checkAuthenticationPassword`, `checkChatInviteLink`, `joinChatByInviteLink`,
  `searchChatMessages`, `getMessage`, `downloadFile`, and `logOut`.
- Invite resolution followed by an access check. A zero `chatInviteLinkInfo.chat_id` goes directly
  to `joinChatByInviteLink`; for a visible chat, only the pinned access error (`Can't access the
  chat`, with legacy membership errors also recognized) triggers a join. Unrelated errors do not.
- Background photo and image-document history passes. Each pass persists
  `foundChatMessages.next_from_message_id` in Room only after its successful batch transaction.
  Short or empty pages are not treated as completion by themselves. Zero cursors and cursors
  already requested finish the pass after indexing that response, preventing repeated-request
  loops without decoding the opaque cursor. A ready-state restart reconciles the newest page and
  resumes an incomplete cursor.
- Room v2 metadata for message/chat ID, native and remote unique file IDs, date/edit date, byte
  size, dimensions, caption, album ID, MIME type, local path, and download state. The v1→v2
  migration preserves existing rows and converts `remote_file_id` to `TEXT`.
- Live `updateNewMessage`, `updateMessageContent`, `updateMessageEdited`, `updateDeleteMessages`,
  and `updateFile` handling. New posts are inserted immediately; edits re-fetch the message;
  deletions remove only the corresponding local index rows.
- Bounded background downloads and decode-bounds dimension updates for image documents.
- Confirmed logout which calls TDLib `logOut`, clears Room media and sync state after the closed
  authorization update, and permits a fresh login afterward.

## Important files

```text
app/src/main/java/com/mygallery/tdlib/AndroidTdlibController.kt
app/src/main/java/com/mygallery/tdlib/TdlibMessageMapper.kt
core/src/main/java/com/mygallery/core/tdlib/TdlibController.kt
core/src/main/java/com/mygallery/core/domain/MediaItem.kt
data/src/main/java/com/mygallery/data/local/MediaItemEntity.kt
data/src/main/java/com/mygallery/data/local/ChannelSyncStateEntity.kt
data/src/main/java/com/mygallery/data/local/MediaDao.kt
data/src/main/java/com/mygallery/data/local/MediaDatabase.kt
data/src/main/java/com/mygallery/data/local/MediaDatabaseMigration.kt
feature/src/main/java/com/mygallery/feature/ui/login/
feature/src/main/java/com/mygallery/feature/ui/components/ChannelSyncBanner.kt
feature/src/main/java/com/mygallery/feature/ui/gallery/
feature/src/main/java/com/mygallery/feature/ui/navigation/
```

## Pinned TDLib details verified from source

The project remains pinned to TDLib `v1.8.72` commit
`54c71aa51458b0e4ab6cab2fda1fb61a35ccf607`. The implementation uses the flattened
`searchChatMessages(chat_id, topic_id, query, sender_id, from_message_id, offset, limit, filter)`
shape and `FoundChatMessages`, not older generated `TdApi.java` classes. The official source
shows that a short page can still have more history and that the request boundary is normalized
internally. The pager therefore follows new cursors, deduplicates boundary messages through Room
upserts, and stops on a zero or already-requested cursor.

## Build and device checklist (not run here)

- [ ] Install JDK 17+, Android Platform 37.1, Build Tools 37, and the native prerequisites.
- [ ] Run `./scripts/build-tdlib-android.sh` and verify both ARM native libraries.
- [ ] Run all four modules’ unit tests, `:app:lintDebug`, and `:app:assembleDebug`.
- [ ] Install `app/build/outputs/apk/debug/app-debug.apk` on an ARM device/emulator.
- [ ] Verify Room v1→v2 migration preserves an existing cached item.
- [ ] Sign in with phone, code, and (when enabled) 2FA password.
- [ ] Verify an already-joined channel is not joined again and a non-member join is required only
  when Telegram requests it.
- [ ] Interrupt history sync and verify the saved cursor resumes without duplicates.
- [ ] Verify every channel photo and image document is indexed and downloaded for display.
- [ ] Verify a new channel post appears within seconds while the app remains open.
- [ ] Verify edit and delete updates change/remove the corresponding local item.
- [ ] Verify confirmed logout clears both the TDLib session and Room cache, then login again.

## Validation performed in this workspace

Static XML/resource, package/path, delimiter, required-schema-token, and `git diff --check`
checks were run. A non-Android SQLite harness executed all nine v1→v2 migration statements against
an in-memory database and verified preserved v1 data, text remote IDs, and the sync table/indexes.
Pure-Kotlin cursor policy tests were added but could not be executed without a Java toolchain.
No Java/Android SDK or native toolchain is available, so no Gradle compilation,
APK generation, native build, installation, or on-device TDLib test has run.
