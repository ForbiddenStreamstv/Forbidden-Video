plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.forbiddenvideo.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.forbiddenvideo.tv"
        minSdk = 23
        targetSdk = 35
        // The GitHub build passes its run number, so every new build has a higher version (needed for in-app updates).
        val buildNumber = (project.findProperty("buildNumber") as String?)?.toIntOrNull()
        versionCode = buildNumber ?: 4
        versionName = "1.3.${buildNumber ?: 0}"

        // Trakt API app credentials (https://trakt.tv/oauth/applications). Set them in gradle.properties.
        buildConfigField("String", "TRAKT_CLIENT_ID", "\"${project.findProperty("traktClientId") ?: ""}\"")
        // Built-in OMDb key so IMDb ratings and age ratings work for everyone without their own key.
        buildConfigField("String", "OMDB_API_KEY", "\"${project.findProperty("omdbApiKey") ?: ""}\"")
        buildConfigField("String", "TRAKT_CLIENT_SECRET", "\"${project.findProperty("traktClientSecret") ?: ""}\"")
    }

    // Release signing: the GitHub build supplies the key through environment variables (repo secrets).
    // Without them (e.g. a local build) the debug key is used so you still get an installable APK.
    val releaseKeystore = System.getenv("SIGNING_KEYSTORE_PATH")
    signingConfigs {
        create("release") {
            if (releaseKeystore != null) {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.tv:tv-material:1.0.0")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("io.coil-kt:coil-compose:2.7.0")

    // YouTube trailers (official YouTube web player inside a WebView)
    implementation("com.pierfrancescosoffritti.androidyoutubeplayer:core:12.1.0")

}
