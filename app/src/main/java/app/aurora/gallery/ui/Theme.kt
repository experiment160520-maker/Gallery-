package app.aurora.gallery.ui

import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.sharp.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aurora.gallery.data.Prefs
import kotlin.math.*

enum class Backdrop { AURORA, OBSIDIAN, OCEAN, CYBER, SAKURA, FOREST, SUNSET, GLASS }
enum class IconSet { ROUNDED, OUTLINED, SHARP, FILLED }

class Palette(
    val primary: Long, val secondary: Long, val background: Long, val surface: Long, val variant: Long, val text: Long,
)

class GalleryTheme(
    val id: String,
    val title: String,
    val tagline: String,
    val backdrop: Backdrop,
    val dark: Palette,
    val light: Palette,
    val corner: Dp,
    val cut: Boolean,
    val thumbCorner: Dp,
    val thumbGap: Dp,
    val font: FontFamily,
    val icons: IconSet,
    val surfaceAlpha: Float,
) {
    val shape: CornerBasedShape get() = if (cut) CutCornerShape(topStart = corner, bottomEnd = corner) else RoundedCornerShape(corner)
    val thumbShape: CornerBasedShape get() = if (cut) CutCornerShape(topStart = thumbCorner, bottomEnd = thumbCorner) else RoundedCornerShape(thumbCorner)
}

val Themes = listOf(
    GalleryTheme(
        "aurora", "Aurora Dream", "Northern lights and soft glow", Backdrop.AURORA,
        Palette(0xFF5CF2C3, 0xFFB388FF, 0xFF070B1C, 0xFF131A33, 0xFF202A4C, 0xFFEAF2FF),
        Palette(0xFF00775C, 0xFF6B3FC4, 0xFFF1F7FF, 0xFFFFFFFF, 0xFFDDE8FA, 0xFF101830),
        24.dp, false, 10.dp, 3.dp, FontFamily.SansSerif, IconSet.ROUNDED, 0.78f,
    ),
    GalleryTheme(
        "obsidian", "Midnight Obsidian", "Pure black, quiet light", Backdrop.OBSIDIAN,
        Palette(0xFFE8E2D2, 0xFF9C8F6E, 0xFF000000, 0xFF0C0C0E, 0xFF1A1A1E, 0xFFF2F0EA),
        Palette(0xFF2B2A27, 0xFF7A6B45, 0xFFF4F3F0, 0xFFFFFFFF, 0xFFE6E4DE, 0xFF151412),
        6.dp, false, 2.dp, 1.dp, FontFamily.SansSerif, IconSet.OUTLINED, 0.92f,
    ),
    GalleryTheme(
        "ocean", "Ocean Motion", "Rolling waves and bubbles", Backdrop.OCEAN,
        Palette(0xFF4FD8FF, 0xFF6EE7D8, 0xFF03182B, 0xFF08263F, 0xFF103A5C, 0xFFE3F6FF),
        Palette(0xFF00658C, 0xFF007A6E, 0xFFEAF8FF, 0xFFFFFFFF, 0xFFD2ECF8, 0xFF04202F),
        32.dp, false, 16.dp, 4.dp, FontFamily.SansSerif, IconSet.ROUNDED, 0.8f,
    ),
    GalleryTheme(
        "cyber", "Cyber Pulse", "Neon grid and hard edges", Backdrop.CYBER,
        Palette(0xFF00F5FF, 0xFFFF2BD6, 0xFF08030F, 0xFF130A20, 0xFF23143A, 0xFFE9FDFF),
        Palette(0xFF006C73, 0xFFAD008E, 0xFFF4F0FA, 0xFFFFFFFF, 0xFFE4DCF2, 0xFF12061F),
        14.dp, true, 8.dp, 3.dp, FontFamily.Monospace, IconSet.SHARP, 0.85f,
    ),
    GalleryTheme(
        "sakura", "Sakura Bloom", "Falling petals, gentle pinks", Backdrop.SAKURA,
        Palette(0xFFFFB1C8, 0xFFE9C1FF, 0xFF1F0F18, 0xFF2F1824, 0xFF462636, 0xFFFFECF2),
        Palette(0xFFA8385F, 0xFF7B4B8E, 0xFFFFF5F7, 0xFFFFFFFF, 0xFFFADDE5, 0xFF2B0F1A),
        28.dp, false, 20.dp, 5.dp, FontFamily.Serif, IconSet.ROUNDED, 0.82f,
    ),
    GalleryTheme(
        "forest", "Emerald Forest", "Fireflies between the leaves", Backdrop.FOREST,
        Palette(0xFF8BE28B, 0xFFE4D27A, 0xFF07170E, 0xFF0F2518, 0xFF1B3A27, 0xFFE9F7EA),
        Palette(0xFF206B30, 0xFF6D5E00, 0xFFF2F8F0, 0xFFFFFFFF, 0xFFDCEBD9, 0xFF0C1F11),
        18.dp, false, 6.dp, 3.dp, FontFamily.Serif, IconSet.OUTLINED, 0.84f,
    ),
    GalleryTheme(
        "sunset", "Sunset Horizon", "A slow sun over warm hills", Backdrop.SUNSET,
        Palette(0xFFFFAB6B, 0xFFFF7BAC, 0xFF1C0B25, 0xFF2C1335, 0xFF44204C, 0xFFFFEFE6),
        Palette(0xFFA8470A, 0xFFB0245F, 0xFFFFF4EC, 0xFFFFFFFF, 0xFFFFE0D0, 0xFF2D1005),
        22.dp, false, 12.dp, 4.dp, FontFamily.SansSerif, IconSet.FILLED, 0.78f,
    ),
    GalleryTheme(
        "glass", "Glass Aurora", "Frosted layers and drifting light", Backdrop.GLASS,
        Palette(0xFFA9C7FF, 0xFFFFB4E6, 0xFF0C1020, 0xFF2A3352, 0xFF3D486E, 0xFFF5F7FF),
        Palette(0xFF3659A8, 0xFF9B3A7F, 0xFFEEF1FA, 0xFFFFFFFF, 0xFFDCE2F4, 0xFF111729),
        30.dp, false, 14.dp, 4.dp, FontFamily.SansSerif, IconSet.OUTLINED, 0.48f,
    ),
)

