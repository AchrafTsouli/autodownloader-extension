package com.animeorbit.app.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Selectable Celestial Cinema color palettes (each tints accents, auras & obsidian depth). */
enum class OrbitPalette(
    val id: String,
    val nameEn: String,
    val nameAr: String,
    val hexLabel: String,
    val primary: Color,
    val secondary: Color,
    val onPrimary: Color,
    val lightPrimary: Color,
    val lightSecondary: Color,
    val obsidianBg: Color,
    val obsidianCard: Color,
    val obsidianCardHigh: Color,
    val obsidianVariant: Color,
    val lightBg: Color
) {
    VIOLET(
        id = "violet",
        nameEn = "Celestial Violet",
        nameAr = "بنفسجي سماوي",
        hexLabel = "#b79aff",
        primary = Color(0xFFB79AFF),
        secondary = Color(0xFFF5B971),
        onPrimary = Color(0xFF160B2E),
        lightPrimary = Color(0xFF6B46E5),
        lightSecondary = Color(0xFFD97706),
        obsidianBg = Color(0xFF09080F),
        obsidianCard = Color(0xFF141122),
        obsidianCardHigh = Color(0xFF1B172E),
        obsidianVariant = Color(0xFF241F3B),
        lightBg = Color(0xFFF5F3FC)
    ),
    CYBER(
        id = "cyber",
        nameEn = "Orbital Blade",
        nameAr = "سايبر مداري",
        hexLabel = "#38bdf8",
        primary = Color(0xFF38BDF8),
        secondary = Color(0xFFF472B6),
        onPrimary = Color(0xFF031D2E),
        lightPrimary = Color(0xFF0284C7),
        lightSecondary = Color(0xFFDB2777),
        obsidianBg = Color(0xFF060B12),
        obsidianCard = Color(0xFF0D1624),
        obsidianCardHigh = Color(0xFF132033),
        obsidianVariant = Color(0xFF1B2C44),
        lightBg = Color(0xFFF0F8FF)
    ),
    AURORA(
        id = "aurora",
        nameEn = "Beyond Aurora",
        nameAr = "شفق قطبي",
        hexLabel = "#34d399",
        primary = Color(0xFF34D399),
        secondary = Color(0xFFB79AFF),
        onPrimary = Color(0xFF032318),
        lightPrimary = Color(0xFF059669),
        lightSecondary = Color(0xFF7C3AED),
        obsidianBg = Color(0xFF06100D),
        obsidianCard = Color(0xFF0D1D18),
        obsidianCardHigh = Color(0xFF132922),
        obsidianVariant = Color(0xFF1B372E),
        lightBg = Color(0xFFF0FBF6)
    ),
    CRIMSON(
        id = "crimson",
        nameEn = "Crimson Torii",
        nameAr = "قرمزي",
        hexLabel = "#fb7185",
        primary = Color(0xFFFB7185),
        secondary = Color(0xFF60A5FA),
        onPrimary = Color(0xFF2B0710),
        lightPrimary = Color(0xFFE11D48),
        lightSecondary = Color(0xFF2563EB),
        obsidianBg = Color(0xFF11070A),
        obsidianCard = Color(0xFF1E0F15),
        obsidianCardHigh = Color(0xFF29151D),
        obsidianVariant = Color(0xFF371D27),
        lightBg = Color(0xFFFFF3F5)
    ),
    GOLD(
        id = "gold",
        nameEn = "Solar Eclipse",
        nameAr = "كسوف ذهبي",
        hexLabel = "#fbbf24",
        primary = Color(0xFFFBBF24),
        secondary = Color(0xFFFB7185),
        onPrimary = Color(0xFF271902),
        lightPrimary = Color(0xFFB45309),
        lightSecondary = Color(0xFFE11D48),
        obsidianBg = Color(0xFF100C06),
        obsidianCard = Color(0xFF1D160D),
        obsidianCardHigh = Color(0xFF271E12),
        obsidianVariant = Color(0xFF362A19),
        lightBg = Color(0xFFFFFBF0)
    ),
    SAKURA(
        id = "sakura",
        nameEn = "Sakura Dawn",
        nameAr = "فجر الساكورا",
        hexLabel = "#f9a8d4",
        primary = Color(0xFFF9A8D4),
        secondary = Color(0xFFA78BFA),
        onPrimary = Color(0xFF2C091F),
        lightPrimary = Color(0xFFC026D3),
        lightSecondary = Color(0xFF7C3AED),
        obsidianBg = Color(0xFF110810),
        obsidianCard = Color(0xFF1E101D),
        obsidianCardHigh = Color(0xFF2A1629),
        obsidianVariant = Color(0xFF381F37),
        lightBg = Color(0xFFFDF4FA)
    );

    companion object {
        fun byId(id: String): OrbitPalette = entries.firstOrNull { it.id == id } ?: VIOLET
    }
}

