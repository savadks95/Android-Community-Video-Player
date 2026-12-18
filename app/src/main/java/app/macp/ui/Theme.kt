package app.macp.ui

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Stable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.macp.R
import app.macp.data.Settings

/**
 * One full dark colour set. Two exist ([AppTheme]); [Cinema] shows whichever is picked, so every call site stays
 * `Cinema.X`. Derived shades ([Accent], [Focus]) are computed once per palette.
 */
class Palette(
    /** The room / page background. */
    val Stage: Color,
    /** Raised panels, idle chips. */
    val Panel: Color,
    /** Tiles' empty frames, focused fields. */
    val PanelHigh: Color,
    /** Hairlines and tracks. */
    val Line: Color,
    /** The brand fill: progress, switches, the selected tab, the main button. Text on it is [OnAccent]. */
    val AccentFill: Color,
    /** The brand colour for text and icons on the dark background. */
    val AccentText: Color,
    /** Ink: text and icons on an [AccentFill] surface (kept above 4.5:1). */
    val OnAccent: Color,
    val Danger: Color,
    val Text: Color,
    val TextDim: Color,
    /** Warm hero backdrop behind artwork. */
    val AccentWarm: Brush,
    /** Bottom scrim so titles stay readable over any thumbnail. */
    val Scrim: Brush,
    /** Bottom sheets. Kept solid even when [Panel] is see-through. */
    val Sheet: Color = Panel,
    /** Dialogs and menus. Kept solid even when [PanelHigh] is see-through. */
    val Dialog: Color = PanelHigh,
    /**
     * Set only on a glass theme: the colour of the lit backdrop ([hazeBackdrop]) that pages draw instead of a flat
     * [Stage], and that Now Playing swaps for the cover's tint ([artTint]).
     */
    val Backdrop: Color? = null,
) {
    val glass: Boolean get() = Backdrop != null
    /** Panels are see-through white: no tonal elevation, and the floating dock frosts the page under it. */
    val seeThrough: Boolean get() = Panel.alpha < 1f
    val Accent: Brush = SolidColor(AccentFill)
    /** Ring around the focused or pressed item. */
    val Focus: Color = AccentFill
}

/**
 * "Ambient cinema": a screening room. Velvet-violet dark (a video app is watched with the lights low), one warm
 * projector amber for whatever acts or is selected, and the video's own picture as the room's light (see
 * [AmbientGlow]).
 */
private val cinemaPalette = Palette(
    Stage = Color(0xFF14111D),
    Panel = Color(0xFF1D1929),
    PanelHigh = Color(0xFF282339),
    Line = Color(0xFF3A3450),
    AccentFill = Color(0xFFF4B740),
    AccentText = Color(0xFFFFD27A),
    OnAccent = Color(0xFF1B1405),
    Danger = Color(0xFFFF6B6B),
    Text = Color(0xFFF3EFF8),
    TextDim = Color(0xFFA69FBA),
    AccentWarm = Brush.linearGradient(listOf(Color(0xFF4A3466), Color(0xFF2A2140))),
    Scrim = Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xD90A0810)),
)

/**
 * "Box office": ink black with one confident coral, after the seats.movie booking app. Flat near-black, a salmon-red
 * brand accent for buttons and the selected tab, and a cool grey for secondary text. Coral carries near-black ink
 * (about 5.5:1) rather than white, which fails on small labels.
 */
private val seatsPalette = Palette(
    Stage = Color(0xFF0A0A0B),
    Panel = Color(0xFF17171A),
    PanelHigh = Color(0xFF232327),
    Line = Color(0xFF2E2E34),
    AccentFill = Color(0xFFFB5C48),
    AccentText = Color(0xFFFF7A6B),
    OnAccent = Color(0xFF2A0D06),
    Danger = Color(0xFFFF5A4D),
    Text = Color(0xFFF4F4F5),
    TextDim = Color(0xFF9A9AA2),
    AccentWarm = Brush.linearGradient(listOf(Color(0xFF3A1712), Color(0xFF160A08))),
    Scrim = Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xE6050506)),
)

/**
 * "Haze": frosted layers over a cool night sky. Surfaces are white at low alpha over a lit slate backdrop (in Now
 * Playing, the cover's own colour), edges are 1 px light lines rather than shadows, and the accent is plain soft
 * white. Sheets and dialogs stay solid so their text is crisp. Values are our own (see wiki/log.md, 2026-12-18).
 */
private val hazePalette = Palette(
    Stage = Color(0xFF1B212B),
    Panel = Color(0x14FFFFFF), // ~8% white: cards, idle chips
    PanelHigh = Color(0x2BFFFFFF), // ~17% white: selected rows, empty tiles, focused fields
    Line = Color(0x1FFFFFFF), // ~12% white hairlines
    AccentFill = Color(0xFFF1F5F9),
    AccentText = Color(0xFFE4EEF6),
    OnAccent = Color(0xFF111821),
    Danger = Color(0xFFFF7A70),
    Text = Color(0xFFF6F8FB),
    TextDim = Color(0xFFA7B2BF),
    AccentWarm = Brush.linearGradient(listOf(Color(0x1FFFFFFF), Color(0x08FFFFFF))),
    Scrim = Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xE00D1117)),
    Sheet = Color(0xF61A2029),
    Dialog = Color(0xFA1F2630),
    Backdrop = Color(0xFF283140),
)

