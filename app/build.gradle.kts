plugins {
    id("com.android.application")
}

val geckoviewVersion: String by project

android {
    namespace = "app.fulltilt.launcher"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.fulltilt.launcher"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    signingConfigs {
        // Fixed sideload key kept in the repo so every build can update the previous install.
        create("sideload") {
            storeFile = rootProject.file("keystore/fulltilt.jks")
            storePassword = "fulltilt"
            keyAlias = "fulltilt"
            keyPassword = "fulltilt"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("sideload")
        }
        debug {
            signingConfig = signingConfigs.getByName("sideload")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("armeabi-v7a", "arm64-v8a")
            isUniversalApk = false
        }
    }

    // Store native libraries compressed: the engine is ~120 MB otherwise.
    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("org.mozilla.geckoview:geckoview:$geckoviewVersion")
}
