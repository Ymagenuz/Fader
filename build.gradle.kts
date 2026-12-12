// AGP 9 compiles Kotlin itself ("built-in Kotlin"), so there is no kotlin-android plugin.
// The classpath entry below only pins which Kotlin compiler it uses.
buildscript {
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