/**
 * "Eclipse": true black for OLED screens (black pixels are off), with Haze's see-through white surfaces and a plain
 * white accent, but no lit backdrop: pages stay pure black. Values are our own (see wiki/log.md, 2026-12-18).
 */
private val eclipsePalette = Palette(
    Stage = Color(0xFF000000),
    Panel = Color(0x17FFFFFF), // ~9% white
    PanelHigh = Color(0x29FFFFFF), // ~16% white
    Line = Color(0x24FFFFFF), // ~14% white hairlines
    AccentFill = Color(0xFFF4F4F6),
    AccentText = Color(0xFFEDEDF0),
    OnAccent = Color(0xFF0A0A0C),
    Danger = Color(0xFFFF6E66),
    Text = Color(0xFFF7F7F8),
    TextDim = Color(0xFF9C9CA4),
    AccentWarm = Brush.linearGradient(listOf(Color(0x1AFFFFFF), Color(0x05FFFFFF))),
    Scrim = Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color(0xF0000000)),
    Sheet = Color(0xFF0E0E10),
    Dialog = Color(0xFF151518),
)

/** The themes the user can pick ([Settings.theme] stores the ordinal: append new ones, never reorder). */
enum class AppTheme(val label: String, internal val palette: Palette) {
    CINEMA("Cinema", cinemaPalette),
    SEATS("Box office", seatsPalette),
    HAZE("Haze", hazePalette),
    ECLIPSE("Eclipse", eclipsePalette),
}

/** The live colour set. Backed by [theme] state so swapping it recomposes the whole app. Every field stays `Cinema.X`. */
object Cinema {
    var theme by mutableStateOf(AppTheme.CINEMA)
        private set

    /** Swap the whole app's colours (caller persists via [Settings.theme]). */
    fun switch(t: AppTheme) { theme = t }

    /** Load the saved choice. Call once after `Settings.init`, before the first `CinemaTheme`. */
    fun loadSaved() { theme = AppTheme.entries.getOrElse(Settings.theme) { AppTheme.CINEMA } }

    private val p get() = theme.palette
    val Stage get() = p.Stage
    val Panel get() = p.Panel
    val PanelHigh get() = p.PanelHigh
    val Line get() = p.Line
    val AccentFill get() = p.AccentFill
    val AccentText get() = p.AccentText
    val OnAccent get() = p.OnAccent
    val Danger get() = p.Danger
    val Text get() = p.Text
    val TextDim get() = p.TextDim
    val Focus get() = p.Focus
    val Accent get() = p.Accent
    val AccentWarm get() = p.AccentWarm
    val Scrim get() = p.Scrim
    val Sheet get() = p.Sheet
    val Dialog get() = p.Dialog
}

/** A page's background: flat [Cinema.Stage], or on a glass theme its lit [hazeBackdrop]. */
fun Modifier.stage(): Modifier = Cinema.theme.palette.Backdrop?.let { tint -> hazeBackdrop { tint } } ?: background(Cinema.Stage)

/**
 * The glass backdrop, painted in the draw phase so an animating [tint] never recomposes: a vertical fall from the
 * tint to near-black, with a faint white glow up in the top-left like light through frosted glass. [alpha] < 1
 * lets a blurred wallpaper behind the window show through.
 */
fun Modifier.hazeBackdrop(alpha: Float = 1f, tint: () -> Color): Modifier = drawBehind {
    val c = tint()
    drawRect(Brush.verticalGradient(0f to c, 0.42f to c.dim(0.56f), 1f to c.dim(0.13f)), alpha = alpha)
    drawRect(
        Brush.radialGradient(
            listOf(Color.White.copy(alpha = 0.085f), Color.Transparent),
            center = Offset(size.width * 0.2f, size.height * 0.05f), radius = size.maxDimension * 0.72f,
        ),
        alpha = alpha,
    )
}

private fun Color.dim(f: Float) = Color(red * f, green * f, blue * f, alpha)

/** A page recorded into a [layer] as it draws, so a floating bar can show it blurred behind itself ([PillNavBar]). */
@Stable
class PageLayer internal constructor(internal val layer: GraphicsLayer) {
    /** Where the page sits in the window. Plain field: it's only read while drawing. */
    internal var origin = Offset.Zero
}

@Composable
fun rememberPageLayer(): PageLayer {
    val layer = rememberGraphicsLayer()
    return remember(layer) { PageLayer(layer) }
}

/** With see-through panels, draws this page into [page] too (one display list, reused by the bar's blur). */
fun Modifier.recordPage(page: PageLayer): Modifier = if (!Cinema.theme.palette.seeThrough) this else
    onGloballyPositioned { page.origin = it.positionInWindow() }
        .drawWithContent {
            page.layer.record { this@drawWithContent.drawContent() }
            drawLayer(page.layer)
        }