/** 0 keeps the theme's own colour. */
val Accents = listOf(0L, 0xFFFF5252, 0xFFFF9F43, 0xFFFFD43B, 0xFF51CF66, 0xFF22B8CF, 0xFF5C7CFA, 0xFFCC5DE8, 0xFFFF6B9D)

data class Look(val theme: GalleryTheme, val dark: Boolean, val motion: Int) {
    val animate get() = motion > 0
}

val LocalLook = staticCompositionLocalOf { Look(Themes[0], true, 2) }

/** True while a list is scrolling, so background animation can pause. */
val LocalScrolling = staticCompositionLocalOf { mutableStateOf(false) }

@Composable
fun GalleryMaterial(prefs: Prefs, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val theme = Themes.firstOrNull { it.id == prefs.theme.value } ?: Themes[0]
    val dark = when (prefs.mode.value) {
        1 -> false
        2 -> true
        else -> isSystemInDarkTheme()
    }
    // Respect "remove animations" in system accessibility settings, and battery saver.
    val systemOff = remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val saver = remember { context.getSystemService(PowerManager::class.java).isPowerSaveMode }
    val motion = if (systemOff) 0 else if (saver) minOf(prefs.motion.value, 1) else prefs.motion.value
    val p = if (dark) theme.dark else theme.light
    val accent = Accents.getOrElse(prefs.accent.value) { 0L }
    val primary = if (accent != 0L) lerp(Color(accent), if (dark) Color.White else Color.Black, if (dark) 0.15f else 0.3f) else Color(p.primary)
    val onPrimary = if (primary.luminance() > 0.4f) Color.Black else Color.White
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val colors = base.copy(
        primary = primary, onPrimary = onPrimary,
        secondary = Color(p.secondary), onSecondary = if (dark) Color.Black else Color.White,
        primaryContainer = lerp(Color(p.surface), primary, 0.3f), onPrimaryContainer = Color(p.text),
        secondaryContainer = lerp(Color(p.surface), primary, 0.22f), onSecondaryContainer = Color(p.text),
        background = Color(p.background), onBackground = Color(p.text),
        surface = Color(p.surface), onSurface = Color(p.text),
        surfaceVariant = Color(p.variant), onSurfaceVariant = Color(p.text).copy(alpha = 0.75f),
        surfaceContainer = Color(p.surface), surfaceContainerHigh = Color(p.variant), surfaceContainerHighest = Color(p.variant),
        surfaceContainerLow = Color(p.surface), outline = Color(p.text).copy(alpha = 0.3f),
    )
    val default = Typography()
    fun TextStyle.themed(weight: FontWeight? = null) = copy(fontFamily = theme.font, fontWeight = weight ?: fontWeight)
    val typography = default.copy(
        headlineLarge = default.headlineLarge.themed(FontWeight.Bold),
        headlineMedium = default.headlineMedium.themed(FontWeight.Bold),
        headlineSmall = default.headlineSmall.themed(FontWeight.SemiBold),
        titleLarge = default.titleLarge.themed(FontWeight.SemiBold),
        titleMedium = default.titleMedium.themed(),
        labelLarge = default.labelLarge.themed(),
    )
    CompositionLocalProvider(LocalLook provides Look(theme, dark, motion)) {
        MaterialTheme(
            colorScheme = colors,
            typography = typography,
            shapes = Shapes(small = theme.shape, medium = theme.shape, large = theme.shape),
            content = content,
        )
    }
}

