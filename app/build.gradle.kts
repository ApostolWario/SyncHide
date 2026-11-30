plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ea.synchide"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ea.synchide"
        minSdk = 24
        targetSdk = 36
        versionCode = 12
        versionName = "0.0.12-alpha"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// Sin dependencias externas: 100 % marco nativo de Android para sincronización local por Wi-Fi.
dependencies {
}
