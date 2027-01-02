import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.baselineprofile)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun localProperty(name: String): String = localProperties.getProperty(name).orEmpty()

fun quoted(value: String): String = buildString {
    append('"')
    value.forEach { character ->
        when (character) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(character)
        }
    }
    append('"')
}

val releaseStoreFile = localProperty("signing.storeFile")
val releaseStorePassword = localProperty("signing.storePassword")
val releaseKeyAlias = localProperty("signing.keyAlias")
val releaseKeyPassword = localProperty("signing.keyPassword")

android {
    namespace = "com.mygallery"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.mygallery"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.3.0-phase1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters.add("arm64-v8a")
            abiFilters.add("armeabi-v7a")
        }
        buildConfigField("Boolean", "APP_LOCK_ENABLED", "true")

        // API credentials are entered and encrypted in the app. Only the unrelated channel
        // invite link remains a build-time value in the ignored local.properties file.
        buildConfigField("String", "TELEGRAM_INVITE_LINK", quoted(localProperty("telegram.invite_link")))
    }

    signingConfigs {
        create("release") {
            if (releaseStoreFile.isNotBlank()) {
                storeFile = rootProject.file(releaseStoreFile)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword.ifBlank { releaseStorePassword }
            }
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        debug {
            // Main-flow instrumentation uses this variant; the lock has dedicated enabled-state tests.
            // Production release builds always inherit APP_LOCK_ENABLED=true.
            buildConfigField("Boolean", "APP_LOCK_ENABLED", "false")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (releaseStoreFile.isNotBlank()) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        create("benchmark") {
            initWith(getByName("release"))
            isDebuggable = false
            buildConfigField("Boolean", "APP_LOCK_ENABLED", "false")
            isMinifyEnabled = true
            isShrinkResources = true
            // Benchmark artifacts are test-only and never substituted for a signed release.
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            // The native build script produces exactly these two ARM ABIs.
            include("arm64-v8a", "armeabi-v7a")
            // Keep a universal artifact for the earlier install checklist as well as split APKs.
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

baselineProfile {
    saveInSrc = true
    mergeIntoMain = true
}

tasks.register("verifyReleaseSigning") {
    group = "verification"
    description = "Verifies that release signing secrets are present without printing them."
    doLast {
        val required = listOf(
            "signing.storeFile" to releaseStoreFile,
            "signing.storePassword" to releaseStorePassword,
            "signing.keyAlias" to releaseKeyAlias,
        )
        val missing = required.filter { (_, value) -> value.isBlank() }.map { (name, _) -> name }
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Release signing is not configured. Add the required signing.* values to the ignored local.properties file; no secret values were printed.",
            )
        }
        if (!rootProject.file(releaseStoreFile).isFile) {
            throw GradleException("The configured release keystore file does not exist.")
        }
    }
}

tasks.matching {
    it.name == "bundleRelease" || it.name.startsWith("assembleRelease")
}.configureEach {
    dependsOn("verifyReleaseSigning")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":data"))
    implementation(project(":feature"))
    implementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(platform(libs.androidx.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.work.runtime.ktx)
    // Operation.await() is inline and uses this extension at the app call site.
    implementation(libs.androidx.concurrent.futures.ktx)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    implementation(libs.mlkit.image.labeling)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.mlkit.face.detection)
    implementation(libs.tensorflow.lite)
    implementation(libs.hilt.android)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.coroutines.play.services)

    ksp(libs.hilt.compiler)
    ksp(libs.androidx.hilt.compiler)
    ksp(libs.kotlin.metadata.jvm)

    debugImplementation(libs.leakcanary.android)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.compose.ui.test.manifest)
    androidTestImplementation(libs.androidx.compose.material3)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestImplementation(libs.androidx.work.testing)
    androidTestImplementation(libs.hilt.android.testing)
    androidTestImplementation(libs.leakcanary.android)
}
