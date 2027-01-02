# TDLib integration notes

## Pinned upstream and binding

This project uses the **official TDLib JSONJava binding** (a Java client for TDLib's JSON
interface), not the Telegram Bot API.
The stable pin is:

- Tag: `v1.8.72`
- Commit: `54c71aa51458b0e4ab6cab2fda1fb61a35ccf607`
- Schema: `td/generate/scheme/td_api.tl`
- Schema SHA-256: `9d1976eb178f1c62adac7397e6b88c70b8975ab1dfe42d2eb6176d22aec6e8ab`
- Official `JsonClient.java` SHA-256: `e92666f288e599d1c55bf5d24774f5e3e890b0999b0629931a7cf627a4323510`

As of 2026-12-29, the GitHub tag listing reports `v1.8.72` as the newest stable tag and does not
return a `v1.8.73` tag. The project does not silently track `master`.

The app uses `org.drinkless.tdlib.JsonClient` and `libtdjsonjava.so`. It does **not** mix the
standard Java JNI `Client.java`/`TdApi.java`/`libtdjni.so` integration with this binding. The
official `JsonClient.java` is checked in; native `.so` files are generated locally and ignored by
Git. `scripts/build-tdlib-android.sh` verifies both source hashes before building.

## Current schema checks

The following signature was read from the pinned schema, not copied from an older example:

```text
setTdlibParameters use_test_dc:Bool database_directory:string files_directory:string database_encryption_key:bytes use_file_database:Bool use_chat_info_database:Bool use_message_database:Bool use_secret_chats:Bool api_id:int32 api_hash:string system_language_code:string device_model:string system_version:string application_version:string = Ok;
```

The fields are flattened on the request. The old nested `TdlibParameters` object and the old
`enable_storage_optimizer` / `ignore_file_names` fields are not used. Phase 1 also uses the
flattened `searchChatMessages(chat_id, topic_id, query, sender_id, from_message_id, offset, limit,
filter) = FoundChatMessages` signature, `checkChatInviteLink`, `joinChatByInviteLink`,
`downloadFile`, and `logOut` from this same schema.

The current authorization states handled by the controller include:

```text
authorizationStateWaitTdlibParameters
authorizationStateWaitPhoneNumber
authorizationStateWaitCode
authorizationStateWaitPassword
authorizationStateWaitEmailAddress
authorizationStateWaitEmailCode
authorizationStateWaitOtherDeviceConfirmation
authorizationStateWaitRegistration
authorizationStateReady
authorizationStateLoggingOut
authorizationStateClosing
authorizationStateClosed
```

The JSONJava native methods are `createClientId`, `send`, `receive`, `execute`, and
`setLogMessageHandler`. Only one thread calls `receive` at a time. TDLib log callbacks are not
used because calling TDLib methods from that callback is prohibited.

## Phase 1 paging and membership notes

The official `v1.8.72` schema says `chatInviteLinkInfo.chat_id` is zero when the user has no
access before joining; that case goes directly to `joinChatByInviteLink`. For a visible chat, an
inaccessible history search may return `Can't access the chat`; that response, plus legacy
membership errors, triggers a join attempt. Other request failures remain visible as sync errors.

`foundChatMessages.next_from_message_id` is the next history boundary. Filtered reconciliation
follows each new nonzero cursor with `offset=0`; short pages can continue, and zero means completion.
A repeated or boundary-colliding cursor is rejected before the page is committed so it cannot
authorize partial reconciliation or deletion. Ordinary Saved Messages `getChatHistory` paging uses
the pinned iterator's exclusive offset-zero anchor and separately rejects repeated nonzero cursors.
Its `Messages` response has no continuation cursor, so an empty unfiltered page finishes that
best-effort archive-listing pager. This is not proof of complete history: pinned TDLib explicitly
warns that an empty answer can be a `getHistory`/`deleteMessages` race. Filtered reconciliation does
not rely on that boundary; it follows a response-provided cursor and verifies deletion candidates
with `getMessage`. A filtered `FoundChatMessages` page with a nonzero cursor can continue even when
filtering made the emitted array empty. Batch writes and cursor updates are atomic in Room; an
interrupted filtered request starts a fresh observation pass when its attempted cursor is ambiguous.

### Dual remote identity

The pinned schema defines two different opaque strings:

```text
remoteFile id:string unique_id:string is_uploading_active:Bool is_uploading_completed:Bool uploaded_size:int53 = RemoteFile;
getRemoteFile remote_file_id:string file_type:FileType = File;
```

`RemoteFile.unique_id` is the stable matching key, including across users. `RemoteFile.id` is the
opaque `remote.id` accepted by `getRemoteFile`; it is not interchangeable with `unique_id`. The
native numeric `File.id` remains only a process-local correlation handle and is never a remote
download identifier. The legacy Room column names are retained for compatibility:

- `remote_file_id` and `thumbnail_remote_file_id` store `unique_id`.
- New `remote_id` and `thumbnail_remote_id` columns store `remote.id`.
- Backup rows likewise retain `remote_file_id` for `unique_id` and add `remote_id` for `remote.id`.