/** Time in seconds, advanced about 30 times a second. Read it only while drawing. */
@Composable
private fun rememberClock(running: Boolean): FloatState {
    val time = remember { mutableFloatStateOf(7f) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            if (now - last >= 32_000_000) {
                time.floatValue += (now - last) / 1_000_000_000f
                last = now
            }
        }
    }
    return time
}

private fun hash(i: Int, salt: Int): Float {
    val x = sin(i * 127.1f + salt * 311.7f) * 43758.547f
    return x - floor(x)
}

/** The animated scene behind each theme. */
@Composable
fun ThemeBackdrop(modifier: Modifier = Modifier, theme: GalleryTheme = LocalLook.current.theme) {
    val look = LocalLook.current
    val scrolling = LocalScrolling.current
    val clock = rememberClock(look.animate && !scrolling.value)
    val background = MaterialTheme.colorScheme.background
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val strength = (if (look.dark) 1f else 0.55f) * (if (look.motion == 1) 0.6f else 1f)
    val density = if (look.motion >= 2) 1f else 0.45f
    val path = remember { Path() }
    Canvas(modifier.background(background)) {
        val t = clock.floatValue * (if (look.motion == 1) 0.5f else 1f)
        when (theme.backdrop) {
            Backdrop.AURORA -> aurora(path, t, primary, secondary, strength)
            Backdrop.OBSIDIAN -> obsidian(t, primary, strength, density)
            Backdrop.OCEAN -> ocean(path, t, primary, secondary, strength, density)
            Backdrop.CYBER -> cyber(t, primary, secondary, strength)
            Backdrop.SAKURA -> sakura(t, primary, secondary, strength, density)
            Backdrop.FOREST -> forest(path, t, primary, secondary, strength, density)
            Backdrop.SUNSET -> sunset(path, t, primary, secondary, strength)
            Backdrop.GLASS -> glass(t, primary, secondary, strength)
        }
    }
}

