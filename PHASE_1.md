# Phase 1 foundation manifest (historical)

> This is the merged Phase 1 foundation record. Phase 0 has since split those sources into
> `core`, `data`, and `feature` modules and added the TDLib/bootstrap work. Use `PHASE_0.md`
> for the current file manifest, build steps, and validation status.

## Complete files (original Phase 1 layout)

The complete source and configuration files are saved in the workspace:

```text
.gitignore
PHASE_1.md
README.md
build.gradle.kts
settings.gradle.kts
gradle.properties
gradlew
gradlew.bat
local.properties.example
gradle/libs.versions.toml
gradle/wrapper/gradle-wrapper.jar
gradle/wrapper/gradle-wrapper.properties
app/build.gradle.kts
app/proguard-rules.pro
app/src/main/AndroidManifest.xml
app/src/main/java/com/mygallery/MainActivity.kt
app/src/main/java/com/mygallery/MyGalleryApplication.kt
app/src/main/java/com/mygallery/data/local/MediaDao.kt
app/src/main/java/com/mygallery/data/local/MediaDatabase.kt
app/src/main/java/com/mygallery/data/local/MediaItemEntity.kt
app/src/main/java/com/mygallery/data/local/MediaTypeConverters.kt
app/src/main/java/com/mygallery/data/repository/GalleryRepository.kt
app/src/main/java/com/mygallery/di/DatabaseModule.kt
app/src/main/java/com/mygallery/di/RepositoryModule.kt
app/src/main/java/com/mygallery/domain/MediaItem.kt
app/src/main/java/com/mygallery/network/NetworkMonitor.kt
app/src/main/java/com/mygallery/ui/components/MediaImage.kt
app/src/main/java/com/mygallery/ui/components/OfflineBanner.kt
app/src/main/java/com/mygallery/ui/components/StateMessage.kt
app/src/main/java/com/mygallery/ui/detail/DetailScreen.kt
app/src/main/java/com/mygallery/ui/detail/DetailViewModel.kt
app/src/main/java/com/mygallery/ui/gallery/GalleryScreen.kt
app/src/main/java/com/mygallery/ui/gallery/GalleryViewModel.kt
app/src/main/java/com/mygallery/ui/navigation/MyGalleryApp.kt
app/src/main/java/com/mygallery/ui/navigation/Routes.kt
app/src/main/java/com/mygallery/ui/theme/Theme.kt
app/src/main/res/drawable/ic_launcher_foreground.xml
app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml
app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml
app/src/main/res/mipmap/ic_launcher.xml
app/src/main/res/mipmap/ic_launcher_round.xml
app/src/main/res/values/colors.xml
app/src/main/res/values/strings.xml
app/src/main/res/values/styles.xml
app/src/test/java/com/mygallery/data/local/MediaItemEntityTest.kt
docs/TDLIB.md
```

## Build steps

Requirements: JDK 17+, Android SDK Platform 37.1, and Build Tools 37.

```bash
cp local.properties.example local.properties
# Add Telegram values only when starting phase 2; never commit this file.
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Debug APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

## Test checklist

- [ ] Cold start shows loading, then the Room-backed empty state.
- [ ] Room test data renders in the grid without network access.
- [ ] Airplane mode shows the offline banner and preserves cached items.
- [ ] Restoring connectivity clears the banner without losing scroll position.
- [ ] Paging failure shows the full error state and Retry action.
- [ ] Refresh failure with cached items keeps the grid visible and shows the inline error.
- [ ] Photo navigation and back navigation run the shared image transition.
- [ ] A missing media ID shows the detail empty state.
- [ ] Rotation and light/dark mode preserve state; dynamic color works on supported devices.
- [ ] No delete button, delete DAO method, or unconfirmed destructive action exists.
- [ ] Run the 20,000-item scroll, memory, and 60/120 fps tests in the performance phase.

## Validation status

Static checks completed in the Arena workspace: XML parsing, string/resource
references, project declaration imports, delimiter balance, wrapper script and
archive checks, and credential/invite-link scanning. This workspace has no JDK
or Android SDK, so Gradle compilation, APK generation, and on-device tests must
be run on a configured Android machine. No APK is claimed as built here.

## Stop point

Phase 2 starts with real TDLib authentication and channel synchronization. Do
not add fake sync data or destructive actions to fill the empty state.
