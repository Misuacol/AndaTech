plugins {
    alias(libs.plugins.android.application)
    id("com.google.gms.google-services")
}

android {
    namespace = "com.example.andatech"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.andatech"
        minSdk = 24
        targetSdk = 37
        versionCode = 3
        versionName = "3.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Misma clave de depuración en todos los ordenadores del equipo (está en esta carpeta): así su
    // huella SHA-1 (inicio con Google, ya registrada en Firebase) y su key hash (inicio con Facebook,
    // ya registrado en Meta) valen para cualquiera que compile el proyecto. Solo firma la versión de
    // depuración; una versión para Google Play necesitaría su propia clave privada, fuera del proyecto.
    signingConfigs {
        getByName("debug") {
            storeFile = file("andatech-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    // AndroidX y Material Design 3
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.cardview)
    implementation(libs.constraintlayout)
    implementation(libs.fragment)
    implementation(libs.material)
    implementation(libs.recyclerview)
    implementation(libs.viewpager2)
    implementation(libs.core.splashscreen)

    // Firebase: autentificación (correo, Google y Facebook), Firestore y Storage
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.storage)
    implementation(libs.firebase.ui.auth)
    implementation(libs.facebook.login)

    // Imágenes, mapas (OpenStreetMap, sin clave de API), lector QR y MQTT
    implementation(libs.glide)
    implementation(libs.osmdroid)
    implementation(libs.zxing.embedded)
    implementation(libs.paho.mqtt)

    testImplementation(libs.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}