private fun DrawScope.aurora(path: Path, t: Float, a: Color, b: Color, s: Float) {
    for (ribbon in 0..2) {
        val color = listOf(a, b, lerp(a, b, 0.5f))[ribbon]
        val base = size.height * (0.12f + ribbon * 0.14f)
        path.reset()
        path.moveTo(0f, base)
        for (i in 0..24) {
            val x = size.width * i / 24f
            val y = base + sin(i * 0.33f + t * (0.45f + ribbon * 0.15f) + ribbon * 2) * size.height * 0.055f +
                sin(i * 0.71f - t * 0.3f) * size.height * 0.025f
            path.lineTo(x, y)
        }
        for (i in 24 downTo 0) {
            val x = size.width * i / 24f
            val y = base + size.height * 0.2f + sin(i * 0.27f + t * 0.35f + ribbon) * size.height * 0.07f
            path.lineTo(x, y)
        }
        path.close()
        drawPath(path, Brush.verticalGradient(listOf(Color.Transparent, color.copy(alpha = 0.34f * s), Color.Transparent), base - 60f, base + size.height * 0.25f))
    }
}

private fun DrawScope.obsidian(t: Float, a: Color, s: Float, density: Float) {
    val glow = Offset(size.width * (0.5f + 0.45f * sin(t * 0.13f)), size.height * (0.3f + 0.2f * cos(t * 0.09f)))
    drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.13f * s), Color.Transparent), glow, size.width), size.width, glow)
    for (i in 0 until (70 * density).toInt()) {
        val twinkle = 0.5f + 0.5f * sin(t * (0.6f + hash(i, 3)) + i)
        drawCircle(a.copy(alpha = 0.5f * twinkle * s), 1f + hash(i, 4) * 2f, Offset(hash(i, 1) * size.width, hash(i, 2) * size.height))
    }
}

private fun DrawScope.ocean(path: Path, t: Float, a: Color, b: Color, s: Float, density: Float) {
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, b.copy(alpha = 0.14f * s))))
    for (wave in 0..3) {
        val level = size.height * (0.62f + wave * 0.09f)
        path.reset()
        path.moveTo(0f, size.height)
        for (i in 0..32) {
            val x = size.width * i / 32f
            path.lineTo(x, level + sin(i * 0.4f + t * (0.9f - wave * 0.14f) + wave * 1.7f) * (26f + wave * 8f))
        }
        path.lineTo(size.width, size.height)
        path.close()
        drawPath(path, lerp(a, b, wave / 3f).copy(alpha = 0.11f * s))
    }
    for (i in 0 until (22 * density).toInt()) {
        val rise = (hash(i, 2) - t * (0.02f + hash(i, 5) * 0.04f)).mod(1f)
        val x = hash(i, 1) * size.width + sin(t + i) * 12f
        drawCircle(a.copy(alpha = 0.3f * s), 3f + hash(i, 3) * 11f, Offset(x, rise * size.height), style = Stroke(2f))
    }
}

private fun DrawScope.cyber(t: Float, a: Color, b: Color, s: Float) {
    val horizon = size.height * 0.62f
    for (i in 0..14) {
        val x = size.width * (i / 14f)
        drawLine(a.copy(alpha = 0.2f * s), Offset(size.width / 2 + (x - size.width / 2) * 0.25f, horizon), Offset(size.width / 2 + (x - size.width / 2) * 3f, size.height), 2f)
    }
    for (i in 0..11) {
        val f = ((i + t * 0.6f) % 12f) / 12f
        val y = horizon + (size.height - horizon) * f * f
        drawLine(a.copy(alpha = 0.32f * f * s), Offset(0f, y), Offset(size.width, y), 2f)
    }
    for (i in 0..5) {
        val y = hash(i, 8) * horizon
        val x = ((hash(i, 9) + t * (0.08f + hash(i, 7) * 0.12f)) % 1.3f - 0.3f) * size.width
        drawLine(Brush.horizontalGradient(listOf(Color.Transparent, b.copy(alpha = 0.7f * s)), x, x + size.width * 0.3f), Offset(x, y), Offset(x + size.width * 0.3f, y), 3f)
    }
    val pulse = 0.5f + 0.5f * sin(t * 2f)
    drawLine(b.copy(alpha = (0.25f + 0.35f * pulse) * s), Offset(0f, horizon), Offset(size.width, horizon), 3f)
}

