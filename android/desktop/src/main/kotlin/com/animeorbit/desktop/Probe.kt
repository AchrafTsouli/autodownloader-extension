package com.animeorbit.desktop

import com.animeorbit.app.site.EpisodeRef
import kotlinx.coroutines.runBlocking

/**
 * Development probe (ORBIT_PROBE=slug/number): loads an episode's servers
 * through the engine and tries every streaming server once, logging what
 * each one hands over. No window.
 */
object Probe {
    fun run(app: OrbitDesktop, target: String) = runBlocking {
        val (slug, number) = target.split('/')
        val ref = EpisodeRef(slug, number.toInt())
        try {
            app.engine.start()
            val sources = app.engine.sources(ref).filter { it.kind == "players" }
            app.log("probe: ${sources.size} servers: ${sources.joinToString { it.label + "/" + it.quality }}")
            val only = System.getenv("ORBIT_PROBE_SERVERS")?.split(',')
            for (source in sources.distinctBy { it.label }.filter { only == null || it.label in only }) {
                val started = System.currentTimeMillis()
                val stream = runCatching { app.engine.resolveStream(source.token, 30_000) }.getOrElse { app.log("probe: ${source.label} error $it"); null }
                app.log("probe: ${source.label} ${source.quality} -> ${stream?.url?.take(110) ?: "NOTHING"} (${System.currentTimeMillis() - started} ms)")
            }
        } finally {
            app.close()
        }
    }
}
