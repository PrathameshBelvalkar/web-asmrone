package app.echo.android.feature.shared.theater

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import app.echo.android.R
import app.echo.android.feature.jav.clock
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** A swipe across the whole width moves this far (shorter videos: their whole length). */
private const val SWIPE_SPAN_MS = 120_000L

/** A swipe up this share of the height takes brightness or volume from nothing to full. */
private const val LEVEL_SPAN = 0.75f

/** How long the double-tap badge stays after the last tap. */
private const val SKIP_BADGE_MS = 700L

/** What a gesture shows while it runs. */
internal sealed interface GestureFeedback {
    /** A horizontal swipe: where it will seek to, and how far that is from where it started. */
    data class Seek(val targetMs: Long, val deltaMs: Long) : GestureFeedback

    /** A vertical swipe: brightness (left half) or volume (right half), 0–1. */
    data class Level(val brightness: Boolean, val value: Float) : GestureFeedback
}

/** Double taps on one side in a row: which side, and how many seconds they add up to. */
internal data class SkipBadge(val forward: Boolean, val seconds: Int, val tick: Int, val at: Long)

internal fun now(): Long = android.os.SystemClock.uptimeMillis()

/** The badge is still up: another double tap on its side adds to it. */
internal fun feedbackFresh(badge: SkipBadge): Boolean = now() - badge.at < SKIP_BADGE_MS

/**
 * The theater's touch gestures, on the video under the controls (the controls' own buttons and bar take their
 * touches first):
 *
 * - tap: show or hide the controls ([onTap]);
 * - double tap on the left or right half: back or forward 10 s ([onDoubleTap]);
 * - swipe sideways anywhere: seek, shown as it goes ([onSeeking]), done on release ([onSeekDone]);
 * - swipe up or down on the left half: brightness; on the right half: volume ([onLevel], from [brightness] or
 *   [volume] as they are when the swipe starts). Without a getter (previews), that swipe does nothing.
 */
@Composable
internal fun Modifier.theaterGestures(
    seekable: Boolean,
    positionMs: () -> Long,
    durationMs: () -> Long,
    brightness: (() -> Float)?,
    volume: (() -> Float)?,
    onTap: () -> Unit,
    onDoubleTap: (forward: Boolean) -> Unit,
    onSeeking: (GestureFeedback.Seek) -> Unit,
    onSeekDone: (Long) -> Unit,
    onLevel: (GestureFeedback.Level) -> Unit,
    onEnd: () -> Unit,
): Modifier {
    val canSeek by rememberUpdatedState(seekable)
    val position by rememberUpdatedState(positionMs)
    val duration by rememberUpdatedState(durationMs)
    val getBrightness by rememberUpdatedState(brightness)
    val getVolume by rememberUpdatedState(volume)
    val tap by rememberUpdatedState(onTap)
    val doubleTap by rememberUpdatedState(onDoubleTap)
    val seeking by rememberUpdatedState(onSeeking)
    val seekDone by rememberUpdatedState(onSeekDone)
    val level by rememberUpdatedState(onLevel)
    val end by rememberUpdatedState(onEnd)
    return this
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = { tap() },
                onDoubleTap = { if (canSeek) doubleTap(it.x > size.width / 2) else tap() },
            )
        }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                var horizontal = false
                val first = awaitTouchSlopOrCancellation(down.id) { change, over ->
                    horizontal = abs(over.x) > abs(over.y)
                    change.consume()
                } ?: return@awaitEachGesture
                val leftHalf = down.position.x < size.width / 2
                var dx = first.position.x - down.position.x
                var dy = first.position.y - down.position.y
                if (horizontal) {
                    if (!canSeek) return@awaitEachGesture
                    val start = position()
                    val length = duration().coerceAtLeast(1)
                    val span = minOf(SWIPE_SPAN_MS, length)
                    fun target() = (start + (dx / size.width * span).toLong()).coerceIn(0, length)
                    seeking(GestureFeedback.Seek(target(), target() - start))
                    val finished = drag(first.id) { change ->
                        dx += change.positionChange().x
                        change.consume()
                        seeking(GestureFeedback.Seek(target(), target() - start))
                    }
                    if (finished) seekDone(target())
                } else {
                    val read = (if (leftHalf) getBrightness else getVolume) ?: return@awaitEachGesture
                    val start = read()
                    fun value() = (start - dy / (size.height * LEVEL_SPAN)).coerceIn(0f, 1f)
                    level(GestureFeedback.Level(leftHalf, value()))
                    drag(first.id) { change ->
                        dy += change.positionChange().y
                        change.consume()
                        level(GestureFeedback.Level(leftHalf, value()))
                    }
                }
                end()
            }
        }
}

