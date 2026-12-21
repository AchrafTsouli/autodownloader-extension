package com.animeorbit.app.site

/**
 * Debug log for the shared code, which cannot use Android's Log. Each app
 * points [sink] at its own log (the Android app: Logcat, tag "AnimeOrbit").
 */
object CoreLog {
    @Volatile var sink: (String) -> Unit = {}
    fun d(message: String) = sink(message)
}
