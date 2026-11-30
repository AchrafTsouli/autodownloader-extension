package com.animeorbit.app.widget

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.animeorbit.app.MainActivity
import com.animeorbit.app.OrbitApp

/** Opens the app on an anime page. */
private fun open(context: Context, slug: String, movie: Boolean) =
    android.content.Intent(context, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_ANIME, slug)
        .putExtra(MainActivity.EXTRA_MOVIE, movie)
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)

/** Home-screen widget: Continue watching, and episodes of your anime uploaded in the last 24 hours. */
class OrbitWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = (context.applicationContext as OrbitApp).library.value
        val resume = data.progress.values.filter { it.fraction >= 0.02f && it.positionMs < it.durationMs && !data.isWatched(it.ref) }.sortedByDescending { it.updatedAt }.take(3)
        val since = System.currentTimeMillis() - 24 * 3_600_000L
        val fresh = data.releases.entries
            .filter { it.value > since && it.key.substringBefore('/') in data.follows }
            .sortedByDescending { it.value }.take(3)
        val white = ColorProvider(Color.White)
        val muted = ColorProvider(Color(0xFFB8B2CC))
        val accent = ColorProvider(Color(0xFFB79AFF))
        provideContent {
            Column(GlanceModifier.fillMaxSize().background(Color(0xFF14111F)).cornerRadius(20.dp).padding(14.dp)) {
                Text("Anime Orbit", style = TextStyle(color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold))
                Spacer(GlanceModifier.height(6.dp))
                if (resume.isEmpty() && fresh.isEmpty()) {
                    Text("Start an episode to see it here.", style = TextStyle(color = muted, fontSize = 13.sp))
                }
                if (resume.isNotEmpty()) {
                    Text("Continue watching", style = TextStyle(color = muted, fontSize = 12.sp))
                    resume.forEach { p ->
                        Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)
                            .clickable(actionStartActivity(open(context, p.slug, p.number == 0)))) {
                            Text("▶ ${p.title}" + if (p.number > 0) " · ${p.number}" else "", maxLines = 1,
                                style = TextStyle(color = white, fontSize = 14.sp))
                        }
                    }
                }
                if (fresh.isNotEmpty()) {
                    Spacer(GlanceModifier.height(6.dp))
                    Text("New today", style = TextStyle(color = muted, fontSize = 12.sp))
                    fresh.forEach { (key, _) ->
                        val slug = key.substringBefore('/')
                        val title = data.follows[slug]?.title ?: slug
                        Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)
                            .clickable(actionStartActivity(open(context, slug, false)))) {
                            Text("● $title · ${key.substringAfter('/')}", maxLines = 1, style = TextStyle(color = white, fontSize = 14.sp))
                        }
                    }
                }
            }
        }
    }

    companion object {
        suspend fun refresh(context: Context) = runCatching { OrbitWidget().updateAll(context) }
    }
}

class OrbitWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = OrbitWidget()
}
