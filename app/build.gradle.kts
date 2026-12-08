plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.motobomba.performance"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.motobomba.performance"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-bruto"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
        debug {
            applicationIdSuffix = ".debug"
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
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    // Shizuku API oficial — versão mais recente no Maven Central (12.1.0 — newProcess é público aqui; na 13.x ele virou privado).
    // O app Shizuku (servidor) é v13.6.0; a biblioteca cliente não teve versão mais nova.
    implementation("dev.rikka.shizuku:api:12.1.0")
    implementation("dev.rikka.shizuku:provider:12.1.0")
}
