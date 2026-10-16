// JDK 25 only: the desktop app's JVM flags (compact object headers) don't
// exist before it, so an older build JDK packages an app that cannot start.
check(JavaVersion.current() >= JavaVersion.VERSION_25) {
    "reins-client builds on JDK 25, not ${JavaVersion.current()}; set JAVA_HOME (e.g. ~/jdk-install/jdk-25)"
}

// Declares every plugin once, unapplied, so :composeApp and :androidApp
// share one classloader for AGP and Kotlin. Without it Gradle 9 loads
// them twice and AGP refuses to configure.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.kmp.library) apply false
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.kover) apply false
}
