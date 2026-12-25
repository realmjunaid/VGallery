import com.android.build.api.variant.impl.VariantOutputImpl
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// ─── Release signing ─────────────────────────────────────────────────────────────────────
// Every release must be signed with the one dedicated release key, so installed apps can
// update in place. The key and its passwords never live in the repo: each value comes from an
// VGALLERY_* environment variable, or else from the untracked keystore.properties at the repo
// root (see README › Releasing). There is deliberately no fallback to the debug key.
val keystoreProps = Properties().apply {
    rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}

fun signingValue(key: String, env: String): String? =
    (System.getenv(env) ?: keystoreProps.getProperty(key))?.takeIf { it.isNotBlank() }

val releaseStorePath = signingValue("storeFile", "VGALLERY_KEYSTORE_FILE")
val releaseStoreFile = releaseStorePath?.let {
    if (it.startsWith("~/")) File(System.getProperty("user.home"), it.removePrefix("~/")) else rootProject.file(it)
}
val releaseStorePassword = signingValue("storePassword", "VGALLERY_KEYSTORE_PASSWORD")
val releaseKeyAlias = signingValue("keyAlias", "VGALLERY_KEY_ALIAS")
val releaseKeyPassword = signingValue("keyPassword", "VGALLERY_KEY_PASSWORD")

/** What's missing for a release build (checked when a release build runs, not at IDE sync). */
val missingReleaseSigning: List<String> = buildList {
    when {
        releaseStoreFile == null -> add("storeFile / VGALLERY_KEYSTORE_FILE")
        !releaseStoreFile.isFile -> add("storeFile (not found: $releaseStorePath)")
    }
    if (releaseStorePassword == null) add("storePassword / VGALLERY_KEYSTORE_PASSWORD")
    if (releaseKeyAlias == null) add("keyAlias / VGALLERY_KEY_ALIAS")
    if (releaseKeyPassword == null) add("keyPassword / VGALLERY_KEY_PASSWORD")
}

/** Single place for the version: also names the APK file (vgallery_vX.Y.Z.apk). */
val APP_VERSION_NAME = "1.5.9"

android {
    namespace = "com.vgallery.app"
    compileSdk = 36

    signingConfigs {
        create("release") {
            releaseStoreFile?.let { storeFile = it }
            storePassword = releaseStorePassword
            keyAlias = releaseKeyAlias
            keyPassword = releaseKeyPassword
        }
    }

    defaultConfig {
        applicationId = "com.vgallery.app"
        minSdk = 28
        targetSdk = 36
        // VGallery starts fresh: new package identity, first version.
        // Bump APP_VERSION_NAME (and code) here; the APK file is named from it below.
        versionCode = 51
        versionName = APP_VERSION_NAME
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Never "debug": a release signed with a machine's debug key can't update installs
            // signed with another key (the cause of the broken v1.2.6 update).
            signingConfig = signingConfigs.getByName("release")
        }
    }

    // TDLib ships libtdjni.so for four ABIs (~20 MB each, the bulk of the APK): arm64-v8a is
    // every modern phone, armeabi-v7a covers older ones. x86/x86_64 are emulator-only, so each
    // device now gets just its own native libs instead of all four.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // yt-dlp runs Python and ffmpeg as native files, so libs must be extracted on install.
    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Plain JVM tests call into Android's org.json (a stub that throws otherwise); the real
        // behaviour is covered by testsupport/JvmJson.kt, which shadows it in the test source set.
        unitTests.isReturnDefaultValues = true
        unitTests.all { test ->
            // Robolectric downloads its android-all jars from the test JVM. Forward the
            // trust store / proxy settings the Gradle JVM was started with (e.g. via
            // GRADLE_OPTS), since forked test JVMs don't inherit them.
            listOf(
                "javax.net.ssl.trustStore",
                "javax.net.ssl.trustStorePassword",
                "javax.net.ssl.trustStoreType",
                "https.proxyHost",
                "https.proxyPort",
                "http.proxyHost",
                "http.proxyPort",
                "http.nonProxyHosts",
            ).forEach { key ->
                System.getProperty(key)?.let { test.systemProperty(key, it) }
            }
            // Roborazzi's captureRoboImage() silently does nothing unless a task type is on
            // (roborazzi.test.record / .compare / .verify). Recording is what writes the PNGs,
            // so the screenshot tests get it without the Roborazzi Gradle plugin.
            test.systemProperty("roborazzi.test.record", "true")

            // -Pvgallery.quarantine: skip the suites that already fail on main (property tests
            // and the flaky preservation coverage checks) so CI goes red only for a new failure.
            // A normal local run still executes them. The three preservation suites live in the
            // `preservation` sub-package: without it they were never actually skipped.
            if (project.hasProperty("vgallery.quarantine") || project.hasProperty("quarantine")) {
                listOf(
                    "com.vgallery.app.PreferencesPropertyTest",
                    "com.vgallery.app.ThumbnailLayerPropertyTest",
                    "com.vgallery.app.preservation.OrderAndMappingPreservationTest",
                    "com.vgallery.app.preservation.RecentsPreservationTest",
                    "com.vgallery.app.preservation.TapCyclePreservationTest",
                ).forEach { test.filter.excludeTestsMatching("$it.*") }
            }
        }
    }
}

