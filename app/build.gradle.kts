plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.rokhman.floatingplayer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.rokhman.floatingplayer"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    signingConfigs {
        getByName("debug") {
            val ks = rootProject.file("keystore/app.jks")
            if (ks.exists()) {
                storeFile = ks
                storePassword = "android"
                keyAlias = "appkey"
                keyPassword = "android"
            }
        }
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

    lint {
        abortOnError = false
    }
}

dependencies {
    implementation("androidx.media3:media3-exoplayer:1.5.1")
}
