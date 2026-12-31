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

`RemoteFile.unique_id` is a string in the pinned schema. The v1 database migration casts the old
numeric `remote_file_id` to TEXT and sets `tdlib_file_id=0`; that exact shape is only a compatibility
marker for preserving an existing cached row, never proof for a new download. A fresh positive-native
`RemoteFile` pair is authoritative even when its unique ID contains only digits. Missing native IDs
must be resolved through a verified `getRemoteFile` response before download. Request and download
ownership generations are checked again before native sends, stale updates, and cache cleanup.
Archive upload verification also requires a matching persistent server message ID and chat; temporary
outgoing IDs are not durable archive locations. These guards do not prove the native
refresh/`getRemoteFile` interleaving is race-free; that remains a device-test gate.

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

Copy `local.properties.example` to the repository-root `local.properties` and supply:

```text
telegram.api_id=
telegram.api_hash=
telegram.invite_link=
```

Get API credentials from https://my.telegram.org. The values are read only while configuring
the Android build and are never committed or hard-coded. After authorization, the invite link is
used to resolve the configured channel and conditionally join it when required. The
`local.properties` file is ignored by Git. Do not put credentials in test fixtures, logs, or
source files.

## Runtime behavior and FLOOD_WAIT

`MyGalleryApplication` starts `AndroidTdlibController` asynchronously. The controller validates
configuration, loads `tdjsonjava`, creates a client, starts one receive loop, and sends
`getOption` to request the initial authorization update. When TDLib reports
`authorizationStateWaitTdlibParameters`, it sends the flattened parameters described above.
Authorization state and setup errors are exposed through `TdlibState` and shown in the gallery.

A missing API ID/hash or missing/incompatible native library produces an error state instead of
a crash. The app can still render its themed Room-backed empty/offline states. Phase 1 adds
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
