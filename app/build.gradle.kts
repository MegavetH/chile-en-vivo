plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val repo = System.getenv("GITHUB_REPOSITORY") ?: ""
val numeroVersion = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

android {
    namespace = "cl.casa.camaras"
    compileSdk = 34

    defaultConfig {
        applicationId = "cl.casa.camaras"
        minSdk = 21
        targetSdk = 34
        versionCode = numeroVersion
        versionName = "1.$numeroVersion"
        buildConfigField("String", "REPO", "\"$repo\"")
        // Casi todos los Android TV usan ARM; así la APK pesa la mitad.
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") }
    }

    signingConfigs {
        create("casa") {
            storeFile = rootProject.file("firma/casa.jks")
            storePassword = "camarascasa"
            keyAlias = "camarascasa"
            keyPassword = "camarascasa"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("casa")
        }
    }

    buildFeatures { buildConfig = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }
}

dependencies {
    implementation("org.videolan.android:libvlc-all:3.5.1")
    implementation("androidx.core:core:1.13.1")
}