private fun DrawScope.sakura(t: Float, a: Color, b: Color, s: Float, density: Float) {
    drawCircle(Brush.radialGradient(listOf(b.copy(alpha = 0.18f * s), Color.Transparent), Offset(size.width, 0f), size.width), size.width, Offset(size.width, 0f))
    for (i in 0 until (34 * density).toInt()) {
        val speed = 0.025f + hash(i, 5) * 0.045f
        val y = (hash(i, 2) + t * speed).mod(1.1f) * size.height - size.height * 0.05f
        val x = hash(i, 1) * size.width + sin(t * 0.8f + i) * 40f
        val w = 14f + hash(i, 3) * 20f
        rotate((t * 40f * (hash(i, 4) - 0.5f) + i * 47f) % 360f, Offset(x, y)) {
            drawOval(a.copy(alpha = (0.25f + hash(i, 6) * 0.35f) * s), Offset(x - w / 2, y - w / 4), Size(w, w / 2))
        }
    }
}

private fun DrawScope.forest(path: Path, t: Float, a: Color, b: Color, s: Float, density: Float) {
    for (layer in 0..2) {
        path.reset()
        path.moveTo(0f, size.height)
        val base = size.height * (0.74f + layer * 0.08f)
        for (i in 0..20) {
            val x = size.width * i / 20f
            path.lineTo(x, base + sin(i * 0.9f + layer * 2.3f) * 40f + sin(t * 0.3f + i) * 4f)
        }
        path.lineTo(size.width, size.height)
        path.close()
        drawPath(path, a.copy(alpha = (0.07f + layer * 0.04f) * s))
    }
    for (i in 0 until (36 * density).toInt()) {
        val x = (hash(i, 1) + sin(t * (0.1f + hash(i, 4) * 0.2f) + i) * 0.07f) * size.width
        val y = (hash(i, 2) + cos(t * (0.12f + hash(i, 5) * 0.2f) + i) * 0.05f) * size.height
        val glow = max(0f, sin(t * (0.8f + hash(i, 3)) + i * 3))
        drawCircle(b.copy(alpha = 0.16f * glow * s), 16f, Offset(x, y))
        drawCircle(b.copy(alpha = 0.85f * glow * s), 3f, Offset(x, y))
    }
}

private fun DrawScope.sunset(path: Path, t: Float, a: Color, b: Color, s: Float) {
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, b.copy(alpha = 0.22f * s), a.copy(alpha = 0.34f * s))))
    val sun = Offset(size.width * 0.68f, size.height * (0.7f + 0.03f * sin(t * 0.2f)))
    val radius = size.width * 0.26f
    drawCircle(Brush.radialGradient(listOf(a.copy(alpha = 0.35f * s), Color.Transparent), sun, radius * 2.4f), radius * 2.4f, sun)
    drawCircle(Brush.verticalGradient(listOf(a.copy(alpha = 0.75f * s), b.copy(alpha = 0.55f * s)), sun.y - radius, sun.y + radius), radius, sun)
    for (cloud in 0..4) {
        val w = size.width * (0.3f + hash(cloud, 2) * 0.3f)
        val x = ((hash(cloud, 1) + t * (0.008f + cloud * 0.003f)) % 1.4f - 0.3f) * size.width
        drawRoundRect(b.copy(alpha = 0.16f * s), Offset(x, size.height * (0.2f + cloud * 0.09f)), Size(w, 18f + cloud * 4f), androidx.compose.ui.geometry.CornerRadius(30f, 30f))
    }
    path.reset()
    path.moveTo(0f, size.height)
    for (i in 0..20) path.lineTo(size.width * i / 20f, size.height * 0.86f + sin(i * 0.55f) * 45f)
    path.lineTo(size.width, size.height)
    path.close()
    drawPath(path, Color.Black.copy(alpha = 0.28f * s))
}

