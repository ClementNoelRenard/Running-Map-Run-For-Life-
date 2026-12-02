plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.zombie_map"
    compileSdk {
        version = release(36)
    }

    defaultConfig {
        applicationId = "com.example.zombie_map"
        minSdk = 26    // Android 8.0
        targetSdk = 36 // Android 16
        versionCode = 11
        versionName = "1.1"

        ndk {
            // Moteur de carte natif (MapLibre) : téléphones ARM 64/32 bits + émulateurs x86_64
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true // version de l'appli dans les User-Agent (Overpass, tuiles)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.activity)
    implementation(libs.material)
    implementation(libs.maplibre.android) // carte vectorielle, 3D, hors ligne
    implementation(libs.okhttp)           // client HTTP de MapLibre (User-Agent, limite de requêtes)
    implementation(libs.gson)             // lecture en flux du plan des rues (Overpass)
    implementation(libs.health.connect)   // export des courses vers Santé Connect
    implementation(libs.coroutines.android)

    testImplementation(libs.junit)
}
