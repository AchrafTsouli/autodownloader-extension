package com.animeorbit.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.animeorbit.desktop.ui.Keys
import com.animeorbit.desktop.ui.Navigator
import com.animeorbit.desktop.ui.OrbitColors
import com.animeorbit.desktop.ui.Shell
import com.animeorbit.desktop.ui.UiMemory

fun main() {
    val app = OrbitDesktop()
    System.getenv("ORBIT_PROBE")?.let { Probe.run(app, it); kotlin.system.exitProcess(0) }
    Runtime.getRuntime().addShutdownHook(Thread { app.close() })
    Thread.setDefaultUncaughtExceptionHandler { _, e -> app.log("crash: ${e.stackTraceToString()}") }
    SingletonImageLoader.setSafe { context ->
        ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory()) }.crossfade(true).build()
    }
    application {
        val windowState = rememberWindowState(width = 1440.dp, height = 880.dp, position = WindowPosition(Alignment.Center))
        val navigator = remember { Navigator() }
        val memory = remember { UiMemory() }
        Window(
            onCloseRequest = { app.close(); exitApplication() },
            state = windowState,
            title = "Anime Orbit",
            icon = painterResource("icon.png"),
            onPreviewKeyEvent = { event ->
                if (Keys.handler?.invoke(event) == true) return@Window true
                if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                    if (windowState.placement == WindowPlacement.Fullscreen) windowState.placement = WindowPlacement.Floating
                    else navigator.back()
                    true
                } else false
            }
        ) {
            MaterialTheme(colorScheme = OrbitColors) {
                Shell(app, navigator, memory, windowState)
            }
            if (Autotest.enabled) androidx.compose.runtime.LaunchedEffect(Unit) {
                Autotest.run(app, navigator, window) { app.close(); exitApplication() }
            }
        }
    }
}
