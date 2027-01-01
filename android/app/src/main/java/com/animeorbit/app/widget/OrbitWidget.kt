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
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.animeorbit.app.MainActivity
import com.animeorbit.app.OrbitApp
import com.animeorbit.app.ui.OrbitPalette

/** Opens the app on an anime page. */
private fun open(context: Context, slug: String, movie: Boolean) =
    android.content.Intent(context, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_ANIME, slug)
        .putExtra(MainActivity.EXTRA_MOVIE, movie)
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)

private fun openHome(context: Context) =
    android.content.Intent(context, MainActivity::class.java)
        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)

/**
 * Celestial Cinema Home-Screen Widget: adapts to the user's chosen OrbitPalette & surface mode
 * (Obsidian / AMOLED / Daylight) and shows Continue Watching cards + New Episode badges.
 */
class OrbitWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = (context.applicationContext as OrbitApp).library.value
        val settings = data.settings
        val palette = OrbitPalette.byId(settings.themePalette)
        val mode = settings.resolvedThemeMode
        val isLight = mode == "light"
        val isAr = settings.language == "ar"

        val resume = data.progress.values
            .filter { it.fraction >= 0.02f && it.positionMs < it.durationMs && !data.isWatched(it.ref) }
            .sortedByDescending { it.updatedAt }
            .take(3)
        val since = System.currentTimeMillis() - 24 * 3_600_000L
        val fresh = data.releases.entries
            .filter { it.value > since && it.key.substringBefore('/') in data.follows }
            .sortedByDescending { it.value }
            .take(3)

        val bgColor = when (mode) {
            "amoled" -> Color(0xFF000000)
            "light" -> palette.lightBg
            else -> palette.obsidianBg
        }
        val cardColor = when (mode) {
            "amoled" -> Color(0xFF100E18)
            "light" -> Color(0xFFFFFFFF)
            else -> palette.obsidianCard
        }
        val ink = ColorProvider(if (isLight) Color(0xFF141124) else Color.White)
        val muted = ColorProvider(if (isLight) Color(0xFF5A5570) else Color(0xFFA7A0BD))
        val accentColor = if (isLight) palette.lightPrimary else palette.primary
        val accent = ColorProvider(accentColor)
        val aurora = ColorProvider(if (isLight) Color(0xFF059669) else Color(0xFF56DFAA))
        val onAccent = ColorProvider(if (isLight) Color.White else palette.onPrimary)

        provideContent {
            Column(
                GlanceModifier
                    .fillMaxSize()
                    .background(bgColor)
                    .cornerRadius(22.dp)
                    .padding(14.dp)
            ) {
                Row(
                    GlanceModifier.fillMaxWidth().clickable(actionStartActivity(openHome(context))),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Anime Orbit",
                        style = TextStyle(color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                        modifier = GlanceModifier.defaultWeight()
                    )
                    if (fresh.isNotEmpty()) {
                        Box(
                            GlanceModifier
                                .background(if (isLight) Color(0xFF059669) else Color(0xFF56DFAA))
                                .cornerRadius(50.dp)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                if (isAr) "${fresh.size} جديد" else "${fresh.size} NEW",
                                style = TextStyle(color = onAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }

                Spacer(GlanceModifier.height(8.dp))

                if (resume.isEmpty() && fresh.isEmpty()) {
                    Box(
                        GlanceModifier.fillMaxWidth().background(cardColor).cornerRadius(14.dp).padding(12.dp)
                            .clickable(actionStartActivity(openHome(context)))
                    ) {
                        Text(
                            if (isAr) "ابدأ مشاهدة حلقة لتظهر هنا" else "Start an episode to resume it here.",
                            style = TextStyle(color = muted, fontSize = 13.sp)
                        )
                    }
                }

                if (resume.isNotEmpty()) {
                    Text(
                        if (isAr) "متابعة المشاهدة" else "Continue watching",
                        style = TextStyle(color = muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    )
                    Spacer(GlanceModifier.height(4.dp))
                    resume.forEach { p ->
                        val pct = (p.fraction * 100).toInt().coerceIn(0, 100)
                        Row(
                            GlanceModifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .background(cardColor)
                                .cornerRadius(14.dp)
                                .clickable(actionStartActivity(open(context, p.slug, p.number == 0)))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("▶", style = TextStyle(color = accent, fontSize = 12.sp, fontWeight = FontWeight.Bold))
                            Spacer(GlanceModifier.width(8.dp))
                            Text(
                                p.title + if (p.number > 0) " · E${p.number}" else "",
                                maxLines = 1,
                                style = TextStyle(color = ink, fontSize = 13.sp, fontWeight = FontWeight.Bold),
                                modifier = GlanceModifier.defaultWeight()
                            )
                            Spacer(GlanceModifier.width(6.dp))
                            Text("$pct%", style = TextStyle(color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold))
                        }
                    }
                }

                if (fresh.isNotEmpty()) {
                    Spacer(GlanceModifier.height(6.dp))
                    Text(
                        if (isAr) "حلقات جديدة اليوم" else "New today",
                        style = TextStyle(color = muted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    )
                    Spacer(GlanceModifier.height(3.dp))
                    fresh.forEach { (key, _) ->
                        val slug = key.substringBefore('/')
                        val title = data.follows[slug]?.title ?: slug
                        Row(
                            GlanceModifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .clickable(actionStartActivity(open(context, slug, false)))
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("●", style = TextStyle(color = aurora, fontSize = 10.sp))
                            Spacer(GlanceModifier.width(6.dp))
                            Text(
                                "$title · E${key.substringAfter('/')}",
                                maxLines = 1,
                                style = TextStyle(color = ink, fontSize = 12.sp)
                            )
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
