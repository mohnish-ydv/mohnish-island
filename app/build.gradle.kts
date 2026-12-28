plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("io.github.takahirom.roborazzi")
}

android {
    namespace = "com.mohnish.island"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mohnish.island"
        minSdk = 28
        targetSdk = 35
        versionCode = 509
        versionName = "4.2.82"
        // App ships English only (no locale resources);
        // strip library translations from the APK.
        resConfigs("en")
        manifestPlaceholders["appLabel"] = "Mohnish Island"
        // -Pabi=arm64 builds the smaller arm64-only APK; default
        // universal keeps armeabi-v7a for 32-bit phones.
        if ((project.findProperty("abi") as String?) == "arm64") {
            ndk { abiFilters += listOf("arm64-v8a") }
        }
    }

    // Release signing is optional and read from the environment so no
    // keystore or password ever lives in this repository:
    //   KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD
    val keystorePath = System.getenv("KEYSTORE_PATH")
    signingConfigs {
        // Pet branch only: stable local DEBUG keystore
        // (throwaway, gitignored, NOT the production key)
        // so every pettest build installs over the last.
        getByName("debug") {
            storeFile = rootProject.file("pettest-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
                // v4.2.45: one clean pipeline (apksigner v2+v3).
                // v4.2.44 shipped broken v1 JAR files + unverifiable
                // v2 + stray v4 idsig from a mixed signing pass.
                enableV1Signing = false
                enableV2Signing = true
                enableV3Signing = false
                enableV4Signing = false
            }
        }
    }

    buildTypes {
        debug {
            // Pet branch only: installs alongside production.
            applicationIdSuffix = ".pettest"
            manifestPlaceholders["appLabel"] = "Piku Pet Test"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        // Shizuku user-service AIDL (IShellService.aidl)
        aidl = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "1536m"
                it.jvmArgs(
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                    "--add-opens=java.base/java.util=ALL-UNNAMED",
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-opens=java.base/java.net=ALL-UNNAMED",
                    "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED"
                )
                it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
                // Animated-preview frame renderer gate:
                // -PstoryPreviewDir=<abs path> (see
                // StoryPreviewRenderTest / previews-v457).
                (project.findProperty("storyPreviewDir")
                    as String?)?.let { dir ->
                    it.systemProperty("storyPreviewDir", dir)
                }
                // Robolectric downloads android-all at test runtime and
                // reads proxy system properties, not env vars (sandbox).
                System.getenv("https_proxy")?.let { proxy ->
                    // http://user:pass@host:port -> host:port
                    val hostPort = proxy.substringAfter("@")
                        .substringBefore("/")
                    val host = hostPort.substringBefore(":")
                    val port = hostPort.substringAfter(":", "3128")
                    val userInfo = proxy.substringAfter("://")
                        .substringBefore("@", "")
                    if (host.isNotEmpty()) {
                        if (userInfo.contains(":")) {
                            it.systemProperty("https.proxyUser",
                                userInfo.substringBefore(":"))
                            it.systemProperty("https.proxyPassword",
                                userInfo.substringAfter(":"))
                            it.systemProperty("http.proxyUser",
                                userInfo.substringBefore(":"))
                            it.systemProperty("http.proxyPassword",
                                userInfo.substringAfter(":"))
                        }
                        it.systemProperty("https.proxyHost", host)
                        it.systemProperty("https.proxyPort", port)
                        it.systemProperty("http.proxyHost", host)
                        it.systemProperty("http.proxyPort", port)
                    }
                }
            }
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // ML Kit barhopper is 4.8 MB raw / ~2.1 MB deflated
            // (arm64). Legacy packaging compresses .so in the APK
            // (extracted at install) so the scanner module stays
            // in the owner's 2-3 MB budget.
            useLegacyPackaging = true
            // Ship the ML Kit native model for arm64 only (every
            // phone since ~2019). The app still installs and runs
            // on 32-bit/x86; only QR decoding is unavailable there
            // (Scanner.kt catches the load failure honestly).
            // Revert = delete these excludes (+~6.5 MB universal).
            // Screen Sense (v4.2.66): ML Kit natives ship for
            // arm64-v8a + armeabi-v7a (real phones). x86/x86_64
            // are emulator-only and would multiply the OCR +
            // barcode native cost; on x86 the scan features
            // degrade honestly (load failure caught), the
            // island itself still runs.
            excludes += listOf(
                "lib/x86/libbarhopper_v3.so",
                "lib/x86_64/libbarhopper_v3.so",
                "lib/x86/libmlkit_google_ocr_pipeline.so",
                "lib/x86_64/libmlkit_google_ocr_pipeline.so"
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.01.00")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // Baseline Profile installer (v4.2.43): AGP packages
    // src/main/baselineProfiles/baseline-prof.txt into
    // assets/dexopt/baseline.prof(.m); on sideloaded/GitHub
    // installs nothing applies it at install time, so this
    // library's App Startup initializer writes it into ART's
    // profile dir on first run for bg-dexopt AOT compilation.
    // It merges its own provider/receiver; no new permission.
    implementation("androidx.profileinstaller:profileinstaller:1.4.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    // material-icons-core removed v4.2.77: no Icons.* usage
    // anywhere in main/test (own Glyph icons only).
    // Shizuku: true silent mode + adaptive-brightness override only.
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Liquid Glass backdrop engine by Kyant0 (Apache-2.0).
    implementation("io.github.kyant0:backdrop:1.0.6")
    implementation("io.github.kyant0:shapes:1.2.0")
    // Scanners (v4.2.32, Scanner.kt). QR/barcode: ML Kit BUNDLED
    // model — statically linked, works fully offline from first
    // use, no Play services, no INTERNET permission (the merged
    // INTERNET from ML Kit's metrics lib is removed in the
    // manifest). ~2.4 MB per ABI; see abiFilters note below.
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    // Screen Sense OCR (v4.2.66): ML Kit Text Recognition v2
    // BUNDLED Latin + Devanagari — statically linked, works
    // offline on first tap, no Play services download, no
    // INTERNET (merged permission stripped in manifest).
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")
    // QR fallback ladder second decoder (pure Java, ~0.6 MB
    // pre-shrink): ML Kit and ZXing fail differently.
    implementation("com.google.zxing:core:3.5.3")
    // Document: ML Kit document scanner. Tiny stub; Play services
    // downloads/runs the module itself (its own process/INTERNET),
    // so this app still needs no INTERNET and no CAMERA for it.
    // First use may need a device connection if the module is not
    // on the phone yet; Scanner.kt falls back to a built-in
    // camera + manual-crop flow when Play services cannot run it.
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    // CameraX: preview/analysis/capture for QR + doc fallback.
    val cameraX = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")
    testImplementation("junit:junit:4.13.2")
    // Free screenshot testing (Roborazzi + Robolectric, era-matched
    // to AGP 8.7.3 / JDK 17; see TESTING.md before upgrading).
    testImplementation(composeBom)
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.43.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.43.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation(composeBom)
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Sandbox-only (not in public repo): lintVital cannot resolve
// lint-gradle through the egress proxy.
tasks.configureEach { if (name.startsWith("lintVital")) enabled = false }

// Goldens live in src/ so they are committed and reviewed like code
// (default build/outputs/roborazzi is gitignored).
roborazzi {
    outputDir.set(file("src/test/screenshots"))
}

// Pet branch only: debug versionCode above production 476
// so pettest builds always install as updates.
androidComponents {
    onVariants(selector().withBuildType("debug")) { variant ->
        variant.outputs.forEach { output ->
            output.versionCode.set(490)
            output.versionName.set("4.2.64-piku-pet")
        }
    }
}
