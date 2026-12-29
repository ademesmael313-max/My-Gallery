# TDLib integration notes

## Verified upstream

The Android implementation will pin TDLib **v1.8.72**, commit
`54c71aa51458b0e4ab6cab2fda1fb61a35ccf607`, rather than an unversioned `master`
branch. The schema was checked at `td/generate/scheme/td_api.tl`.

The following current schema signatures are the ones the next phase will use:

```text
setTdlibParameters(...): Ok
checkChatInviteLink(invite_link:string): ChatInviteLinkInfo
joinChatByInviteLink(invite_link:string): ChatJoinResult
getChatHistory(chat_id:int53, from_message_id:int53, offset:int32, limit:int32, only_local:Bool): Messages
downloadFile(file_id:int32, priority:int32, offset:int53, limit:int53, synchronous:Bool): File
getFile(file_id:int32): File
checkAuthenticationCode(code:string): Ok
checkAuthenticationPassword(password:string): Ok
```

Authorization states include `authorizationStateWaitTdlibParameters`,
`authorizationStateWaitPhoneNumber`, `authorizationStateWaitCode`,
`authorizationStateWaitPassword`, and `authorizationStateReady`.
Media content includes `messagePhoto`, `messageVideo`, and `messageDocument`;
photo sizes refer to TDLib `file` objects.

## FLOOD_WAIT policy

TDLib errors use `error.code` and `error.message`. A 429 response whose message
contains `FLOOD_WAIT_<seconds>` must suspend the affected request for the stated
number of seconds and then retry. The sync worker must persist its cursor only
after a successful batch, must not tight-loop, and must not retry other error
codes as though they were FLOOD_WAIT responses.

## Credentials and invite link

`local.properties` is ignored by Git. The template contains blank values only.
The Telegram API ID, API hash, and channel invite link must be supplied there;
they must not be hardcoded in Kotlin, XML, README files, or test fixtures.

## Android native library

Use TDLib's official `example/android` build with the matching NDK, OpenSSL, and
JNI interface. Do not use the old stale prebuilt Android archive and do not use
the Bot API. Generated Java/JNI files and `libtdjni.so` outputs are intentionally
ignored by Git and reproduced locally during the TDLib phase.

The official Android example supports a Docker build with a pinned `COMMIT_HASH`
and `TDLIB_INTERFACE=Java`. The build requires Docker or a Linux/macOS toolchain
with the Android NDK, CMake, JDK, PHP, Perl, and gperf. Native outputs must be
validated for arm64-v8a and the emulator ABI before producing an APK.
