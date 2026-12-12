plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Optional: Firebase Web API key for email login.
// Pass it with -PFIREBASE_API_KEY=... or the FIREBASE_API_KEY environment variable (GitHub secret).
// If it is empty, the app uses an offline account stored only on the phone.
fun config(name: String): String =
    (project.findProperty(name) as String?)?.takeIf { it.isNotBlank() }
        ?: System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: ""

val firebaseKey = config("FIREBASE_API_KEY")
val firebaseProject = config("FIREBASE_PROJECT_ID")

android {
    namespace = "com.sudheer.focuslock"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.sudheer.focuslock"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "1.2"
        buildConfigField("String", "FIREBASE_API_KEY", "\"$firebaseKey\"")
        buildConfigField("String", "FIREBASE_PROJECT_ID", "\"$firebaseProject\"")
        buildConfigField("String", "DASHBOARD_URL", "\"https://sudheer898.github.io/focuslock/\"")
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
