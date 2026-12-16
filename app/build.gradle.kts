plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "md.ecobaterie"
    compileSdk = 35

    defaultConfig {
        applicationId = "md.ecobaterie"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.3"
    }

    // Cheie fixă, ca fiecare versiune nouă să se instaleze peste cea veche.
    signingConfigs {
        create("eco") {
            storeFile = file("ecobaterie.keystore")
            storePassword = "ecobaterie"
            keyAlias = "ecobaterie"
            keyPassword = "ecobaterie"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("eco")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("eco")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    // Shizuku: comenzi de sistem (oprire forțată, Restricționat) fără root și fără calculator
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
}
