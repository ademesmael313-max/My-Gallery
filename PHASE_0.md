# Phase 0 implementation manifest

## Status

Source and configuration files are complete for review. **Device acceptance is still pending.**
This workspace has no Java, Android SDK, Docker, CMake, Ninja, PHP, or gperf. The Gradle wrapper
was invoked but could not start because `JAVA_HOME`/`java` is absent. No native library, APK,
installation, or TDLib initialization has been produced or verified here. The acceptance criterion “empty themed app installs and TDLib initializes
without crashing” must be checked on a configured Android machine before this phase is called done.

## Complete files

The following files are saved in the workspace (including this manifest):

```text
.gitignore
PHASE_0.md
PHASE_1.md
README.md
app/build.gradle.kts
app/proguard-rules.pro
app/src/main/AndroidManifest.xml
app/src/main/java/com/mygallery/MainActivity.kt
app/src/main/java/com/mygallery/MyGalleryApplication.kt
app/src/main/java/com/mygallery/tdlib/AndroidTdlibController.kt
app/src/main/java/com/mygallery/tdlib/TdlibConfig.kt
app/src/main/java/com/mygallery/tdlib/TdlibModule.kt
app/src/main/java/org/drinkless/tdlib/JsonClient.java
app/src/main/res/drawable/ic_launcher_foreground.xml
app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml
app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml
app/src/main/res/mipmap/ic_launcher.xml
app/src/main/res/mipmap/ic_launcher_round.xml
app/src/main/res/values/colors.xml
app/src/main/res/values/strings.xml
app/src/main/res/values/styles.xml
build.gradle.kts
core/build.gradle.kts
core/consumer-rules.pro
core/src/main/AndroidManifest.xml
core/src/main/java/com/mygallery/core/domain/MediaItem.kt
core/src/main/java/com/mygallery/core/network/NetworkMonitor.kt
core/src/main/java/com/mygallery/core/tdlib/FloodWaitPolicy.kt
core/src/main/java/com/mygallery/core/tdlib/TdlibController.kt
core/src/main/java/com/mygallery/core/theme/ColorTokens.kt
core/src/main/java/com/mygallery/core/theme/MotionTokens.kt
core/src/main/java/com/mygallery/core/theme/ShapeTokens.kt
core/src/main/java/com/mygallery/core/theme/SpacingTokens.kt
core/src/main/java/com/mygallery/core/theme/Theme.kt
core/src/main/java/com/mygallery/core/theme/TypographyTokens.kt
core/src/test/java/com/mygallery/core/tdlib/FloodWaitPolicyTest.kt
data/build.gradle.kts
data/consumer-rules.pro
data/src/main/AndroidManifest.xml
data/src/main/java/com/mygallery/data/di/DatabaseModule.kt
data/src/main/java/com/mygallery/data/di/RepositoryModule.kt
data/src/main/java/com/mygallery/data/local/MediaDao.kt
data/src/main/java/com/mygallery/data/local/MediaDatabase.kt
data/src/main/java/com/mygallery/data/local/MediaItemEntity.kt
data/src/main/java/com/mygallery/data/local/MediaTypeConverters.kt
data/src/main/java/com/mygallery/data/network/NetworkMonitor.kt
data/src/main/java/com/mygallery/data/repository/GalleryRepository.kt
data/src/test/java/com/mygallery/data/local/MediaItemEntityTest.kt
docs/TDLIB.md
feature/build.gradle.kts
feature/consumer-rules.pro
feature/src/main/AndroidManifest.xml
feature/src/main/java/com/mygallery/feature/ui/components/MediaImage.kt
feature/src/main/java/com/mygallery/feature/ui/components/OfflineBanner.kt
feature/src/main/java/com/mygallery/feature/ui/components/StateMessage.kt
feature/src/main/java/com/mygallery/feature/ui/components/TdlibStatusBanner.kt
feature/src/main/java/com/mygallery/feature/ui/detail/DetailScreen.kt
feature/src/main/java/com/mygallery/feature/ui/detail/DetailViewModel.kt
feature/src/main/java/com/mygallery/feature/ui/gallery/GalleryScreen.kt
feature/src/main/java/com/mygallery/feature/ui/gallery/GalleryViewModel.kt
feature/src/main/java/com/mygallery/feature/ui/navigation/MyGalleryApp.kt
feature/src/main/java/com/mygallery/feature/ui/navigation/Routes.kt
feature/src/main/res/values/strings.xml
gradle.properties
gradle/libs.versions.toml
gradle/wrapper/gradle-wrapper.jar
gradle/wrapper/gradle-wrapper.properties
gradlew
gradlew.bat
local.properties.example
scripts/build-tdlib-android.sh
settings.gradle.kts
```