/**
 * What the gestures show over the video: the seek target (with its frame when there's a preview player), the
 * brightness or volume level on its side, and the double-tap badge on its side.
 */
@Composable
@OptIn(UnstableApi::class)
internal fun BoxScope.GestureOverlays(feedback: GestureFeedback?, skip: SkipBadge?, durationMs: Long, previewPlayer: Player?) {
    when (feedback) {
        is GestureFeedback.Seek -> Column(
            Modifier.align(Alignment.Center).glass(RoundedCornerShape(16.dp)).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (previewPlayer != null) {
                val shape = RoundedCornerShape(8.dp)
                Box(Modifier.size(160.dp, 90.dp).clip(shape).background(Color.Black).border(1.dp, Color.White, shape)) {
                    ContentFrame(previewPlayer, Modifier.fillMaxSize(), surfaceType = SURFACE_TYPE_TEXTURE_VIEW)
                }
            }
            Text("${clock(feedback.targetMs)} / ${clock(durationMs)}", style = TimeStyle.copy(fontSize = 18.sp, fontWeight = FontWeight.Normal))
            val sign = if (feedback.deltaMs < 0) "−" else "+"
            Text(sign + clock(abs(feedback.deltaMs)), style = TimeStyle.copy(color = Color.White.copy(alpha = 0.85f)))
        }
        is GestureFeedback.Level -> LevelBar(
            feedback,
            Modifier.align(if (feedback.brightness) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 56.dp),
        )
        null -> Unit
    }
    var shown by remember { mutableStateOf<SkipBadge?>(null) }
    LaunchedEffect(skip) {
        shown = skip
        delay(SKIP_BADGE_MS)
        shown = null
    }
    val badge = shown ?: skip
    AnimatedVisibility(
        shown != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.fillMaxHeight().fillMaxWidth(0.5f).align(if (badge?.forward == true) Alignment.CenterEnd else Alignment.CenterStart),
    ) {
        if (badge != null) {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.size(80.dp).glass(CircleShape), contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(if (badge.forward) R.drawable.theater_forward_10 else R.drawable.theater_back_10),
                        null, Modifier.size(32.dp, 34.dp), tint = Color.Unspecified,
                    )
                }
                Text(
                    (if (badge.forward) "+" else "−") + pluralStringResource(R.plurals.theater_seconds, badge.seconds, badge.seconds),
                    color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

/** A tall glass pill that fills from the bottom, with the icon and the percentage under it. */
@Composable
private fun LevelBar(level: GestureFeedback.Level, modifier: Modifier) {
    Column(
        modifier.glass(RoundedCornerShape(28.dp)).padding(horizontal = 12.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("${(level.value * 100).roundToInt()}", color = Color.White, fontSize = 14.sp, style = TimeStyle)
        Box(Modifier.size(6.dp, 140.dp).clip(CircleShape).background(Color(0xFFD9D9D9).copy(alpha = 0.4f))) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(level.value).background(Color.White))
        }
        val icon = when {
            level.brightness -> R.drawable.theater_brightness
            level.value == 0f -> R.drawable.theater_volume_mute
            level.value < 0.5f -> R.drawable.theater_volume_low
            else -> R.drawable.theater_volume_high
        }
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = Color.Unspecified)
    }
}