private fun DrawScope.glass(t: Float, a: Color, b: Color, s: Float) {
    val colors = listOf(a, b, lerp(a, b, 0.5f), Color(0xFF6EE7D8), a)
    colors.forEachIndexed { i, color ->
        val center = Offset(
            size.width * (0.5f + 0.45f * sin(t * (0.11f + i * 0.023f) + i * 1.9f)),
            size.height * (0.5f + 0.45f * cos(t * (0.09f + i * 0.017f) + i * 2.6f)),
        )
        val radius = size.width * (0.35f + 0.07f * i)
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.34f * s), Color.Transparent), center, radius), radius, center)
        drawCircle(Color.White.copy(alpha = 0.06f), radius * 0.45f, center, style = Stroke(2f))
    }
}

/** A panel in the theme's own style. */
@Composable
fun Panel(modifier: Modifier = Modifier, shape: Shape = LocalLook.current.theme.shape, content: @Composable ColumnScope.() -> Unit) {
    val theme = LocalLook.current.theme
    val surface = MaterialTheme.colorScheme.surface
    val edge = when (theme.backdrop) {
        Backdrop.CYBER -> Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.secondary))
        Backdrop.GLASS -> Brush.linearGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.05f)))
        else -> Brush.linearGradient(listOf(MaterialTheme.colorScheme.outline.copy(alpha = 0.18f), Color.Transparent))
    }
    Column(modifier.clip(shape).background(surface.copy(alpha = theme.surfaceAlpha)).border(BorderStroke(1.dp, edge), shape), content = content)
}

/** The main action button, with each theme's shape and gradient. */
@Composable
fun ActionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val theme = LocalLook.current.theme
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = theme.shape,
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
        contentPadding = PaddingValues(0.dp),
        modifier = modifier.heightIn(min = 48.dp),
    ) {
        val fill = if (enabled) Brush.horizontalGradient(listOf(colors.primary, lerp(colors.primary, colors.secondary, 0.55f)))
        else Brush.horizontalGradient(listOf(colors.surfaceVariant, colors.surfaceVariant))
        Box(Modifier.background(fill).padding(horizontal = 26.dp, vertical = 14.dp), contentAlignment = Alignment.Center) {
            Text(text, color = if (enabled) colors.onPrimary else colors.onSurfaceVariant)
        }
    }
}

/** Loading spinner that matches the theme. */
@Composable
fun Loader(modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val a = MaterialTheme.colorScheme.primary
    val b = MaterialTheme.colorScheme.secondary
    val clock = rememberClock(look.animate)
    Canvas(modifier.size(56.dp)) {
        val t = clock.floatValue
        val r = size.minDimension / 2
        when (look.theme.backdrop) {
            Backdrop.CYBER -> for (i in 0..3) {
                val alpha = 0.25f + 0.75f * max(0f, sin(t * 6f - i * 0.9f))
                drawRect(if (i % 2 == 0) a.copy(alpha = alpha) else b.copy(alpha = alpha), Offset(i * size.width / 4 + 3, size.height / 3), Size(size.width / 4 - 6, size.height / 3))
            }
            Backdrop.OCEAN, Backdrop.FOREST -> for (i in 0..2) {
                val f = (t * 0.7f + i / 3f) % 1f
                drawCircle(if (i == 1) b else a, r * f, center, alpha = 1f - f, style = Stroke(5f))
            }
            Backdrop.SAKURA -> rotate(t * 90f) {
                for (i in 0..4) rotate(i * 72f) { drawOval(a.copy(alpha = 0.85f), Offset(center.x - r * 0.22f, center.y - r), Size(r * 0.44f, r * 0.8f)) }
            }
            else -> {
                rotate(t * 220f) { drawArc(a, 0f, 200f, false, style = Stroke(6f, cap = StrokeCap.Round)) }
                rotate(-t * 160f) { drawArc(b, 0f, 130f, false, Offset(r * 0.3f, r * 0.3f), Size(r * 1.4f, r * 1.4f), style = Stroke(5f, cap = StrokeCap.Round)) }
            }
        }
    }
}

