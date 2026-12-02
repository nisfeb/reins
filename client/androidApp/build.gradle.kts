import java.util.Properties

// The Android application shell, as in talon.
//
// It has no source of its own: MainActivity, SessionsService, the
// receiver and the resources all still live in :composeApp, whose library
// manifest merges into this one. What lives here is what only an
// application can declare (applicationId, signing, ABI splits), which AGP 9
// no longer allows in a module that also applies Kotlin Multiplatform.
plugins {
    // No org.jetbrains.kotlin.android: AGP 9 compiles Kotlin itself, and
    // this module has no Kotlin source anyway.
    alias(libs.plugins.android.application)
}

// Single source of truth for the app version: gradle.properties, which
// the release workflow also checks against the v* tag.
val reinsVersionCode = (property("reins.versionCode") as String).trim().toInt()
val reinsVersionName = (property("reins.versionName") as String).trim()

// Release signing: RELEASE_KEYSTORE_PROPS names a properties file with
// storeFile, storePassword, keyAlias and keyPassword (CI writes one from
// repo secrets). Without it, release builds stay unsigned.
val releaseKeystoreProps = System.getenv("RELEASE_KEYSTORE_PROPS")
    ?.let { file(it) }?.takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    // Not the applicationId, which stays io.nisfeb.reins so installs
    // upgrade in place. This only namespaces this module's own R and must
    // differ from :composeApp's namespace.
    namespace = "io.nisfeb.reins.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.nisfeb.reins"
        minSdk = 29
        targetSdk = 35
        versionCode = reinsVersionCode
        versionName = reinsVersionName
        // Meta's glasses toolkit in Developer Mode: "0" for both, and no
        // attestation (Meta AI > Settings > App Info, tap the version 5x)
        manifestPlaceholders["mwdat_application_id"] = "0"
        manifestPlaceholders["mwdat_client_token"] = "0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    signingConfigs {
        releaseKeystoreProps?.let { p ->
            create("release") {
                storeFile = file(p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    // Per-ABI APKs plus a universal one, as talon ships: the universal
    // APK stays the simple sideload, the splits are smaller downloads.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseKeystoreProps != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    packaging {
        // Kotlin stdlib, OkHttp and others each bundle these; without the
        // exclude, resource merging fails on duplicates.
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        // sherpa-onnx: its JNI library needs only onnxruntime, and reins
        // ships no 32-bit x86 build
        jniLibs {
            excludes += listOf("lib/*/libsherpa-onnx-c-api.so", "lib/*/libsherpa-onnx-cxx-api.so", "lib/x86/**")
        }
    }

    // the speech model (see the root build): read in place, not inflated
    sourceSets.getByName("main").assets.srcDir(rootProject.extra["speechAssets"] as File)
    androidResources { noCompress += "onnx" }

    lint {
        // Lint's NonNullableMutableLiveDataDetector crashes on this
        // Kotlin/compose combo — skip lint on release builds; not
        // shipping to Play Store.
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation(project(":composeApp"))
    // on-device speech recognition (sherpa-onnx), fetched by the root build
    implementation(files(rootProject.extra["sherpaAar"] as File))
}