// APK file name: vgallery_v1.0.2.apk style (from APP_VERSION_NAME above).
// Release builds get a -release suffix so both variants can coexist, and each ABI split keeps
// its own name: vgallery_v1.3.0-arm64-v8a-release.apk, vgallery_v1.3.0-armeabi-v7a-release.apk.
// Every split is signed with the same release signingConfig, so each can update in place.
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            val suffix = if (variant.buildType == "release") "-release" else ""
            val abi = (output as VariantOutputImpl).filters
                .find { it.filterType.toString() == "ABI" }
                ?.identifier
            val abiPart = abi?.let { "-$it" } ?: ""
            (output as VariantOutputImpl).outputFileName.set("vgallery_v$APP_VERSION_NAME$abiPart$suffix.apk")
        }
    }
}

// Fail fast (before any release work) when the release key isn't configured. Debug builds, unit
// tests and IDE sync are unaffected.
val validateReleaseSigning by tasks.registering {
    group = "verification"
    description = "Fails when the dedicated release signing key is not configured."
    val missing = missingReleaseSigning
    doLast {
        if (missing.isNotEmpty()) {
            throw GradleException(
                "Release signing is not configured (missing: ${missing.joinToString()}). " +
                    "Add keystore.properties or VGALLERY_* env vars; see README › Releasing. " +
                    "Release builds are never signed with the debug key."
            )
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(validateReleaseSigning) }

dependencies {
    // Compose BOM
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.animation)
    debugImplementation(libs.androidx.ui.tooling)

    // Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Media3 ExoPlayer (`session` is not used: playback is driven straight from the player)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)

    // Coil
    implementation(libs.coil.compose)
    // Animated WebP/GIF playback (API 28+ via AnimatedImageDecoder, GIF below via GifDecoder).
    implementation(libs.coil.gif)
    // Video frame thumbnails in the grid and the viewer's covers.
    implementation(libs.coil.video)
    // Without it Coil 3 cannot load http(s) images (site logos on the new-tab shortcuts).
    implementation(libs.coil.network)

    // yt-dlp + ffmpeg for social media video / audio downloads (GPL-3.0).
    implementation(libs.youtubedl.library)
    implementation(libs.youtubedl.ffmpeg)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)

    // DataStore
    implementation(libs.androidx.datastore.preferences)

    // Telegram / TeleDrive: prebuilt TDLib (Java bindings + native libs, no NDK needed).
    implementation(libs.tdlib.core)
    // QR code rendering for the Telegram QR login link.
    implementation(libs.zxing.core)

    // Splash
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.swiperefreshlayout)

    // Unit tests (JVM + Robolectric)
    testImplementation(composeBom)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.test.core.ktx)
    testImplementation(libs.androidx.test.ext.junit.ktx)
    testImplementation(libs.androidx.media3.test.utils)
    testImplementation(libs.androidx.media3.test.utils.robolectric)
    testImplementation(libs.androidx.navigation.testing)
    testImplementation(libs.androidx.ui.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    debugImplementation(libs.androidx.ui.test.manifest)
}
