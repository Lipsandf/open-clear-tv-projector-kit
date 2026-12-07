import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseKey: Map<String, String?> = run {
    val props = Properties()
    val propsFile = listOf(
        rootProject.file("../keystore/keystore.properties"),
        rootProject.file("keystore/keystore.properties"),
    ).firstOrNull { it.isFile }
    propsFile?.inputStream()?.use { props.load(it) }
    fun value(key: String, env: String) = props.getProperty(key) ?: System.getenv(env)
    mapOf(
        "storeFile" to value("storeFile", "LOCALDROP_KEYSTORE_FILE"),
        "storePassword" to value("storePassword", "LOCALDROP_KEYSTORE_PASSWORD"),
        "keyAlias" to value("keyAlias", "LOCALDROP_KEY_ALIAS"),
        "keyPassword" to value("keyPassword", "LOCALDROP_KEY_PASSWORD"),
    )
}
val hasReleaseKey = releaseKey.values.all { !it.isNullOrBlank() }

android {
    namespace = "com.felipe.localdrop"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.felipe.localdrop"
        minSdk = 26
        targetSdk = 35
        versionCode = 7
        versionName = "1.6"
        buildConfigField(
            "String",
            "UPDATE_URL",
            "\"https://api.github.com/repos/Lipsandf/open-clear-tv-projector-kit/releases/latest\""
        )
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = rootProject.file(releaseKey.getValue("storeFile")!!)
                storePassword = releaseKey["storePassword"]
                keyAlias = releaseKey["keyAlias"]
                keyPassword = releaseKey["keyPassword"]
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
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "release" else "debug")
        }
        debug {
            isMinifyEnabled = false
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")

    implementation("androidx.compose.ui:ui:1.10.4")
    implementation("androidx.compose.ui:ui-graphics:1.10.4")
    implementation("androidx.compose.ui:ui-tooling-preview:1.10.4")
    implementation("androidx.compose.foundation:foundation:1.10.4")
    implementation("androidx.compose.material3:material3:1.4.0")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
}