/** Anime Orbit 2.0 — Reactive Celestial Cinema theme tokens. */
object Celestial {
    var activePalette by mutableStateOf(OrbitPalette.VIOLET)
    var activeMode by mutableStateOf("obsidian")
    var adaptiveAuraEnabled by mutableStateOf(true)

    fun applyTheme(paletteId: String, mode: String, adaptiveAura: Boolean) {
        activePalette = OrbitPalette.byId(paletteId)
        activeMode = mode
        adaptiveAuraEnabled = adaptiveAura
    }

    val isLight: Boolean get() = activeMode == "light"
    val isAmoled: Boolean get() = activeMode == "amoled"

    val AmoledCanvas = Color(0xFF000000)
    val AmoledCard = Color(0xFF0B0A11)
    val AmoledCardHigh = Color(0xFF13111D)
    val AmoledVariant = Color(0xFF1B1828)

    /** Primary theme accent (shifts dynamically with the selected [OrbitPalette]). */
    val Violet: Color get() = if (isLight) activePalette.lightPrimary else activePalette.primary
    val OnViolet: Color get() = if (isLight) Color.White else activePalette.onPrimary
    /** Secondary theme accent (shifts dynamically with the selected [OrbitPalette]). */
    val Amber: Color get() = if (isLight) activePalette.lightSecondary else activePalette.secondary
    /** Semantic success/live accent. */
    val Aurora: Color get() = if (isLight) Color(0xFF059669) else Color(0xFF56DFAA)
    /** Semantic alert/destructive accent. */
    val Rose: Color get() = if (isLight) Color(0xFFE11D48) else Color(0xFFFB7185)

    /** Adaptive foreground ink (white on dark/AMOLED, deep obsidian on Daylight light). */
    val Ink: Color get() = if (isLight) Color(0xFF141124) else Color.White
    val GlassRim: Color get() = if (isLight) Color(0x1E141124) else Color.White.copy(alpha = 0.11f)
    val GlassRimStrong: Color get() = if (isLight) Color(0x30141124) else Color.White.copy(alpha = 0.18f)
    val CardBorder: Color get() = if (isLight) Color(0x16141124) else Color.White.copy(alpha = 0.08f)
    val GlassLight: Color get() = if (isLight) Color(0x0E141124) else Color.White.copy(alpha = 0.08f)
    val SubtleFill: Color get() = if (isLight) Color(0x08141124) else Color.White.copy(alpha = 0.04f)
    val GlassDark: Color get() = if (isLight) Color(0xF0FFFFFF) else Color(0xC4100E1B)
    val GlassAmoled = Color(0xD80A090F)
    /** Always-dark glass for overlays over video or photography (player HUD, poster badges). */
    val GlassPhoto = Color(0xC80D0B16)
}

