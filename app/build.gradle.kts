plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The Gemini key is read at build time and never written into the repository.
// In CI it comes from the GEMINI_API_KEY repository secret; locally from an
// environment variable of the same name. Empty is fine: the app then asks for
// the key on the phone and keeps it in its own private storage.
val geminiApiKey: String = System.getenv("GEMINI_API_KEY") ?: ""

// Signing: every build must use the same key, or Android refuses to install a
// new APK over the installed one ("App not installed"). In CI the keystore is
// restored from repository secrets and its path arrives in KEYSTORE_PATH; no
// signing material is stored in this public repository.
val stableKeystore = System.getenv("KEYSTORE_PATH")?.let { rootProject.file(it) }?.takeIf { it.exists() }

android {
    namespace = "com.mohamed.lecturedigest"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mohamed.lecturedigest"
        minSdk = 23
        targetSdk = 35
        versionCode = 7
        versionName = "1.5.1"
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiApiKey\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("stable") {
            if (stableKeystore != null) {
                storeFile = stableKeystore
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // The stable key when it is available; the throwaway debug key only
            // for a local build where no keystore was supplied.
            signingConfig = if (stableKeystore != null) {
                signingConfigs.getByName("stable")
            } else {
                signingConfigs.getByName("debug")
            }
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
