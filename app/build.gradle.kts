plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "es.boya.movil"
    compileSdk = 34

    defaultConfig {
        applicationId = "es.boya.movil"
        minSdk = 26
        targetSdk = 34
        versionCode = 15
        versionName = "1.10.2"
    }

    // Firma: en GitHub se usa tu clave guardada en los "secrets"; si no hay, se usa la de depuración
    // (así también se puede compilar en local y el APK se deja instalar).
    signingConfigs {
        val ksFile = System.getenv("BOYA_KS_FILE")
        if (ksFile != null && file(ksFile).exists()) {
            create("boya") {
                storeFile = file(ksFile)
                storePassword = System.getenv("BOYA_KS_PASS")
                keyAlias = System.getenv("BOYA_KEY_ALIAS")
                keyPassword = System.getenv("BOYA_KEY_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("boya") ?: signingConfigs.getByName("debug")
        }
    }
    lint {
        // Falso aviso: la app usa ComponentActivity, no fragmentos.
        disable += "InvalidFragmentVersionForActivityResult"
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
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // Escáner de QR de Google (no pide permiso de cámara a la app)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
}