fun celestialColorScheme(palette: OrbitPalette, mode: String): ColorScheme {
    if (mode == "light") {
        return lightColorScheme(
            primary = palette.lightPrimary,
            onPrimary = Color.White,
            primaryContainer = palette.lightPrimary.copy(alpha = 0.14f),
            onPrimaryContainer = palette.lightPrimary,
            secondary = palette.lightSecondary,
            onSecondary = Color.White,
            secondaryContainer = palette.lightSecondary.copy(alpha = 0.14f),
            onSecondaryContainer = palette.lightSecondary,
            tertiary = Color(0xFF059669),
            background = palette.lightBg,
            onBackground = Color(0xFF141124),
            surface = palette.lightBg,
            onSurface = Color(0xFF141124),
            onSurfaceVariant = Color(0xFF5A5570),
            surfaceContainer = Color(0xFFFFFFFF),
            surfaceContainerHigh = Color(0xFFF3F1F8),
            surfaceVariant = Color(0xFFE7E3F1),
            outline = Color(0x2A141124),
            outlineVariant = Color(0x16141124)
        )
    }
    val obsidian = darkColorScheme(
        primary = palette.primary,
        onPrimary = palette.onPrimary,
        primaryContainer = palette.primary.copy(alpha = 0.22f),
        onPrimaryContainer = Color(0xFFF4EEFF),
        secondary = palette.secondary,
        onSecondary = Color(0xFF0A0A12),
        secondaryContainer = palette.secondary.copy(alpha = 0.2f),
        onSecondaryContainer = Color(0xFFF8F4FF),
        tertiary = Color(0xFF56DFAA),
        background = palette.obsidianBg,
        onBackground = Color(0xFFF5F3FF),
        surface = palette.obsidianBg,
        onSurface = Color(0xFFF5F3FF),
        onSurfaceVariant = Color(0xFFA7A0BD),
        surfaceContainer = palette.obsidianCard,
        surfaceContainerHigh = palette.obsidianCardHigh,
        surfaceVariant = palette.obsidianVariant,
        outline = Color.White.copy(alpha = 0.14f),
        outlineVariant = Color.White.copy(alpha = 0.08f)
    )
    return if (mode == "amoled") obsidian.copy(
        background = Celestial.AmoledCanvas,
        surface = Celestial.AmoledCanvas,
        surfaceContainer = Celestial.AmoledCard,
        surfaceContainerHigh = Celestial.AmoledCardHigh,
        surfaceVariant = Celestial.AmoledVariant
    ) else obsidian
}

/** Translucent frosted cinema glass container with a 1.dp specular light rim. */
@Composable
fun Modifier.celestialGlass(
    shape: Shape = RoundedCornerShape(20.dp),
    borderColor: Color = Celestial.GlassRim,
    fill: Color? = null
): Modifier {
    val bg = fill ?: when {
        Celestial.isLight -> Celestial.GlassDark
        Celestial.isAmoled -> Celestial.GlassAmoled
        else -> Celestial.GlassDark
    }
    return this.clip(shape).background(bg).border(1.dp, borderColor, shape)
}

/** Subtle elevated surface card with specular edge. */
@Composable
fun Modifier.celestialCard(
    shape: Shape = RoundedCornerShape(18.dp),
    borderColor: Color = Celestial.CardBorder
): Modifier = this.clip(shape).background(MaterialTheme.colorScheme.surfaceContainer).border(1.dp, borderColor, shape)

/** Extracted vibrant pair from an anime poster for the Adaptive Poster Aura Engine. */
data class PosterAura(val primary: Color = Celestial.Violet, val secondary: Color = Celestial.Amber)

private object AuraCache {
    private val cache = ConcurrentHashMap<String, PosterAura>()

    fun get(url: String): PosterAura? = cache[url]

