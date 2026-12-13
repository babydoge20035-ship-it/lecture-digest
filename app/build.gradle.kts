plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The Gemini key is read at build time and never written into the repository.
// In CI it comes from the GEMINI_API_KEY repository secret; locally from an
// environment variable of the same name. Empty is fine: the app then asks for
// the key on the phone and keeps it in its own private storage.
val geminiApiKey: String = System.getenv("GEMINI_API_KEY") ?: ""

android {
    namespace = "com.mohamed.lecturedigest"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mohamed.lecturedigest"
        minSdk = 23
        targetSdk = 35
        versionCode = 6
        versionName = "1.5.0"
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiApiKey\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the local debug key so the APK installs straight from a phone.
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
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
}
