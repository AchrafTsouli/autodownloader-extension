import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Release signing key, read from android/keystore.properties (kept out of git).
// The phone only installs updates signed with the key it already has, so every
// release must use this same key. Without the file, release builds fall back to
// this computer's debug key and say so.
val releaseKeys = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// Optional parallel install when the original app's signing key is unavailable.
val standalone = providers.gradleProperty("orbitStandalone").orNull == "true"

android {
    namespace = "com.animeorbit.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "com.animeorbit.app"
        minSdk = 29
        targetSdk = 37
        versionCode = 9
        versionName = "2.1.0"
        manifestPlaceholders["appLabel"] = "Anime Orbit"
    }

    signingConfigs {
        if (releaseKeys.getProperty("storeFile") != null) create("release") {
            storeFile = file(releaseKeys.getProperty("storeFile"))
            storePassword = releaseKeys.getProperty("storePassword")
            keyAlias = releaseKeys.getProperty("keyAlias")
            keyPassword = releaseKeys.getProperty("keyPassword")
        }
    }

    buildTypes {
        // A separate app next to the release one, so testing never touches the real library.
        debug {
            applicationIdSuffix = ".debug"
            manifestPlaceholders["appLabel"] = "Orbit Debug"
        }
        release {
            if (standalone) {
                applicationIdSuffix = ".playtest"
                manifestPlaceholders["appLabel"] = "Anime Orbit 1.4.2"
            }
            // Shrunk and optimized: Compose runs several times faster than in the debug build.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug").also {
                logger.warn("keystore.properties not found: release is signed with this computer's debug key, " +
                    "and the phone will refuse it as an update unless that is the key it already has.")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.webkit:webkit:1.18.0")

    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.11.1")
    implementation("androidx.media3:media3-ui:1.11.1")
    implementation("androidx.media3:media3-effect:1.11.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.11.1")
    implementation("androidx.media3:media3-transformer:1.11.1")
    // Casting: Google Cast (Chromecast, Google TV) and its device list. DLNA needs no library.
    implementation("com.google.android.gms:play-services-cast-framework:23.0.0")
    implementation("androidx.mediarouter:mediarouter:1.9.0")
    implementation("androidx.glance:glance-appwidget:1.2.0")
    implementation("androidx.glance:glance-material3:1.2.0")

    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for the parser tests (android.jar only has stubs on the JVM).
    testImplementation("org.json:json:20250517")
}
