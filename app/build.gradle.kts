import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    id("org.jetbrains.kotlin.plugin.serialization")
}

val localProperties = Properties().apply {
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
        localPropertiesFile.inputStream().use { load(it) }
    }
}

base {
    archivesName.set("Rupoop-v1.2.0-beta")
}

android {
    namespace = "com.santiago43rus.rupoop"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.santiago43rus.rupoop"
        minSdk = 23
        targetSdk = 37
        versionCode = 11
        versionName = "1.2.0-beta"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "GH_CLIENT_ID", "\"${localProperties.getProperty("GH_CLIENT_ID") ?: ""}\"")
        buildConfigField("String", "PROXY_URL", "\"${localProperties.getProperty("PROXY_URL") ?: ""}\"")
        buildConfigField("String", "DONATE_URL", "\"${localProperties.getProperty("DONATE_URL") ?: ""}\"")
        manifestPlaceholders["appAuthRedirectScheme"] = "rupoop"
    }

    signingConfigs {
        create("release") {
            val keystoreFile = listOf(
                file("keystore.jks"),
                rootProject.file("keystore.jks"),
                rootProject.file("rupoop-key"),
                file("rupoop-key")
            ).firstOrNull { it.exists() }

            if (keystoreFile != null) {
                storeFile = keystoreFile
                storePassword = System.getenv("KEYSTORE_PASSWORD") ?: localProperties.getProperty("KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("KEY_ALIAS") ?: localProperties.getProperty("KEY_ALIAS") ?: ""
                keyPassword = System.getenv("KEY_PASSWORD") ?: localProperties.getProperty("KEY_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    // Android TV Compose
    implementation(libs.androidx.tv.foundation)
    implementation(libs.androidx.tv.material)

    // Security
    implementation(libs.androidx.security.crypto)

    // Auth
    implementation(libs.appauth)

    // JSON Serialization
    implementation(libs.kotlinx.serialization.json)

    // Network & API
    implementation(libs.retrofit)
    implementation(libs.retrofit2.kotlinx.serialization.converter)
    implementation(libs.okhttp)

    // Video Player (Media3)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.session)

    // ViewModel
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // Icons
    implementation(libs.coil.compose)
    implementation(libs.androidx.compose.material.icons.extended)

    // WorkManager for background sync
    implementation(libs.androidx.work.runtime.ktx)

    // Compose animations
    implementation(libs.androidx.compose.animation)

    // QR Code generation
    implementation(libs.zxing.core)

    // Camera (сканер QR для LAN-синхронизации)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    implementation(libs.androidx.media3.transformer)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
