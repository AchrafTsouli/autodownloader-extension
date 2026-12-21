// Shared code for the Android app and the desktop app: the WitAnime site
// (pages, parsers, host players), the library file and playback rules.
// Plain Kotlin/JVM: nothing here may use Android or a UI toolkit.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    api("com.squareup.okhttp3:okhttp:5.5.1")
    api("org.jsoup:jsoup:1.24.1")
    // Android has org.json built in; the desktop app adds the library itself.
    compileOnly("org.json:json:20250517")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
