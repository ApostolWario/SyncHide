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
        versionCode = 1
        versionName = "0.0.1-alpha"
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

// Sin dependencias a propósito: solo el marco de Android, así el primer APK compila
// sin bajar bibliotecas. Cuando quieras AndroidX o Compose, se añaden aquí.
dependencies {
}
