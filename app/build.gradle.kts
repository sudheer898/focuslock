plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Optional: Firebase Web API key for email login.
// Pass it with -PFIREBASE_API_KEY=... or the FIREBASE_API_KEY environment variable (GitHub secret).
// If it is empty, the app uses an offline account stored only on the phone.
val firebaseKey: String = (project.findProperty("FIREBASE_API_KEY") as String?)
    ?: System.getenv("FIREBASE_API_KEY")
    ?: ""

android {
    namespace = "com.sudheer.focuslock"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sudheer.focuslock"
        minSdk = 26
        targetSdk = 34
        versionCode = 2
        versionName = "1.1"
        buildConfigField("String", "FIREBASE_API_KEY", "\"$firebaseKey\"")
    }

    // Fixed key so every new build installs as an update over the old one.
    signingConfigs {
        create("shared") {
            storeFile = rootProject.file("keystore/focuslock-debug.jks")
            storePassword = "focuslock"
            keyAlias = "focuslock"
            keyPassword = "focuslock"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        buildConfig = true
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
}