    fun extract(url: String, bitmap: Bitmap): PosterAura {
        cache[url]?.let { return it }
        val stepX = (bitmap.width / 18).coerceAtLeast(1)
        val stepY = (bitmap.height / 18).coerceAtLeast(1)
        val hsv = FloatArray(3)
        val weights = FloatArray(12)
        val bestColor = IntArray(12)
        val bestScore = FloatArray(12)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                android.graphics.Color.colorToHSV(pixel, hsv)
                val sat = hsv[1]
                val v = hsv[2]
                if (sat >= 0.28f && v in 0.28f..0.96f) {
                    val bucket = ((hsv[0] / 30f).toInt()).coerceIn(0, 11)
                    val score = sat * (1f - kotlin.math.abs(v - 0.72f))
                    weights[bucket] += score
                    if (score > bestScore[bucket]) {
                        bestScore[bucket] = score
                        bestColor[bucket] = pixel
                    }
                }
                x += stepX
            }
            y += stepY
        }
        val ranked = (0 until 12).filter { weights[it] > 0f }.sortedByDescending { weights[it] }
        val primary = ranked.firstOrNull()?.let { brightenForDark(bestColor[it]) } ?: Celestial.Violet
        val secondaryBucket = ranked.drop(1).firstOrNull { kotlin.math.min(kotlin.math.abs(it - ranked.first()), 12 - kotlin.math.abs(it - ranked.first())) >= 2 }
            ?: ranked.getOrNull(1)
        val secondary = secondaryBucket?.let { brightenForDark(bestColor[it]) } ?: Celestial.Amber
        return PosterAura(primary, secondary).also {
            if (cache.size > 160) cache.clear()
            cache[url] = it
        }
    }

    private fun brightenForDark(pixel: Int): Color {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(pixel, hsv)
        hsv[1] = hsv[1].coerceIn(0.38f, 0.78f)
        hsv[2] = hsv[2].coerceIn(0.80f, 0.96f)
        return Color(android.graphics.Color.HSVToColor(hsv))
    }
}

/**
 * Samples the vibrant primary & secondary accent from [imageUrl] using Coil's cache
 * when Adaptive Poster Aura is enabled, or locks to the active theme palette otherwise.
 */
@Composable
fun rememberPosterAura(imageUrl: String?): PosterAura {
    val context = LocalContext.current
    val adaptive = Celestial.adaptiveAuraEnabled
    val palettePrimary = Celestial.Violet
    val paletteSecondary = Celestial.Amber
    var target by remember(imageUrl, adaptive, palettePrimary, paletteSecondary) {
        mutableStateOf(
            if (!adaptive) PosterAura(palettePrimary, paletteSecondary)
            else imageUrl?.let { AuraCache.get(it) } ?: PosterAura(palettePrimary, paletteSecondary)
        )
    }

    LaunchedEffect(imageUrl, adaptive, palettePrimary, paletteSecondary) {
        if (!adaptive || imageUrl.isNullOrBlank()) {
            target = PosterAura(palettePrimary, paletteSecondary)
            return@LaunchedEffect
        }
        AuraCache.get(imageUrl)?.let {
            target = it
            return@LaunchedEffect
        }
        val extracted = withContext(Dispatchers.IO) {
            runCatching {
                val loader = SingletonImageLoader.get(context)
                val req = ImageRequest.Builder(context)
                    .data(imageUrl)
                    .size(96, 96)
                    .allowHardware(false)
                    .build()
                val res = loader.execute(req) as? SuccessResult ?: return@runCatching null
                AuraCache.extract(imageUrl, res.image.toBitmap())
            }.getOrNull()
        }
        if (extracted != null) target = extracted
    }

    val primary by animateColorAsState(target.primary, tween(650), label = "auraPrimary")
    val secondary by animateColorAsState(target.secondary, tween(650), label = "auraSecondary")
    return PosterAura(primary, secondary)
}