Generated `app/src/main/jniLibs/**` files and `.tdlib-build/**` are intentionally not source
files; they are reproduced by the native build script. `local.properties` is also intentionally
absent and ignored.

## Build steps

1. Install JDK 17+, Android Platform 37.1, Build Tools 37, NDK `23.2.8568313`, CMake `3.22.1`,
   and the native prerequisites listed in [docs/TDLIB.md](docs/TDLIB.md).
2. Copy `local.properties.example` to `local.properties` and fill in the three Telegram values
   locally. Never commit that file.
3. Run `./scripts/build-tdlib-android.sh` with `ANDROID_SDK_ROOT` set. It builds and verifies
   `libtdjsonjava.so` for `arm64-v8a` and `armeabi-v7a`.
4. Run:

   ```bash
   ./gradlew :core:testDebugUnitTest :data:testDebugUnitTest \
     :feature:testDebugUnitTest :app:testDebugUnitTest \
     :app:lintDebug :app:assembleDebug
   ```

5. Install `app/build/outputs/apk/debug/app-debug.apk` on an ARM device/emulator and run the
   checklist below. The native build and app build are separate steps; a Java-only compile does
   not prove that TDLib can initialize.

## Test checklist

### Build and native integration

- [ ] The Gradle wrapper resolves the pinned distribution and all four modules configure.
- [ ] `:core:testDebugUnitTest`, `:data:testDebugUnitTest`, `:feature:testDebugUnitTest`, and
  `:app:testDebugUnitTest` pass.
- [ ] `:app:lintDebug` and `:app:assembleDebug` pass without unresolved resources or Hilt/Room
  errors.
- [ ] The native script verifies the pinned commit, schema hash, and official `JsonClient.java`
  hash before building.
- [ ] The APK contains `libtdjsonjava.so` for `arm64-v8a` and `armeabi-v7a`, and no unrequested
  ABI is packaged.
- [ ] `llvm-readelf` confirms the expected ELF class/machine and 16 KB LOAD alignment for
  `arm64-v8a`.

### App and TDLib runtime

- [ ] With no `local.properties`, the empty themed app installs, shows the gallery empty state,
  and shows a configuration error instead of crashing.
- [ ] With locally supplied valid API credentials and both native ABIs, TDLib reaches an
  authorization state (for example waiting for phone number or ready for an existing session).
- [ ] `adb logcat` shows no `UnsatisfiedLinkError`, native crash, or uncaught initialization
  exception during cold start.
- [ ] Repeat cold start on a 32-bit ARM device/emulator as well as a 64-bit ARM device/emulator.
- [ ] Build/install once without native `.so` files to verify the visible native-error state and
  confirm that the app still does not crash.
- [ ] Light, dark, dynamic-color, and pure-black themes render; pure black uses `#000000` for
  background and surface and remains black when dynamic color is enabled.
- [ ] Edge-to-edge content respects system bars in gallery and detail screens.
- [ ] Room data renders before synchronization; loading, empty, error, and offline states remain
  visible as appropriate on gallery and detail screens.
- [ ] Airplane mode preserves cached items; restoring connectivity does not clear them.
- [ ] A simulated FLOOD_WAIT response waits the advertised duration before retrying; unrelated
  errors are not retried as FLOOD_WAIT.
- [ ] No delete button, delete DAO method, or unconfirmed destructive action exists.

### Later performance gate (not a Phase 0 claim)

- [ ] Run the 20,000-photo scroll/memory test and measure 60/120 fps behavior before claiming the
  performance target is met.

## Validation performed in this workspace

- Official TDLib tag/commit and current schema signature inspected through the GitHub API.
- Official schema and `JsonClient.java` SHA-256 values recorded and checked into the build script.
- `bash -n scripts/build-tdlib-android.sh` passed.
- XML parsing, feature string references, package/path consistency, and `git diff --check` passed.
- `./gradlew --version` was attempted and failed before Gradle startup: `JAVA_HOME` is unset and
  no `java` command exists. No Gradle compilation, APK generation, installation, or on-device
  TDLib test has run.

## Stop point

Phase 0’s configured-machine build and runtime checklist remain unverified in this workspace.
Phase 1 source on the current branch is review-only and does not satisfy or prove this earlier
device acceptance gate; see `PHASE_1.md` for its separate pending checklist.
