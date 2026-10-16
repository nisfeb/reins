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
