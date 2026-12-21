import org.jetbrains.compose.desktop.application.dsl.TargetFormat

// Anime Orbit for Windows: Compose Desktop on the shared :core module.
// Video plays in VLC (libVLC, installed with VLC media player); WitAnime's
// servers are read through Microsoft Edge running in the background.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    // Android has org.json built in; the shared code needs it here.
    implementation("org.json:json:20250517")
    // libVLC bindings; also brings JNA (used to keep the engine's window out of the taskbar).
    implementation("uk.co.caprica:vlcj:4.12.1")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")

    testImplementation("junit:junit:4.13.2")
}

compose.desktop {
    application {
        mainClass = "com.animeorbit.desktop.MainKt"
        jvmArgs += listOf("-Xmx768m", "-Dfile.encoding=UTF-8")
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Anime Orbit"
            packageVersion = "1.0.0"
            description = "Watch WitAnime on your PC"
            vendor = "Anime Orbit"
            modules("java.net.http", "jdk.httpserver", "java.naming", "jdk.crypto.ec", "java.sql")
            windows {
                menuGroup = "Anime Orbit"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "5f0c6f6e-7a0b-4d0a-9a39-1b7e3c2d8a41"
                iconFile.set(project.file("icon.ico"))
            }
        }
    }
}
