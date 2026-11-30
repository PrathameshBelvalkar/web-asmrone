package app.echo.designsystem.component.echo

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.echo.designsystem.icon.EchoIcons
import app.echo.designsystem.preview.EchoPreviews
import app.echo.designsystem.preview.EchoThemesPreview
import app.echo.designsystem.theme.ReducedMotionScheme
import app.echo.designsystem.tokens.EchoSpacing
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.tan

/*
 * The player's moving icons. At rest each one is its Material Symbol; DS · Motion gives the springs (fast spatial, "shape
 * morph (play/pause)"), so with animations off they just change.
 */

/** play_arrow ↔ pause: the triangle splits into two bars as it turns a quarter. Stops and turns back if pressed again. */
@Composable
fun PlayPauseIcon(playing: Boolean, contentDescription: String?, modifier: Modifier = Modifier) {
    val progress by animateFloatAsState(if (playing) 1f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "playPause")
    val color = LocalContentColor.current
    val path = remember { Path() }
    val described = if (contentDescription == null) Modifier else Modifier.semantics {
        this.contentDescription = contentDescription
        role = Role.Image
    }
    Canvas(modifier.then(described)) {
        path.rewind()
        path.playPause(progress.coerceIn(0f, 1f))
        scale(size.minDimension / GRID, pivot = Offset.Zero) {
            // The spring's overshoot shows in the turn; the shape itself stops at its glyph.
            rotate(progress * 90f, pivot = Offset(GRID / 2, GRID / 2)) { drawPath(path, color) }
        }
    }
}

/** The Material Symbols grid. */
private const val GRID = 960f

/** A corner of a half of the icon, with its rounding, as play (0) and as pause (1). */
private class Corner(val playX: Float, val playY: Float, val playR: Float, val pauseX: Float, val pauseY: Float)

/**
 * The upper half, clockwise; the lower is its mirror. As play: half of play_arrow's rounded triangle, its tip cut in two
 * at the middle. As pause: one bar, lying on its side (the icon is turned by then).
 */
private val UpperHalf = listOf(
    Corner(320f, 480f, 0f, 200f, 400f),
    Corner(320f, 200f, 40f, 200f, 240f),
    Corner(726f, 458f, 40f, 760f, 240f),
    Corner(726f, 480f, 0f, 760f, 400f),
)
private const val BAR_RADIUS = 80f

private fun Path.playPause(t: Float) {
    val corners = UpperHalf.map { Offset(lerp(it.playX, it.pauseX, t), lerp(it.playY, it.pauseY, t)) }
    val radii = UpperHalf.map { lerp(it.playR, BAR_RADIUS, t) }
    roundedPolygon(corners, radii)
    // Reversed, so both wind the same way and the edge they share as play leaves no seam.
    roundedPolygon(corners.map { Offset(it.x, GRID - it.y) }.reversed(), radii.reversed())
}

private fun Path.roundedPolygon(corners: List<Offset>, radii: List<Float>) {
    corners.forEachIndexed { i, corner ->
        val before = corners[(i + corners.size - 1) % corners.size] - corner
        val after = corners[(i + 1) % corners.size] - corner
        val lengthIn = hypot(before.x, before.y)
        val lengthOut = hypot(after.x, after.y)
        val toBefore = before / lengthIn
        val toAfter = after / lengthOut
        // How far the outline turns here; a cubic with these handles follows the arc.
        val turn = PI.toFloat() - acos((toBefore.x * toAfter.x + toBefore.y * toAfter.y).coerceIn(-1f, 1f))
        val tangent = radii[i] * tan(turn / 2)
        val handle = tangent - radii[i] * tan(turn / 4) * 4 / 3
        val start = corner + toBefore * tangent
        val end = corner + toAfter * tangent
        val c1 = corner + toBefore * handle
        val c2 = corner + toAfter * handle
        if (i == 0) moveTo(start.x, start.y) else lineTo(start.x, start.y)
        cubicTo(c1.x, c1.y, c2.x, c2.y, end.x, end.y)
    }
    close()
}

/** Runs an icon's motion on a tap: [play] it, and give [nudge] the same state. */
@Stable
class IconMotion internal constructor() {
    internal var plays by mutableIntStateOf(0)
    fun play() {
        plays++
    }
}

@Composable
fun rememberIconMotion(): IconMotion = remember { IconMotion() }

/** skip_next / skip_previous: a push the way it skips ([direction] 1 or −1), and back with a bounce. */
@Composable
fun Modifier.nudge(motion: IconMotion, direction: Int): Modifier {
    val shift = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val out = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val still = MaterialTheme.motionScheme === ReducedMotionScheme
    LaunchedEffect(motion.plays) {
        if (motion.plays == 0 || still) return@LaunchedEffect
        shift.animateTo(NUDGE, out)
        shift.animateTo(0f, spec)
    }
    return graphicsLayer { translationX = shift.value * direction * size.width }
}

