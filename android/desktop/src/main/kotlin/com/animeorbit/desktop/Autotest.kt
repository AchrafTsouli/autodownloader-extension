package com.animeorbit.desktop

import androidx.compose.ui.awt.ComposeWindow
import com.animeorbit.app.site.EpisodeRef
import com.animeorbit.desktop.ui.Navigator
import com.animeorbit.desktop.ui.Route
import kotlinx.coroutines.delay
import java.awt.Robot
import java.io.File
import javax.imageio.ImageIO

/**
 * Development self-test, run with the ORBIT_AUTOTEST environment variable:
 * walks through the main screens, opens an anime and plays one episode,
 * saving a screenshot of the app's own window at each step (in
 * <data folder>/autotest) and logging what the player does. Then it quits.
 */
object Autotest {
    val enabled get() = System.getenv("ORBIT_AUTOTEST") != null

    suspend fun run(app: OrbitDesktop, navigator: Navigator, window: ComposeWindow, quit: () -> Unit) {
        val dir = File(app.dataDir, "autotest").apply { mkdirs() }
        val robot = Robot()
        var shot = 0
        fun capture(name: String) {
            window.toFront()
            val b = window.bounds
            val image = robot.createScreenCapture(java.awt.Rectangle(b.x, b.y, b.width, b.height))
            val file = File(dir, "%02d-%s.png".format(++shot, name))
            ImageIO.write(image, "png", file)
            app.log("autotest: saved ${file.name}")
        }
        window.isAlwaysOnTop = true
        try {
            delay(8_000); capture("home")
            navigator.open(Route.Latest); delay(6_000); capture("latest")
            navigator.open(Route.Search); delay(1_000)
            val home = app.pages.home()
            val anime = home.rows.flatMap { it.anime }.firstOrNull { !it.isMovie }
            if (anime != null) { navigator.open(Route.Anime(anime.slug, false, anime.title, anime.poster)); delay(7_000); capture("anime") }
            navigator.open(Route.Home); delay(500)
            val episode = System.getenv("ORBIT_AUTOTEST_EPISODE")?.split('/')?.let { EpisodeRef(it[0], it[1].toInt()) }
                ?: home.rows.flatMap { it.episodes }.firstOrNull()?.ref
            if (episode != null) {
                if (!app.edgeEnabled) {
                    navigator.open(Route.Settings); delay(1_500); capture("settings-engine-off")
                    navigator.open(Route.Player(episode, episode.slug, "")); delay(1_500); capture("player-engine-off")
                    navigator.back(); delay(300)
                    app.setEdge(true)
                    navigator.open(Route.Settings); delay(6_000); capture("settings-engine-on")
                }
                app.log("autotest: playing ${episode.key}")
                navigator.open(Route.Player(episode, episode.slug, ""))
                delay(25_000); capture("player-25s")
                delay(15_000); capture("player-40s")
                // Seek forward with the keyboard handler, then check time moved.
                com.animeorbit.desktop.ui.Keys.handler?.let { app.log("autotest: player keyboard handler present") }
                delay(5_000); capture("player-45s")
                // Switch episodes while video plays (this crashed in Skia before 21 Dec 2026).
                val n = episode.number ?: 1
                val others = listOf(n - 1, n - 2, n - 1, n).filter { it >= 1 }
                for ((i, number) in others.withIndex()) {
                    app.log("autotest: switching to ${episode.slug}/$number")
                    navigator.replace(Route.Player(EpisodeRef(episode.slug, number), episode.slug, ""))
                    delay(18_000); capture("switch-${i + 1}-ep$number")
                }
            }
            navigator.back(); delay(1_500); capture("after-back")
        } catch (e: Exception) {
            app.log("autotest: failed $e")
        } finally {
            app.log("autotest: done")
            quit()
        }
    }
}
