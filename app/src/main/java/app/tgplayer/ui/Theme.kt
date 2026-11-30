package app.tgplayer.ui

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tgplayer.R
import app.tgplayer.data.Settings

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
) {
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

/** The themes the user can pick ([Settings.theme] stores the ordinal). */
enum class AppTheme(val label: String, internal val palette: Palette) {
    CINEMA("Cinema", cinemaPalette),
    SEATS("Box office", seatsPalette),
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
    surfaceContainerLow = p.Panel,
    surfaceContainer = p.Panel,
    surfaceContainerHigh = p.PanelHigh,
    surfaceContainerHighest = p.PanelHigh,
    outline = p.Line,
    outlineVariant = p.Line,
    error = p.Danger,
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
