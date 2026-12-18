// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 tobuff

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "io.github.tobuff.vlowstate"
    compileSdk = 35
    // Build-Tools 34.0.0: AGP-8.7-Standard und laut F-Droid-Doku die letzte
    // apksigner-Version, deren Signaturen sich mit apksigcopier zuverlässig
    // auf F-Droid-Nachbauten übertragen lassen (35.0.0 ist dafür bekannt
    // problematisch zu sein).
    buildToolsVersion = "34.0.0"

    defaultConfig {
        applicationId = "io.github.tobuff.vlowstate"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    // Release-Signatur ausschließlich aus der Umgebung (GitHub Secrets bzw.
    // lokale, außerhalb des Repositories liegende Datei). Ohne diese Werte
    // entsteht ein unsignierter Release-Build; es gibt keine Debug-Signatur
    // und keine im Repository abgelegten Schlüssel.
    signingConfigs {
        val keystorePath = System.getenv("VLOWSTATE_KEYSTORE_FILE")
        if (!keystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("VLOWSTATE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("VLOWSTATE_KEY_ALIAS") ?: "vlowstate"
                keyPassword = System.getenv("VLOWSTATE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isJniDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            isPseudoLocalesEnabled = false
            // Keine VCS-Metadaten (Commit/Revision) im APK: macht den Build
            // unabhängig vom Vorhandensein eines .git-Verzeichnisses und vom
            // Auscheckpfad, damit Clean-Checkout und Quellarchiv-Nachbau
            // bitgenau übereinstimmen.
            vcsInfo {
                include = false
            }
            signingConfigs.findByName("release")?.let { signingConfig = it }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    // Keine Build-Zeit-/Abhängigkeitsmetadaten im Release-APK; hält das APK
    // frei von Build-Umgebungsinformationen und erleichtert reproduzierbare
    // Builds.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // Die App wechselt die Sprache zur Laufzeit; beide Sprachressourcen
    // müssen daher in jeder APK/AAB enthalten bleiben.
    bundle {
        language {
            enableSplit = false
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
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.paho.mqttv3)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.work.runtime.ktx)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
}