Fresh gallery messages must provide valid values for both remote strings. Empty TDLib values are
unknown rather than permission to guess: incomplete gallery evidence is protected from deletion and
is not downloadable until a later verified refresh supplies the identity. Sync resolves a missing
native ID through `getRemoteFile` using a non-URL `remote.id`, and verifies both returned remote
fields before writing. Downloads refresh the exact channel message and check the expected
`unique_id`. A changed nonblank `remote.id` is accepted when the same native file ID and stable
`unique_id` are verified, or when the exact pre-request gallery row/chat/message snapshot still
matches with the same stable `unique_id`; all full/thumbnail, native, remote, and unique-ID
collision checks must pass. Otherwise the cached row remains unchanged and the operation fails
closed. Sync, file-resolution, and reconciliation writes
also require complete identities: if TDLib omits metadata that cannot be resolved, the cached row
remains unchanged instead of being overwritten with an incomplete snapshot. Saved Messages archive,
backup, and portable-restore verification retain their separate exact identity and byte checks.

`remote.id` may be an HTTP(S) URL. Such a value remains a valid opaque identity for matching and
archive preservation, but it is not treated as a download target by this app. TDLib requires
file-generation callbacks for those URLs; this integration does not implement them. Download,
verified-upload/backfill, and cache-cleanup eligibility therefore require a non-URL `remote.id`.
Channel persistence and download refreshes also reject URL-only complete identities before writing
Room, so they cannot overwrite cached state or become a later changed-identity trap. URL-only sync
evidence is protected rather than persisted as a downloadable channel row; portable archives may
still preserve it. URL-only identities stay protected from destructive actions.

The v1 database migration casts the old numeric `remote_file_id` to TEXT and sets `tdlib_file_id=0`.
That exact shape is only a compatibility marker, never proof of a new download. A legacy numeric
row with no separate `remote.id` is not used as a download target or backfill source; a verified sync
must establish the real identity first. Genuine all-digit or signed `unique_id` values remain valid
when TDLib supplies a positive native ID and a separate valid `remote.id`.

Request and download ownership generations are checked again before native sends, stale updates, and
cache cleanup. Archive upload verification also requires a matching persistent server message ID and
chat; temporary outgoing IDs are not durable archive locations. These guards do not prove the native
refresh/`getRemoteFile` interleaving is race-free; that remains a device-test gate.

### Room v11 and verified backfill

`MIGRATION_10_11` adds the two media download-ID columns, their indexes, and the backup `remote_id`
column. It deliberately does **not** copy `remote_file_id` into `remote_id`: the old value is
`unique_id`, while `getRemoteFile` requires `remote.id`. Existing unique-ID values and local state
are preserved; new download IDs start blank until verified sync/backfill.

Backup backfill is transactional and fails closed. It joins candidates on the legacy SQL column
`remote_file_id`, which stores the stable `unique_id`; the new `remote_id` column stores TDLib's
remote ID. It requires the exact stable `unique_id` plus a persistent channel message ID, excludes
local/portable rows. Every matching row must have a nonblank, complete, valid, non-URL download
identity, and all matches must agree on one distinct `remote.id`; a blank or conflicting match makes
the evidence ambiguous because a backup has no chat ID. Blank, malformed, incomplete, conflicting,
or ambiguous evidence does not produce a write. The final update also requires the backup target to
remain blank with the same
unique/message identity, so a concurrent verified value is never overwritten.

### Portable archives

Portable manifest **v2** stores full and thumbnail `unique_id` and `remote.id` independently and
authenticates all four values in the v2 archive ID. Export verifies the staged archive round-trip,
including both identities and actual bytes; restore preserves the authenticated values on restored
rows. A remote ID without its stable unique-ID counterpart, malformed values, and changed identities
are rejected rather than used as download targets.

The reader also accepts **v1** archives. Their old single remote value is restored as `remoteUniqueId`;
`remoteFileId` and thumbnail remote IDs remain blank. Unique-only portable rows can later resolve only
through an unambiguous verified synced identity, never by treating the old value as `remote.id`.

### Focused verification status

Earlier focused JVM runs were **113/0 core** (expanded pure-JVM audit), **38/0 data**, and
**9/0 mapper** tests. The controller, backup manager, and portable-library manager passed narrow
`kotlinc` source audits with temporary Android/WorkManager/Hilt stubs. A SQLite harness executed
the five v10→v11 migration
statements and verified preservation, blank initial download IDs, backfill rejection cases, concurrent
write protection, and full/thumbnail legacy-update guards.

These earlier runs are not Gradle, Android, Room annotation-processing, native TDLib, or device
results. The changed-remote-ID regression tests added with this reconciliation still require JVM
execution. The following remain release gates: run the module Gradle tests and Android build,
validate the generated Room v11 schema, install the APK, upgrade a real v10 database, restart TDLib
and verify `remote.id` resolution/downloads, exercise changed/ambiguous identity reconciliation and
rejection, and round-trip v1/v2 archives on a device or emulator.

## Exact native build

### Prerequisites

