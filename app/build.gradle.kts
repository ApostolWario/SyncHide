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
        versionCode = 17
        versionName = "0.0.17-alpha"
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

// Marco nativo de Android + ZXing core (Java puro, sin AndroidX/Compose) para códigos QR de vinculación.
dependencies {
    implementation("com.google.zxing:core:3.5.3")
}
