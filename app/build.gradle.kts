plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.fader"
    // Compose 1.13 needs the 37.1+ APIs to compile; this does not change runtime behaviour.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "app.fader"
        // DynamicsProcessing, the effect that does the fine gain, arrived in API 28.
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    // The release key never enters the repository. Where it is and its password come from
    // Gradle properties, normally in gradle.properties in the Gradle user home (see the README).
    // Without them, release builds come out unsigned.
    val releaseStoreFile = providers.gradleProperty("fader.storeFile").orNull
    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = providers.gradleProperty("fader.storePassword").get()
                keyAlias = providers.gradleProperty("fader.keyAlias").orElse("fader").get()
                // A PKCS12 keystore, keytool's default, has one password for the store and the key.
                keyPassword = providers.gradleProperty("fader.keyPassword").orElse(storePassword!!).get()
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
}
