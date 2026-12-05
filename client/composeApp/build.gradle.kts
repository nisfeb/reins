import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
}

kotlin {
    androidLibrary {
        // Was `androidTarget` + a top-level android { } block. The
        // application half (applicationId, signing, ABI splits) moved to
        // :androidApp, which AGP 9 requires: com.android.application can
        // no longer share a module with Kotlin Multiplatform.
        namespace = "io.nisfeb.reins"
        compileSdk = 35
        // 29: the Meta glasses toolkit needs Android 10
        minSdk = 29
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
        // Off by default under this plugin, unlike com.android.library.
        // Without it no R class is generated and the launcher icon, theme
        // and notification icon stop resolving.
        androidResources {
            enable = true
        }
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
            implementation(libs.mwdat.core)
            implementation(libs.mwdat.camera)
            // sherpa-onnx's Kotlin API; :androidApp ships the library itself
            compileOnly(files(rootProject.extra["sherpaClasses"] as File))
        }
        val desktopMain by getting
        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
            // the same speech models as Android, run by sherpa-onnx's JVM build
            implementation(files(rootProject.extra["sherpaJvm"] as File, rootProject.extra["sherpaNative"] as File))
        }
        // the models themselves, under stt/ and tts/, copied out on first use (VoiceModels)
        desktopMain.resources.srcDir(rootProject.extra["speechAssets"] as File)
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
        ?: listOf(System.getProperty("user.home") + "/jdk-install/jdk-25")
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
// the release workflow also checks against the v* tag. :androidApp reads
// the same values for versionCode/versionName.
val reinsVersionName = (property("reins.versionName") as String).trim()

compose.desktop {
    application {
        mainClass = "io.nisfeb.reins.MainKt"

        // Since JDK 24 the JVM warns whenever a library loads native code
        // without leave, and a later JDK refuses: Skia (Skiko) does here.
        jvmArgs += listOf("--enable-native-access=ALL-UNNAMED")
        // No -XX:+UseCompactObjectHeaders: with it the app crashed in
        // Skiko's Cleaner on a corrupt reference (beast, 2026-12-08),
        // and Talon, run with the flag, crashed in G1 collection.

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
            // Gmail sign-in listens on loopback (jdk.httpserver) and trades its
            // code with java.net.http.
            modules("java.naming", "jdk.crypto.ec", "jdk.httpserver", "java.net.http")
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