/** How one screen replaces another; each theme moves differently. */
fun screenTransition(theme: GalleryTheme, motion: Int): ContentTransform {
    if (motion == 0) return fadeIn(tween(0)) togetherWith fadeOut(tween(0))
    val soft = spring<Float>(dampingRatio = 0.8f, stiffness = 380f)
    return when (theme.backdrop) {
        Backdrop.AURORA, Backdrop.GLASS -> (fadeIn(tween(260)) + scaleIn(soft, initialScale = 0.93f)) togetherWith fadeOut(tween(160))
        Backdrop.OBSIDIAN -> fadeIn(tween(220)) togetherWith fadeOut(tween(220))
        Backdrop.OCEAN -> (slideInVertically(tween(330, easing = FastOutSlowInEasing)) { it / 7 } + fadeIn(tween(280))) togetherWith fadeOut(tween(180))
        Backdrop.CYBER -> (slideInHorizontally(tween(180, easing = LinearOutSlowInEasing)) { it / 4 } + fadeIn(tween(120))) togetherWith
            (slideOutHorizontally(tween(160)) { -it / 5 } + fadeOut(tween(120)))
        Backdrop.SAKURA -> (scaleIn(spring(dampingRatio = 0.6f, stiffness = 300f), initialScale = 0.88f) + fadeIn(tween(240))) togetherWith fadeOut(tween(180))
        Backdrop.FOREST -> (expandVertically(tween(300)) + fadeIn(tween(300))) togetherWith fadeOut(tween(200))
        Backdrop.SUNSET -> (slideInVertically(tween(380)) { -it / 10 } + fadeIn(tween(380))) togetherWith
            (slideOutVertically(tween(240)) { it / 10 } + fadeOut(tween(200)))
    }
}

enum class Glyph { PHOTOS, ALBUMS, VIDEOS, FAVORITES, MORE, SEARCH, VAULT, SETTINGS, FILES, HOME }

/** Navigation icons come in the theme's own style. */
fun icon(glyph: Glyph, set: IconSet): ImageVector {
    val (rounded, outlined, sharp, filled) = when (glyph) {
        Glyph.PHOTOS -> listOf(Icons.Rounded.Photo, Icons.Outlined.Photo, Icons.Sharp.Photo, Icons.Filled.Photo)
        Glyph.ALBUMS -> listOf(Icons.Rounded.PhotoLibrary, Icons.Outlined.PhotoLibrary, Icons.Sharp.PhotoLibrary, Icons.Filled.PhotoLibrary)
        Glyph.VIDEOS -> listOf(Icons.Rounded.Movie, Icons.Outlined.Movie, Icons.Sharp.Movie, Icons.Filled.Movie)
        Glyph.FAVORITES -> listOf(Icons.Rounded.Favorite, Icons.Outlined.FavoriteBorder, Icons.Sharp.Favorite, Icons.Filled.Favorite)
        Glyph.MORE -> listOf(Icons.Rounded.GridView, Icons.Outlined.GridView, Icons.Sharp.GridView, Icons.Filled.GridView)
        Glyph.SEARCH -> listOf(Icons.Rounded.Search, Icons.Outlined.Search, Icons.Sharp.Search, Icons.Filled.Search)
        Glyph.VAULT -> listOf(Icons.Rounded.Lock, Icons.Outlined.Lock, Icons.Sharp.Lock, Icons.Filled.Lock)
        Glyph.SETTINGS -> listOf(Icons.Rounded.Settings, Icons.Outlined.Settings, Icons.Sharp.Settings, Icons.Filled.Settings)
        Glyph.FILES -> listOf(Icons.Rounded.Folder, Icons.Outlined.Folder, Icons.Sharp.Folder, Icons.Filled.Folder)
        Glyph.HOME -> listOf(Icons.Rounded.Home, Icons.Outlined.Home, Icons.Sharp.Home, Icons.Filled.Home)
    }
    return when (set) {
        IconSet.ROUNDED -> rounded
        IconSet.OUTLINED -> outlined
        IconSet.SHARP -> sharp
        IconSet.FILLED -> filled
    }
}
