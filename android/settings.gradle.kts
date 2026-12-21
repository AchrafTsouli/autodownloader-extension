pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "AnimeOrbitAndroid"
include(":app")
// Shared by the Android app and the desktop app (site, library, playback rules).
include(":core")
// Anime Orbit for Windows (Compose Desktop).
include(":desktop")
