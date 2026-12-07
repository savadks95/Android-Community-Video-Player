package app.tgplayer.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.tgplayer.data.Unlock
import app.tgplayer.data.Unlocks
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

enum class Season { WINTER, SPRING, SUMMER, AUTUMN }

/** Northern-hemisphere meteorological seasons (the user is in India): Dec–Feb winter, Mar–May spring, Jun–Aug summer, Sep–Nov autumn. */
internal fun seasonOf(month: Int): Season = when (month) {
    12, 1, 2 -> Season.WINTER
    3, 4, 5 -> Season.SPRING
    6, 7, 8 -> Season.SUMMER
    9, 10, 11 -> Season.AUTUMN
    else -> throw IllegalArgumentException("month $month is not 1–12")
}

/** Top edges of cards and bars on screen (root coordinates) that particles can settle on. Main thread only. */
private class Ledges { val tops = HashMap<Any, Rect>() }

/** Non-null only inside a running [SeasonalBox], so [ledge] costs nothing while the effects are off. */
private val LocalLedges = staticCompositionLocalOf<Ledges?> { null }

/** Marks this element's top edge as a ledge seasonal particles settle on, and slide off when it scrolls. */
fun Modifier.ledge(): Modifier = composed {
    val ledges = LocalLedges.current
    if (ledges == null) Modifier else {
        val key = remember { Any() }
        DisposableEffect(ledges) { onDispose { ledges.tops.remove(key) } }
        Modifier.onGloballyPositioned { c ->
            val shown = c.boundsInRoot()
            // Only a visible top edge holds anything: a card whose top has scrolled under the list's edge sheds.
            if (shown.height > 0f && abs(shown.top - c.positionInRoot().y) < 1f) ledges.tops[key] = shown
            else ledges.tops.remove(key)
        }
    }
}

/** "Remove animations" (Accessibility) or animator scale 0 (Developer options) turns the effects off. */
private fun motionAllowed(context: Context) =
    android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

/**
 * A [Box] that, once the seasonal extra is redeemed and switched on ([Unlocks]), draws the season around its content:
 * reindeer behind it, falling bits in front that settle on [ledge]s and scatter from taps and drags. Decorative only:
 * no semantics, never consumes a touch. The frame loop runs only while this is composed and the app is started, so a
 * backgrounded app or the player (another activity) costs nothing. Otherwise it's a plain Box.
 */
@Composable
fun SeasonalBox(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val context = LocalContext.current
    val unlocked by Unlocks.unlocked.collectAsState()
    val toggles by Unlocks.toggles.collectAsState()
    val resumes by AppEvents.resumed.collectAsState() // re-check the system animation setting on return
    val on = remember(unlocked, toggles, resumes) { Unlocks.active(Unlock.SEASONS) && motionAllowed(context) }
    val density = LocalDensity.current.density
    val ledges = remember { Ledges() }
    val area = remember { Area() }
    val scene = remember(on, density) { if (on) Scene(seasonOf(Calendar.getInstance().get(Calendar.MONTH) + 1), density, area) else null }
    var frame by remember { mutableLongStateOf(0L) } // read only while drawing: redraws without recomposing
    if (scene != null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(scene) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var last = 0L
                while (true) withFrameNanos { now ->
                    if (last != 0L) scene.step(((now - last) / 1e9f).coerceAtMost(0.05f), ledges.tops)
                    last = now
                    frame = now
                }
            }
        }
    }
    Box(
        modifier
            .onGloballyPositioned { area.origin = it.positionInRoot(); area.w = it.size.width.toFloat(); area.h = it.size.height.toFloat() }
            .then(
                if (scene == null) Modifier else Modifier.pointerInput(scene) {
                    // Initial pass and nothing consumed: the screen underneath gets every tap and scroll unchanged.
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach {
                            scene.poke(it.position, it.position - it.previousPosition, it.changedToDown())
                        }
                    }
                },
            ),
    ) {
        if (scene != null) Canvas(Modifier.matchParentSize()) { frame; scene.drawBehind(this) }
        CompositionLocalProvider(LocalLedges provides scene?.let { ledges }) { content() }
        if (scene != null) Canvas(Modifier.matchParentSize()) { frame; scene.drawFront(this) }
    }
}

/** How a season's bits look and move; speeds and sizes in dp. */
private class Look(
    val count: Int, val fall: ClosedFloatingPointRange<Float>, val size: ClosedFloatingPointRange<Float>,
    val sway: Float, val spin: Float, val stick: Float, val colors: List<Color>,
)

private fun lookFor(season: Season) = when (season) {
    Season.WINTER -> Look(70, 38f..75f, 1.4f..3.2f, 14f, 0f, 0.7f, listOf(Color.White))
    Season.SPRING -> Look(24, 24f..44f, 4f..6.5f, 26f, 120f, 0.5f, listOf(Color(0xFFF8BBD0), Color(0xFFF48FB1), Color(0xFFFFE4EE)))
    Season.SUMMER -> Look(16, 0f..0f, 1.8f..2.8f, 10f, 0f, 0.3f, listOf(Color(0xFFE8F57A), Color(0xFFFFE08A)))
    Season.AUTUMN -> Look(18, 34f..58f, 6f..9.5f, 34f, 90f, 0.5f, listOf(Color(0xFFE07A2E), Color(0xFFC2452D), Color(0xFFD9A441), Color(0xFF9A6332)))
}

