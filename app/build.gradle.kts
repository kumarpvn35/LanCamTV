plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.lancam.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lancam.tv"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.2"
        // TV boxes are ARM; leaving out x86 keeps LibVLC's native libraries smaller.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }
    packaging {
        // LibVLC's .so files must be extracted for it to load them on older Android versions.
        jniLibs.useLegacyPackaging = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so the APK can be sideloaded directly.
            signingConfig = signingConfigs.getByName("debug")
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
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")

    // LibVLC instead of ExoPlayer: it plays Hikvision H.265 RTSP, whose SDP has no fmtp line.
    implementation("org.videolan.android:libvlc-all:3.6.5")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
