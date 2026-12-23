plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "pt.ricardo.estante"
    compileSdk = 34

    defaultConfig {
        applicationId = "pt.ricardo.estante"
        minSdk = 26
        targetSdk = 34
        versionCode = 44
        versionName = "4.4"
    }

    // Chave fixa para que cada nova versão instale por cima da anterior
    signingConfigs {
        getByName("debug") {
            storeFile = file("keystore.jks")
            storePassword = "estante1"
            keyAlias = "estante"
            keyPassword = "estante1"
        }
    }

    buildTypes {
        debug {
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
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0") {
        exclude(group = "org.bouncycastle")   // só serve para PDFs encriptados, e pesa muito
    }
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")
    // Banda desenhada em CBR (RAR)
    implementation("com.github.junrar:junrar:7.5.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
