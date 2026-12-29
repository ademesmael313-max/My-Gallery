# Phase 12 — security and privacy hardening

## Implemented in source

- An app-wide lock wraps the complete gallery composition. Release builds require strong
  biometric authentication or the device PIN/password; stopping the activity locks it again.
  The existing biometric locked-folder section remains independent.
- TDLib database keys are random 32-byte values wrapped with an Android Keystore AES-GCM key.
  The wrapped value is stored in no-backup private storage. Legacy empty-key databases are
  re-keyed without deleting data, and key/storage failures fail closed.
- Native TDLib logging is redirected to an empty stream before client creation, and the JSON
  binding no longer prints loader stack traces.
- User-facing errors use a default-deny sanitizer. Native, filesystem, Room, and unknown
  exception messages are not exposed; backup recovery remains fail-closed and only verified
  records can authorize source cleanup.
- Accessibility updates cover text contrast, image descriptions, localized labels, splash/launcher
  resources, and large-text navigation layouts.
- Release configuration includes signing verification, R8/resource shrinking, ARM ABI splits,
  and a universal APK. Baseline-profile generation, startup/scroll macrobenchmarks, main-flow UI
  tests, and an Activity retention test are included as test sources.

## Validation status

This checkout has no Java runtime, Android SDK, Gradle installation, or `adb`. Consequently the
Android build, unit/instrumentation tests, release APK, baseline profile, benchmark, and retention
checks have **not** been executed here. XML parsing and `git diff --check` are static checks only;
they do not replace Gradle or device validation.

## Required device checks

1. Run `./gradlew :core:testDebugUnitTest :feature:testDebugUnitTest` and the app unit tests with
   the pinned Java/Android toolchain.
2. Run `./gradlew :app:connectedDebugAndroidTest` on a device. Test both biometric and device-PIN
   unlock, background/recent-app locking, and the existing locked-folder flow.
3. Configure the ignored `local.properties` signing values and run
   `./gradlew :app:verifyReleaseSigning :app:assembleRelease`. Inspect the universal and ABI-split
   APKs; do not commit the keystore or credentials.
4. Generate a profile with `./gradlew :app:generateBaselineProfile` using a deterministic,
   authenticated test gallery. Run the startup and scroll benchmarks on a supported physical device
   or managed device; a fresh install without gallery data is not a meaningful scroll benchmark.
5. Run the Activity retention test and inspect any retained-object report before treating the
   memory check as passing.
