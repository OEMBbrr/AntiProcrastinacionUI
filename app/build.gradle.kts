plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.antiprocrastinacion.lock"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.antiprocrastinacion.lock"
        minSdk = 26
        targetSdk = 35
    versionCode = 254
    versionName = "26.4.0"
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
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.animation:animation")
    
    // JSON serialization
    implementation("com.google.code.gson:gson:2.11.0")

    // Google Sign-In con Credential Manager
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // V24 (Propuesta 4): biometría/PIN para proteger ajustes sensibles
    implementation("androidx.biometric:biometric:1.1.0")

    implementation("com.google.android.gms:play-services-ads:23.6.0")

    // V43: QR code generation for TOTP (Google Authenticator)
    implementation("com.google.zxing:core:3.5.3")

    // IA local offline (GGUF, llama.cpp b9878, arm64-v8a, ~2 MB AAR, sin NDK)
    implementation("dev.ffmpegkit-maintained:llama-android:0.1.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    // Simulación interna / tests unitarios (V34: SleepAlarmCalculator)
    testImplementation("junit:junit:4.13.2")
}
