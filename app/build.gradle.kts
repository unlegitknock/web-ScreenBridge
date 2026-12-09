plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.screenbridge.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.screenbridge.app"
        minSdk = 29          // Android 10: needed for reliable hardware-encoder detection
        targetSdk = 36       // Android 16
        versionCode = 1
        versionName = "1.0.0"
        ndk {
            // The S23+ is arm64. Keeping only arm64 keeps the APK small (WebRTC is a native library).
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the debug key so the release APK installs directly by sideloading.
            // Replace with your own signing config if you ever distribute it.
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
        buildConfig = true
    }
    lint {
        // Don't let a lint warning block the CI build of a personal sideloaded app.
        checkReleaseBuilds = false
        abortOnError = false
    }
    packaging {
        jniLibs { useLegacyPackaging = false }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.03.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // WebRTC (hardware H.264 via MediaCodec, low-latency transport)
    implementation("io.github.webrtc-sdk:android:125.6422.07")
    // QR code generation
    implementation("com.google.zxing:core:3.5.3")
}