/** repeat: half a turn (it looks the same upside down) each time [on] changes. */
@Composable
fun Modifier.spinOnChange(on: Boolean): Modifier {
    val turn = remember { Animatable(0f) }
    // The turn is long, so the slower spring: the fast one blurs it.
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    OnChange(on) {
        turn.snapTo(0f)
        turn.animateTo(if (on) 180f else -180f, spec)
    }
    return graphicsLayer { rotationZ = turn.value }
}

/** shuffle: squeezes and springs open each time [on] changes. */
@Composable
fun Modifier.squeezeOnChange(on: Boolean): Modifier {
    val stretch = remember { Animatable(1f) }
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val still = MaterialTheme.motionScheme === ReducedMotionScheme
    OnChange(on) {
        if (still) return@OnChange
        stretch.snapTo(SQUEEZE)
        stretch.animateTo(1f, spec)
    }
    return graphicsLayer {
        scaleX = stretch.value
        scaleY = stretch.value
    }
}

/** Not for the value it starts with. */
@Composable
private fun OnChange(value: Boolean, block: suspend () -> Unit) {
    var seen by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (seen != value) {
            seen = value
            block()
        }
    }
}

private const val NUDGE = 0.22f
private const val SQUEEZE = 0.6f

/** Whether audio is playing now; the app's shell provides it, so track lists know when their bars should move. */
val LocalAudioPlaying = compositionLocalOf { false }

/**
 * graphic_eq as the playing track's mark: its five bars rise and fall while [moving], and settle into the symbol when
 * paused.
 */
@Composable
fun NowPlayingIcon(modifier: Modifier = Modifier, moving: Boolean = LocalAudioPlaying.current) {
    val animate = moving && MaterialTheme.motionScheme !== ReducedMotionScheme
    // 0 is the symbol, 1 the moving bars: starting and stopping glide between them.
    val amount by animateFloatAsState(
        if (animate) 1f else 0f,
        if (MaterialTheme.motionScheme === ReducedMotionScheme) snap() else MaterialTheme.motionScheme.defaultEffectsSpec(), label = "amount",
    )
    if (!animate && amount == 0f) {
        Icon(painterResource(EchoIcons.GraphicEq), contentDescription = null, modifier = modifier)
        return
    }
    val transition = rememberInfiniteTransition(label = "nowPlaying")
    val waves = EqBars.map { bar ->
        transition.animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(bar.millis, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "bar",
        )
    }
    val color = LocalContentColor.current
    Canvas(modifier) {
        val unit = size.minDimension / GRID
        EqBars.forEachIndexed { i, bar ->
            val wave = waves[i].value.let { if (bar.falling) 1 - it else it }
            val height = lerp(bar.rest, lerp(EQ_MIN, bar.peak, wave), amount)
            drawRoundRect(
                color,
                topLeft = Offset((bar.x - EQ_WIDTH / 2) * unit, (GRID - height) / 2 * unit),
                size = Size(EQ_WIDTH * unit, height * unit),
                cornerRadius = CornerRadius(EQ_WIDTH / 2 * unit),
            )
        }
    }
}

/** A bar of graphic_eq: its middle, its height in the symbol, the highest it goes, and the time a rise takes. */
private class EqBar(val x: Float, val rest: Float, val peak: Float, val millis: Int, val falling: Boolean)

// Different times, so the pattern does not visibly repeat.
private val EqBars = listOf(
    EqBar(160f, 160f, 400f, 430, false),
    EqBar(320f, 480f, 620f, 370, true),
    EqBar(480f, 800f, 800f, 490, false),
    EqBar(640f, 480f, 620f, 340, true),
    EqBar(800f, 160f, 400f, 460, false),
)
private const val EQ_WIDTH = 80f
private const val EQ_MIN = 160f

private val PreviewIcon: Dp = 48.dp

@EchoPreviews
@Composable
private fun PlayerIconsPreview() = EchoThemesPreview {
    Row(Modifier.padding(horizontal = EchoSpacing.screenMargin)) {
        // Drawn and from the symbol: the two must match.
        PlayPauseIcon(false, null, Modifier.size(PreviewIcon))
        Icon(painterResource(EchoIcons.PlayArrowFilled), null, Modifier.size(PreviewIcon))
        PlayPauseIcon(true, null, Modifier.size(PreviewIcon))
        Icon(painterResource(EchoIcons.PauseFilled), null, Modifier.size(PreviewIcon))
        NowPlayingIcon(Modifier.size(PreviewIcon), moving = false)
    }
}