/** Where the layer sits (root coordinates) and its size; kept outside [Scene] so a scene made later still knows. */
private class Area { var origin = Offset.Zero; var w = 0f; var h = 0f }

/** One falling (or resting) bit. Positions are in the layer's own pixels. */
private class Bit {
    var x = 0f; var y = 0f; var vx = 0f; var vy = 0f
    var size = 0f; var fall = 0f; var angle = 0f; var spin = 0f; var phase = 0f; var color = Color.White
    var sticky = false
    var on: Any? = null // the ledge it rests on
    var restX = 0f; var lastTop = 0f; var life = 0f
}

private class Deer(var x: Float, val y: Float, val dir: Int, val speed: Float, var stride: Float)

/** The simulation: bounded bit count per season, a reindeer herd now and then in winter. */
private class Scene(val season: Season, val dp: Float, private val area: Area) {
    private val look = lookFor(season)
    private val rnd = Random(System.nanoTime())
    private val bits = Array(look.count) { Bit() }
    private val herd = ArrayList<Deer>()
    private val origin get() = area.origin
    private val w get() = area.w
    private val h get() = area.h
    private var seeded = false
    private var time = 0f
    private var nextHerd = 4f + rnd.nextFloat() * 4f // the first pass comes soon after unlocking
    private val fireflies = season == Season.SUMMER

    private fun r(range: ClosedFloatingPointRange<Float>) = range.start + rnd.nextFloat() * (range.endInclusive - range.start)

    private fun spawn(b: Bit, anywhere: Boolean) {
        b.on = null
        b.x = rnd.nextFloat() * w
        b.y = if (anywhere || fireflies) rnd.nextFloat() * h else -rnd.nextFloat() * 40f * dp
        b.size = r(look.size) * dp
        b.fall = r(look.fall) * dp
        b.vx = 0f; b.vy = b.fall
        b.angle = rnd.nextFloat() * 360f
        b.spin = (rnd.nextFloat() - 0.5f) * 2f * look.spin
        b.phase = rnd.nextFloat() * 2f * PI.toFloat()
        b.color = look.colors[rnd.nextInt(look.colors.size)]
        b.sticky = rnd.nextFloat() < look.stick
    }

    /** A tap bursts nearby bits outward (and knocks resting ones off); a drag sweeps them along. */
    fun poke(at: Offset, drag: Offset, down: Boolean) {
        val radius = (if (down) 80f else 56f) * dp
        for (b in bits) {
            val dx = b.x - at.x
            val dy = b.y - at.y
            val d = sqrt(dx * dx + dy * dy)
            if (d > radius) continue
            val push = (1f - d / radius) * (if (down) 260f else 90f) * dp
            b.on = null
            b.vx += dx / (d + 1f) * push + drag.x * 6f
            b.vy += dy / (d + 1f) * push + drag.y * 6f
        }
    }

    fun step(dt: Float, ledges: Map<Any, Rect>) {
        if (w == 0f) return
        if (!seeded) { bits.forEach { spawn(it, anywhere = true) }; seeded = true }
        time += dt
        for (b in bits) if (b.on != null) rest(b, dt, ledges) else fly(b, dt, ledges)
        if (season == Season.WINTER) stepHerd(dt)
    }

    private fun rest(b: Bit, dt: Float, ledges: Map<Any, Rect>) {
        val r = b.on?.let { ledges[it] }
        if (r == null) { b.on = null; return } // its card scrolled away: fall from where it was
        val top = r.top - origin.y
        val moved = top - b.lastTop
        b.lastTop = top
        if (abs(moved) > 900f * dp * dt) { // a fling throws it off with the card's speed
            b.on = null
            b.vy = (moved / dt).coerceIn(-400f * dp, 400f * dp) * 0.4f
            b.vx = (rnd.nextFloat() - 0.5f) * 120f * dp
            return
        }
        // A slow scroll makes it slide toward the nearer end of the ledge, then drop off.
        if (abs(moved) > 0.5f) b.restX += (if (b.restX < r.width / 2) -1 else 1) * abs(moved) * 0.8f
        b.x = r.left - origin.x + b.restX
        b.y = top - b.size
        b.life -= dt
        if (b.restX < 0f || b.restX > r.width) { b.on = null; b.vy = 0f }
        else if (b.life <= 0f) spawn(b, anywhere = false) // melted / blown away
    }

