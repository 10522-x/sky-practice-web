plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.skypractice.overlay"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.skypractice.overlay"
        minSdk = 26
        targetSdk = 34
        versionCode = 11
        versionName = "0.10.0"

        testInstrumentationRunner = "android.test.InstrumentationTestRunner"
    }

    // Keep the existing debug app signature when moving to another computer.
    signingConfigs.getByName("debug") {
        storeFile = rootProject.file("migration-signing/debug.keystore")
        storePassword = "android"
        keyAlias = "AndroidDebugKey"
        keyPassword = "android"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
