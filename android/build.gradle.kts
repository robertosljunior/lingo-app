// Versions live in gradle/libs.versions.toml. Android modules use AGP's built-in
// Kotlin; declaring the JVM plugin here pins the Kotlin compiler for every module.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