    private fun fly(b: Bit, dt: Float, ledges: Map<Any, Rect>) {
        val prevBottom = b.y + b.size
        val ease = (dt * 2f).coerceAtMost(1f)
        if (fireflies) { // wander, no gravity
            b.vx += (rnd.nextFloat() - 0.5f) * 160f * dp * dt
            b.vy += (rnd.nextFloat() - 0.5f) * 160f * dp * dt
            b.vx -= b.vx * ease * 0.6f
            b.vy -= b.vy * ease * 0.6f
        } else {
            b.vy += (b.fall - b.vy) * ease
            b.vx -= b.vx * ease
        }
        b.x += (b.vx + sin(time * 1.3f + b.phase) * look.sway * dp) * dt
        b.y += b.vy * dt
        b.angle += b.spin * dt
        if (b.sticky && b.vy > 0f) for ((key, r) in ledges) {
            val top = r.top - origin.y
            val left = r.left - origin.x
            if (prevBottom <= top && b.y + b.size >= top && b.x >= left && b.x <= left + r.width) {
                b.on = key; b.restX = b.x - left; b.lastTop = top; b.y = top - b.size
                b.life = 4f + rnd.nextFloat() * 6f
                break
            }
        }
        val m = 40f * dp
        if (b.y > h + m || b.x < -m || b.x > w + m || (fireflies && b.y < -m)) spawn(b, anywhere = false)
    }

    private fun stepHerd(dt: Float) {
        if (herd.isEmpty() && time >= nextHerd) {
            val dir = if (rnd.nextBoolean()) 1 else -1
            val y = h * (0.25f + rnd.nextFloat() * 0.4f)
            val speed = (70f + rnd.nextFloat() * 30f) * dp
            repeat(1 + rnd.nextInt(3)) { i ->
                val gap = (60f + i * 48f) * dp
                herd += Deer(if (dir > 0) -gap else w + gap, y + i * 6f * dp, dir, speed, rnd.nextFloat() * 6f)
            }
        }
        herd.forEach { it.x += it.dir * it.speed * dt; it.stride += dt * 9f }
        if (herd.isNotEmpty() && herd.all { if (it.dir > 0) it.x > w + 60f * dp else it.x < -60f * dp }) {
            herd.clear()
            nextHerd = time + 18f + rnd.nextFloat() * 22f
        }
    }

    fun drawBehind(scope: DrawScope) {
        val tint = Cinema.TextDim.copy(alpha = 0.45f)
        herd.forEach { scope.reindeer(it, tint) }
    }

    fun drawFront(scope: DrawScope) = with(scope) {
        for (b in bits) {
            val c = Offset(b.x, b.y)
            when (season) {
                Season.WINTER -> drawCircle(b.color.copy(alpha = 0.85f), b.size, c)
                Season.SUMMER -> {
                    val glow = 0.55f + 0.45f * sin(time * 2.4f + b.phase)
                    drawCircle(b.color.copy(alpha = 0.16f * glow), b.size * 4f, c)
                    drawCircle(b.color.copy(alpha = 0.25f + 0.65f * glow), b.size, c)
                }
                Season.SPRING -> rotate(b.angle, c) {
                    drawOval(b.color.copy(alpha = 0.9f), Offset(b.x - b.size, b.y - b.size * 0.55f), Size(b.size * 2f, b.size * 1.1f))
                }
                Season.AUTUMN -> rotate(b.angle, c) {
                    drawOval(b.color.copy(alpha = 0.92f), Offset(b.x - b.size, b.y - b.size * 0.45f), Size(b.size * 2f, b.size * 0.9f))
                    drawLine(Color.Black.copy(alpha = 0.25f), Offset(b.x - b.size, b.y), Offset(b.x + b.size, b.y), 0.8f * dp)
                }
            }
        }
    }

    /** A running reindeer silhouette, ~36 dp nose to tail, drawn in unit coordinates facing +x. */
    private fun DrawScope.reindeer(d: Deer, tint: Color) {
        val bob = sin(d.stride) * 1.5f
        translate(d.x, d.y + bob * dp) {
            scale(d.dir * dp, dp, pivot = Offset.Zero) {
                drawOval(tint, Offset(-14f, -6f), Size(28f, 12f))
                drawLine(tint, Offset(10f, -3f), Offset(16f, -12f), 4.5f, StrokeCap.Round)
                drawOval(tint, Offset(13f, -16f), Size(10f, 6f))
                drawCircle(tint, 2f, Offset(-14f, -4f))
                for ((from, to) in ANTLERS) drawLine(tint, from, to, 1.4f, StrokeCap.Round)
                // Gallop: the front pair swings opposite the back pair.
                for ((hip, shift) in LEGS) {
                    val swing = sin(d.stride + shift) * 5f
                    drawLine(tint, Offset(hip, 4f), Offset(hip + swing, 16f), 2.4f, StrokeCap.Round)
                }
            }
        }
    }
}

private val ANTLERS = listOf(
    Offset(16f, -15f) to Offset(14f, -25f), Offset(14f, -25f) to Offset(10f, -28f),
    Offset(14.5f, -21f) to Offset(19f, -25f), Offset(14.2f, -23f) to Offset(17f, -29f),
)
private val LEGS = listOf(9f to 0f, 6f to 0.6f, -8f to PI.toFloat(), -11f to PI.toFloat() + 0.6f)