/**
 * Backdrop colour for a cover, from its pixels (a tiny downscale is plenty): the average colour's hue, its
 * saturation lifted a little but capped, and a fixed dark brightness, so white text reads on every cover.
 */
fun artTint(pixels: IntArray): Color {
    if (pixels.isEmpty()) return hazePalette.Backdrop!!
    var r = 0L; var g = 0L; var b = 0L
    for (p in pixels) { r += p shr 16 and 0xFF; g += p shr 8 and 0xFF; b += p and 0xFF }
    val n = 255f * pixels.size
    val (rf, gf, bf) = Triple(r / n, g / n, b / n)
    val max = maxOf(rf, gf, bf)
    val d = max - minOf(rf, gf, bf)
    val hue = when {
        d == 0f -> 0f
        max == rf -> 60f * ((gf - bf) / d).mod(6f)
        max == gf -> 60f * ((bf - rf) / d + 2f)
        else -> 60f * ((rf - gf) / d + 4f)
    }
    val sat = if (max == 0f) 0f else d / max
    return Color.hsv(hue, (sat * 1.25f).coerceAtMost(0.46f), 0.36f)
}

private fun schemeFor(p: Palette) = darkColorScheme(
    primary = p.AccentFill,
    onPrimary = p.OnAccent,
    secondary = p.AccentText,
    onSecondary = Color.Black,
    tertiary = p.Danger,
    background = p.Stage,
    onBackground = p.Text,
    surface = p.Stage,
    onSurface = p.Text,
    surfaceVariant = p.PanelHigh,
    onSurfaceVariant = p.TextDim,
    surfaceContainerLowest = p.Stage,
    surfaceContainerLow = p.Sheet,
    surfaceContainer = p.Sheet,
    surfaceContainerHigh = p.Dialog,
    surfaceContainerHighest = p.Dialog,
    outline = p.Line,
    outlineVariant = p.Line,
    error = p.Danger,
    // See-through themes get their depth from hairlines, not tonal elevation (a white tint would wash out the panels).
    surfaceTint = if (p.seeThrough) Color.Transparent else p.AccentFill,
)

/** Montserrat (OFL): a wide geometric sans that holds up as heavy title-card type and as small labels. */
val Montserrat = FontFamily(
    Font(R.font.montserrat_regular, FontWeight.Normal),
    Font(R.font.montserrat_medium, FontWeight.Medium),
    Font(R.font.montserrat_semibold, FontWeight.SemiBold),
    Font(R.font.montserrat_bold, FontWeight.Bold),
    Font(R.font.montserrat_extrabold, FontWeight.ExtraBold),
)

private val base = Typography()
private fun TextStyle.m(weight: FontWeight, spacing: Float = 0f) = copy(fontFamily = Montserrat, fontWeight = weight, letterSpacing = spacing.sp)
private val typography = Typography(
    displayLarge = base.displayLarge.m(FontWeight.Bold, -1f),
    displayMedium = base.displayMedium.m(FontWeight.Bold, -0.8f),
    displaySmall = base.displaySmall.m(FontWeight.Bold, -0.6f),
    // Screen titles and the hero's video title are the loudest type: heavy and tight, like a film's title card.
    headlineLarge = base.headlineLarge.m(FontWeight.ExtraBold, -0.9f),
    headlineMedium = base.headlineMedium.m(FontWeight.ExtraBold, -0.6f),
    headlineSmall = base.headlineSmall.m(FontWeight.Bold, -0.3f),
    titleLarge = base.titleLarge.m(FontWeight.Bold, -0.2f),
    // Section titles ("Continue watching", a channel's name).
    titleMedium = base.titleMedium.m(FontWeight.Bold, -0.1f),
    titleSmall = base.titleSmall.m(FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.m(FontWeight.Normal),
    bodyMedium = base.bodyMedium.m(FontWeight.Normal),
    bodySmall = base.bodySmall.m(FontWeight.Medium),
    labelLarge = base.labelLarge.m(FontWeight.Bold, 0.2f),
    labelMedium = base.labelMedium.m(FontWeight.Bold, 0.3f),
    labelSmall = base.labelSmall.m(FontWeight.Bold, 0.4f),
)

/** Small sentence-case labels: stat names, "See all", tab captions, eyebrows. */
val CaptionStyle = TextStyle(fontFamily = Montserrat, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, letterSpacing = 0.1.sp)

/** Soft corners that grow with the surface: chips < tiles < cards < sheets. Buttons, tabs and the nav are pills. */
private val shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun CinemaTheme(content: @Composable () -> Unit) {
    val palette = Cinema.theme.palette
    val colors = remember(palette) { schemeFor(palette) }
    MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes) {
        // No root Surface in this app, so set the default text/icon colour here.
        CompositionLocalProvider(LocalContentColor provides Cinema.Text, content = content)
    }
}

/**
 * Edge-to-edge with light status/navigation bar icons. The app is always dark, but the default
 * ("auto") follows the phone's theme and draws dark icons on a light-themed phone (e.g. MIUI).
 */
fun ComponentActivity.enableCinemaEdgeToEdge() = enableEdgeToEdge(
    statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
)