Use Linux or macOS with Bash, Git, curl or wget, a JDK 17+, Make, Perl, PHP CLI, gperf, Ninja,
and the Android SDK. Install these SDK packages (the official Android script expects these
specific versions):

```text
ndk;23.2.8568313
cmake;3.22.1
platforms;android-34
```

The app itself also needs Android Platform 37.1 and Build Tools 37 for compilation. Install that
platform through Android Studio or SDK Manager; the native script does not replace it.

Set the SDK location and run the repository script from the repository root:

```bash
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
# If using a different SDK location, set ANDROID_SDK_ROOT accordingly.
./scripts/build-tdlib-android.sh
```

The script performs all of these steps:

1. Clones `v1.8.72` into the ignored `.tdlib-build` directory and verifies the full commit ID.
2. Verifies the schema and official `JsonClient.java` SHA-256 values above.
3. Runs the official `example/android/build-openssl.sh` with static OpenSSL.
4. Runs the official `example/android/build-tdlib.sh` with `c++_static`, `JSONJava`, API 26,
   and exactly `arm64-v8a armeabi-v7a`.
5. Copies only these generated files into the app:

   ```text
   app/src/main/jniLibs/arm64-v8a/libtdjsonjava.so
   app/src/main/jniLibs/armeabi-v7a/libtdjsonjava.so
   ```

6. Checks ELF class/machine and checks that every `arm64-v8a` LOAD segment has `0x4000`
   (16 KB) alignment. The pinned TDLib CMake adds `-Wl,-z,max-page-size=16384` for 64-bit
   Android; the script verifies the result rather than assuming it.

The equivalent manual native commands, after installing the prerequisites, are:

```bash
git clone --branch v1.8.72 --depth 1 https://github.com/tdlib/td.git /tmp/tdlib-v1.8.72
cd /tmp/tdlib-v1.8.72
# Confirm: git rev-parse HEAD
# Confirm: 54c71aa51458b0e4ab6cab2fda1fb61a35ccf607
./example/android/build-openssl.sh \
  "$ANDROID_SDK_ROOT" 23.2.8568313 /tmp/tdlib-openssl OpenSSL_1_1_1w ""
./example/android/build-tdlib.sh \
  "$ANDROID_SDK_ROOT" 23.2.8568313 /tmp/tdlib-openssl \
  c++_static JSONJava 26 "arm64-v8a armeabi-v7a"
```

Then copy `example/android/tdlib/libs/<abi>/libtdjsonjava.so` to the corresponding
`app/src/main/jniLibs/<abi>/` directory and run the ELF checks in the repository script.
Do not use a prebuilt archive unless it is built from this same commit and JSONJava interface;
its ABI, schema, checksum, and page alignment must all be verified. Third-party prebuilt
releases are not treated as authoritative by this project.

Generated native output is intentionally excluded from Git. A clean checkout therefore needs
this native build step before on-device TDLib initialization can succeed.

## Credentials and invite link

API ID and API hash are entered on My Gallery’s **Connect Telegram** screen. They are validated,
encrypted with Android Keystore, and stored in private no-backup storage; no Gradle rebuild or
source edit is needed. Get them from https://my.telegram.org, but do not paste them into chat,
test fixtures, logs, or source files.

Only the unrelated channel invite link remains in the ignored repository-root `local.properties`:

```text
telegram.invite_link=
```

After authorization, the invite link is used to resolve the configured channel and conditionally
join it when required.

## Runtime behavior and FLOOD_WAIT

`MyGalleryApplication` starts `AndroidTdlibController` asynchronously. The controller validates
configuration, loads `tdjsonjava`, creates a client, starts one receive loop, and sends
`getOption` to request the initial authorization update. When TDLib reports
`authorizationStateWaitTdlibParameters`, it sends the flattened parameters described above.
Authorization state and setup errors are exposed through `TdlibState` and shown in the connection,
login, or gallery UI as appropriate.

A missing API ID/hash opens the in-app connection setup screen instead of a build error. A
missing/incompatible native library produces an error state instead of a crash. The app can still
render its themed Room-backed empty/offline states. Phase 1 adds
phone/code/password authentication, invite resolution, conditional joining, background history
sync, live message/file updates, downloads, and confirmed logout. These paths still require
on-device verification.

For an error with code `429` and a message containing `FLOOD_WAIT_<seconds>`, the controller
suspends for exactly the advertised number of seconds before retrying that request. It does
not tight-loop and does not treat other error codes as FLOOD_WAIT responses. Logout disables
that retry. Each successful history batch is written with its cursor in one Room transaction;
an incomplete cursor is resumed on the next ready-state start.

## Verification commands

After installing the Android toolchain and generating both native ABIs:

```bash
./gradlew :core:testDebugUnitTest :data:testDebugUnitTest \
  :feature:testDebugUnitTest :app:testDebugUnitTest \
  :app:lintDebug :app:assembleDebug

# Inspect the packaged native libraries.
unzip -l app/build/outputs/apk/debug/app-debug.apk | grep 'libtdjsonjava.so'
```

The on-device checklist is in `PHASE_0.md`. No APK installation or TDLib initialization is
claimed until those checks actually run.