/** Ambient top-of-screen nebula glow driven by the current [PosterAura]. */
@Composable
fun CelestialAuraBackdrop(aura: PosterAura, modifier: Modifier = Modifier, intensity: Float = 0.34f) {
    val effective = if (Celestial.isLight) intensity * 0.65f else intensity
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(aura.primary.copy(alpha = effective), Color.Transparent),
                center = Offset(w * 0.45f, h * 0.08f),
                radius = maxOf(w, h) * 0.85f
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(aura.secondary.copy(alpha = effective * 0.62f), Color.Transparent),
                center = Offset(w * 0.85f, h * 0.25f),
                radius = maxOf(w, h) * 0.65f
            )
        )
    }
}

/** Luminous gradient orbital progress track (replaces flat LinearProgressIndicator). */
@Composable
fun OrbitalBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    primary: Color = Celestial.Violet,
    secondary: Color = Celestial.Amber,
    trackColor: Color = Celestial.Ink.copy(alpha = 0.14f)
) {
    val clamped = fraction.coerceIn(0f, 1f)
    Box(modifier.clip(RoundedCornerShape(50)).background(trackColor)) {
        if (clamped > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(clamped)
                    .height(4.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(primary, secondary)))
            )
        }
    }
}

/** Circular orbital completion ring used on Library Constellation cards. */
@Composable
fun OrbitalProgressRing(
    fraction: Float,
    label: String,
    primary: Color = Celestial.Violet,
    secondary: Color = Celestial.Amber,
    size: Dp = 44.dp
) {
    val clamped = fraction.coerceIn(0f, 1f)
    val track = Celestial.Ink.copy(alpha = 0.12f)
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = 3.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(
                color = track,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(stroke, cap = StrokeCap.Round)
            )
            if (clamped > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(primary, secondary, primary)),
                    startAngle = -90f,
                    sweepAngle = 360f * clamped,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round)
                )
            }
        }
        Text(label, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Celestial.Ink.copy(alpha = 0.9f), maxLines = 1)
    }
}

/** Slowly rotating concentric orbital rings used in the Player Lock-On resolver. */
@Composable
fun OrbitalLockRings(
    primary: Color,
    secondary: Color,
    modifier: Modifier = Modifier,
    spinning: Boolean = true
) {
    val transition = rememberInfiniteTransition(label = "orbitalRings")
    val angle1 by transition.animateFloat(
        initialValue = 0f, targetValue = 360f, label = "a1",
        animationSpec = infiniteRepeatable(tween(if (spinning) 16_000 else 60_000, easing = LinearEasing))
    )
    val angle2 by transition.animateFloat(
        initialValue = 360f, targetValue = 0f, label = "a2",
        animationSpec = infiniteRepeatable(tween(if (spinning) 24_000 else 80_000, easing = LinearEasing))
    )
    val pulse by transition.animateFloat(
        initialValue = 0.35f, targetValue = 0.75f, label = "pulse",
        animationSpec = infiniteRepeatable(tween(2_200), RepeatMode.Reverse)
    )
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val rOuter = minOf(cx, cy) * 0.94f
        val rMid = minOf(cx, cy) * 0.74f
        val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 16f), 0f)

        rotate(angle1, Offset(cx, cy)) {
            drawCircle(
                color = primary.copy(alpha = 0.45f),
                radius = rOuter,
                center = Offset(cx, cy),
                style = Stroke(width = 1.4.dp.toPx(), pathEffect = dash)
            )
            drawCircle(
                color = Celestial.Aurora,
                radius = 3.dp.toPx(),
                center = Offset(cx + rOuter, cy)
            )
        }
        rotate(angle2, Offset(cx, cy)) {
            drawOval(
                color = secondary.copy(alpha = 0.42f),
                topLeft = Offset(cx - rOuter * 0.92f, cy - rOuter * 0.44f),
                size = Size(rOuter * 1.84f, rOuter * 0.88f),
                style = Stroke(width = 1.2.dp.toPx())
            )
        }
        drawCircle(
            color = primary.copy(alpha = pulse * 0.35f),
            radius = rMid,
            center = Offset(cx, cy),
            style = Stroke(width = 1.dp.toPx())
        )
    }
}
