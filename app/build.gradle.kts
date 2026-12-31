import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// ---- Versioning: CI builds count up, local builds stay at 1 ------------------------------------
// DS_RUN_NUMBER / DS_VERSION_SUFFIX let a test-build workflow (pack 07 GUI) number its builds next to main's, so they install over each other
val ciRun = System.getenv("DS_RUN_NUMBER")?.toIntOrNull() ?: System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
val appVersionName = if (ciRun != null) "0.2.$ciRun" + (System.getenv("DS_VERSION_SUFFIX") ?: "") else "0.2.0-local"
val appVersionCode = if (ciRun != null) ciRun + 1 else 1

// ---- DJI app key ------------------------------------------------------------------------------
// DJI ties each key to one package name (applicationId below). The key comes from, in order:
//   local.properties   dji.apiKey=...      (your own computer; never committed)
//   environment        DJI_API_KEY=...     (GitHub Actions secret of the same name)
// Without a key the app still builds and runs: Demo mode works, and the screen says the key is missing.
val localProps = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
val djiApiKey: String = (localProps.getProperty("dji.apiKey") ?: System.getenv("DJI_API_KEY"))?.trim()?.takeIf { it.isNotEmpty() } ?: ""

// ---- Crash reports (Sentry) ---------------------------------------------------------------------
// local.properties sentry.dsn=... or the SENTRY_DSN environment variable (GitHub Actions secret). Without it nothing is ever sent.
val sentryDsn: String = (localProps.getProperty("sentry.dsn") ?: System.getenv("SENTRY_DSN"))?.trim() ?: ""

android {
    namespace = "com.dronesurvey.app"
    compileSdk = 36

    defaultConfig {
        // DJI's key is registered for exactly this package name. Don't add a suffix to debug builds.
        applicationId = "com.supremeverminlabs.dronesurvey"
        minSdk = 26
        // DJI Mobile SDK 4.18 was built and tested against Android 14 (API 34); a higher target changes behaviour it doesn't know.
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        // DJI ships 32 and 64-bit ARM. x86_64 is only so the emulator can run the app's demo mode (the DJI part is skipped there).
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        manifestPlaceholders["djiApiKey"] = djiApiKey.ifEmpty { "MISSING_DJI_KEY" }
        buildConfigField("boolean", "DJI_KEY_SET", djiApiKey.isNotEmpty().toString())
        buildConfigField("String", "SENTRY_DSN", "\"$sentryDsn\"")
        // public repo that holds only the published APKs, read by the in-app updater (owner/name, no token needed)
        buildConfigField("String", "UPDATE_REPO", "\"SupremeVerminLabs/DroneSurvey-releases\"")
        buildConfigField("String", "REPO_RELEASES", "\"https://github.com/SupremeVerminLabs/Drone-overlay-kit/releases/tag/latest\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        // No signing key is kept in the repo. CI restores one from the SIGNING_KEYSTORE_B64 secret when it exists, or else
        // reuses one debug key kept in the Actions cache, so each build installs over the last one.
        val ks = file("debug.keystore")
        if (ks.exists()) getByName("debug") {
            storeFile = ks
            storePassword = System.getenv("SIGNING_KEYSTORE_PASSWORD")?.takeIf { it.isNotEmpty() } ?: "android"
            keyAlias = System.getenv("SIGNING_KEY_ALIAS")?.takeIf { it.isNotEmpty() } ?: "androiddebugkey"
            keyPassword = System.getenv("SIGNING_KEY_PASSWORD")?.takeIf { it.isNotEmpty() } ?: "android"
        }
    }

    buildTypes {
        // The debug APK is the one published to phones (in-app update), so it is built not debuggable: Android runs a
        // debuggable app's code much slower (no ahead-of-time compiling, slower Compose). Logs and crash reports are the same.
        debug { isMinifyEnabled = false; isDebuggable = false }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            // DJI's loader reads its native libraries from disk, so they must be extracted at install time, and unstripped.
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
        resources {
            excludes += listOf(
                "/META-INF/{AL2.0,LGPL2.1}", "META-INF/rxjava.properties", "META-INF/DEPENDENCIES", "META-INF/INDEX.LIST",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/*.version", "assets/location_map_gps_locked.png", "assets/location_map_gps_3d.png",
            )
            pickFirsts += listOf("META-INF/io.netty.versions.properties", "**/okhttp3/internal/publicsuffix/publicsuffixes.gz")
        }
    }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

kotlin { jvmToolchain(17) }

// ---- docs/FLIGHT_TESTS.md in the app: Full survey mode's in-app flight tests read the same file the repo keeps ------------
abstract class FlightTestsAsset : DefaultTask() {
    @get:InputFile abstract val source: RegularFileProperty
    @get:OutputDirectory abstract val outDir: DirectoryProperty
    @TaskAction fun copy() {
        val d = outDir.get().asFile.apply { mkdirs() }
        source.get().asFile.copyTo(d.resolve("FLIGHT_TESTS.md"), overwrite = true)
    }
}
val flightTestsAsset = tasks.register<FlightTestsAsset>("flightTestsAsset") {
    source.set(rootProject.layout.projectDirectory.file("docs/FLIGHT_TESTS.md"))
}
androidComponents { onVariants { v -> v.sources.assets?.addGeneratedSourceDirectory(flightTestsAsset, FlightTestsAsset::outDir) } }

dependencies {
    implementation(project(":core"))
    implementation(libs.dji.sdk) {
        exclude(module = "library-anti-distortion")   // only for Mavic 2 Pro/Zoom
    }
    compileOnly(libs.dji.sdk.provided)
    implementation(libs.maplibre.android)
    implementation(libs.okhttp)                        // DJI's bundled Retrofit needs OkHttp at run time
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.appcompat)            // DJI layouts use app:srcCompat
    implementation(libs.androidx.constraintlayout)     // and ConstraintLayout attributes
    implementation(libs.zxing.android.embedded)        // QR scanning, bundled: Scan from planner (docs/MISSION_TRANSFER.md) and second phone pairing
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.zxing.core)                    // second phone: the pairing QR
    implementation(libs.sentry.android.core)           // crash reports, only after the pilot says yes
    implementation(libs.tensorflow.lite)               // people spotting on the video (spot/PeopleSpotter), on the phone only

    testImplementation(libs.junit)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// Copies the built APK to dist/ with a versioned name, e.g. DroneSurvey-v0.1.12-13-debug.apk
afterEvaluate {
    listOf("Debug", "Release").forEach { variant ->
        val lower = variant.lowercase()
        val copy = tasks.register<Copy>("copyVersioned${variant}Apk") {
            from(layout.buildDirectory.file("outputs/apk/$lower"))
            include("*.apk")
            into(rootProject.layout.projectDirectory.dir("dist"))
            rename { "DroneSurvey-v$appVersionName-$appVersionCode-$lower.apk" }
        }
        tasks.matching { it.name == "assemble$variant" }.configureEach { finalizedBy(copy) }
    }
}
