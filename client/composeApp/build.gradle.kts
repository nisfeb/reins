import java.util.Properties
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
}

kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm("desktop") {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.okhttp)
            implementation(libs.okhttp.sse)
        }
        androidMain.dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.core.ktx)
            implementation(libs.kotlinx.coroutines.android)
        }
        val desktopMain by getting
        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        val desktopTest by getting {
            dependencies {
                implementation(libs.junit)
                implementation(libs.mockwebserver)
                implementation(compose.desktop.uiTestJUnit4)
                implementation(compose.desktop.currentOs)
            }
        }
    }
}

// The Compose desktop UI tests (Skiko + JUnit4) require a JDK that ships the
// X11 AWT toolkit (libawt_xawt.so). The mandated build JDK on this machine is
// headless-only, so the test JVM is pointed at a full JDK when one is found
// (env REINS_UI_TEST_JDK wins; otherwise a known local full JDK), and run under
// the headless X server set up by the caller (xvfb-run). When no full JDK is
// available the test task runs on the default JVM and the UI tests fail loudly
// rather than silently — they are not skipped.
tasks.withType<Test>().configureEach {
    val fullJdk = System.getenv("REINS_UI_TEST_JDK")
        ?: listOf("/home/sneagan/jdk-install/jdk-17.0.12+7")
            .firstOrNull { file("$it/lib/libawt_xawt.so").exists() }
    if (fullJdk != null && file("$fullJdk/bin/java").exists()) {
        executable = "$fullJdk/bin/java"
    }
    // Compose UI tests need a real (virtual) display; never force headless.
    systemProperty("java.awt.headless", "false")
}

// Coverage gate over the unit-tested client logic. UI composables, platform
// actuals, entry points and per-platform IO stores are excluded at the report
// level (Kover 0.8 disallows per-rule filters). Run ./gradlew :composeApp:koverVerify.
kover {
    reports {
        filters {
            excludes {
                classes(
                    "io.nisfeb.reins.ui.*",                 // Compose screens/components
                    "io.nisfeb.reins.MainActivity*",        // Android entry point
                    "io.nisfeb.reins.MainKt*",              // desktop entry point (+ its lambdas)
                    "io.nisfeb.reins.urbit.FileSessionStore*",
                    "io.nisfeb.reins.urbit.AndroidSessionStore*",
                )
            }
        }
        verify {
            rule("tested logic (wire shapes, api client, session store)") {
                bound { minValue = 80 }
            }
        }
    }
}

// Single source of truth for the app version: gradle.properties, which
// the release workflow also checks against the v* tag.
val reinsVersionCode = (property("reins.versionCode") as String).toInt()
val reinsVersionName = property("reins.versionName") as String

// Release signing: RELEASE_KEYSTORE_PROPS names a properties file with
// storeFile, storePassword, keyAlias and keyPassword (CI writes one from
// repo secrets). Without it, release builds stay unsigned.
val releaseKeystoreProps = System.getenv("RELEASE_KEYSTORE_PROPS")
    ?.let { file(it) }?.takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

android {
    namespace = "io.nisfeb.reins"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.nisfeb.reins"
        minSdk = 26
        targetSdk = 35
        versionCode = reinsVersionCode
        versionName = reinsVersionName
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

    lint {
        // Lint's NonNullableMutableLiveDataDetector crashes on this
        // Kotlin/compose combo — skip lint on release builds; not
        // shipping to Play Store.
        checkReleaseBuilds = false
        abortOnError = false
    }
}

compose.desktop {
    application {
        mainClass = "io.nisfeb.reins.MainKt"

        // Disable the desktop release ProGuard pass. It chokes on OkHttp's
        // optional Android/Conscrypt/BouncyCastle branches (never run on
        // desktop), and the bundled ProGuard can't parse newer JDK classes.
        buildTypes.release.proguard {
            isEnabled.set(false)
        }

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "reins"
            // jpackage requires MAJOR > 0: map 0.MINOR.PATCH to 1.MINOR.PATCH
            // until reins reaches 1.0 (talon does the same).
            packageVersion = derivePackageVersion()
            description = "Command AI agents across your Urbit fleet"
            vendor = "nisfeb"
            // jpackage builds a trimmed JRE: OkHttp needs java.naming (DNS) and
            // jdk.crypto.ec (EC TLS) or https connections fail in the package.
            modules("java.naming", "jdk.crypto.ec")
            linux {
                iconFile.set(project.file("src/desktopMain/resources/icon.png"))
            }
            windows {
                iconFile.set(project.file("src/desktopMain/resources/icon.ico"))
                // Start Menu entry and desktop shortcut, as talon has; a
                // stable upgradeUuid so each MSI upgrades in place.
                menu = true
                menuGroup = "reins"
                shortcut = true
                upgradeUuid = "de43f2c1-06ab-48f1-b946-c3b4e01ab788"
                dirChooser = true
            }
            macOS {
                // icon.icns is generated on the macOS CI runner from icon.png
                // by scripts/build-macos-icns.sh; without it jpackage uses
                // its default icon.
                val icnsFile = project.file("src/desktopMain/resources/icon.icns")
                if (icnsFile.exists()) iconFile.set(icnsFile)
            }
        }
    }
}

fun derivePackageVersion(): String {
    val parts = reinsVersionName.split(".")
    if (parts.size < 3) return "1.0.0"
    val major = parts[0].toIntOrNull() ?: return "1.0.0"
    val patch = parts[2].substringBefore('-')
    return if (major == 0) "1.${parts[1]}.$patch" else "${parts[0]}.${parts[1]}.$patch"
}
