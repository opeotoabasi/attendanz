package dev.attendanz.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The dial goes once round the hour. */
const val DIAL_MOST = 60

/** How long a session stays open unless the rep turns the dial. */
const val DEFAULT_MINUTES = 5

/** Where a touch at [p] points on a dial with its middle at [c]: 0 to 60 minutes, from the top, clockwise. */
fun minutesAt(p: Offset, c: Offset): Float {
    val turn = atan2(p.x - c.x, c.y - p.y) / (2 * PI.toFloat())
    return (if (turn < 0) turn + 1 else turn) * DIAL_MOST
}

/**
 * Turning from [from] to [to] minutes the short way round, added to [value]. Held between 1 and
 * 60, so dragging past the top stops there instead of jumping from an hour to a minute.
 */
fun turned(value: Float, from: Float, to: Float): Float {
    var step = to - from
    if (step > DIAL_MOST / 2) step -= DIAL_MOST
    if (step < -DIAL_MOST / 2) step += DIAL_MOST
    return (value + step).coerceIn(1f, DIAL_MOST.toFloat())
}

/**
 * The session timer: a dial the rep turns with a finger. The knob follows the finger exactly,
 * the phone ticks at every minute, the number rolls up or down, and letting go settles the knob
 * on the minute with a small spring.
 */
@Composable
fun TimerDial(minutes: Int, onMinutes: (Int) -> Unit, modifier: Modifier = Modifier, detail: String? = null) {
    val c = App.colors
    val reduced = LocalReducedMotion.current
    val haptics = LocalHapticFeedback.current
    val change by rememberUpdatedState(onMinutes)
    val current by rememberUpdatedState(minutes)
    var held by remember { mutableStateOf(false) }
    var finger by remember { mutableFloatStateOf(minutes.toFloat()) }
    var letGo by remember { mutableStateOf(false) }
    val settled = remember { Animatable(minutes.toFloat()) }
    LaunchedEffect(minutes, held, letGo) {
        if (held) return@LaunchedEffect
        // The spring starts where the finger let go, not where the knob last rested.
        if (letGo) settled.snapTo(finger)
        letGo = false
        if (reduced) settled.snapTo(minutes.toFloat()) else settled.animateTo(minutes.toFloat(), spring(dampingRatio = 0.62f, stiffness = 260f))
    }
    val knob by animateFloatAsState(if (held) 1.25f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "knob")

    Box(
        modifier
            .size(252.dp)
            .semantics {
                contentDescription = "Keep it open for"
                progressBarRangeInfo = ProgressBarRangeInfo(minutes.toFloat(), 1f..DIAL_MOST.toFloat(), DIAL_MOST - 2)
                setProgress { change(it.roundToInt().coerceIn(1, DIAL_MOST)); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val middle = Offset(size.width / 2f, size.height / 2f)
                    // Only the ring turns the dial; the middle still scrolls the page.
                    if ((down.position - middle).getDistance() < size.width * 0.30f) return@awaitEachGesture
                    down.consume()
                    var at = minutesAt(down.position, middle)
                    finger = settled.value
                    held = true
                    letGo = true
                    var told = current
                    // Touching the ring away from the knob brings the knob there.
                    fun move(to: Float) {
                        finger = to
                        val whole = to.roundToInt().coerceIn(1, DIAL_MOST)
                        if (whole != told) {
                            told = whole
                            haptics.performHapticFeedback(if (whole % 5 == 0) HapticFeedbackType.SegmentTick else HapticFeedbackType.SegmentFrequentTick)
                            change(whole)
                        }
                    }
                    move(at.coerceIn(1f, DIAL_MOST.toFloat()))
                    while (true) {
                        val e = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!e.pressed) {
                            e.consume()
                            break
                        }
                        if (e.positionChanged()) {
                            val to = minutesAt(e.position, middle)
                            move(turned(finger, at, to))
                            at = to
                            e.consume()
                        }
                    }
                    held = false
                }
            }
            .drawBehind {
                val value = if (held || letGo) finger else settled.value
                val band = 22.dp.toPx()
                val r = size.minDimension / 2 - band / 2 - 4.dp.toPx()
                val corner = Offset(center.x - r, center.y - r)
                val box = Size(2 * r, 2 * r)
                drawCircle(c.sunken, r, style = Stroke(band))
                // The minute marks inside the ring light up as it fills.
                for (m in 0 until DIAL_MOST) {
                    val a = (m / DIAL_MOST.toFloat() * 360f - 90f) / 180f * PI.toFloat()
                    val big = m % 5 == 0
                    val outer = r - band / 2 - 8.dp.toPx()
                    val inner = outer - (if (big) 10.dp else 5.dp).toPx()
                    val dir = Offset(cos(a), sin(a))
                    drawLine(
                        if (m <= value) c.signal else c.ink.copy(alpha = if (big) 0.35f else 0.16f),
                        center + dir * inner, center + dir * outer, (if (big) 2.5.dp else 1.5.dp).toPx(), StrokeCap.Round,
                    )
                }
                val sweep = value / DIAL_MOST * 360f
                drawArc(c.signal, -90f, sweep, false, corner, box, style = Stroke(band, cap = StrokeCap.Round))
                val a = (sweep - 90f) / 180f * PI.toFloat()
                val at = center + Offset(cos(a), sin(a)) * r
                val size = 15.dp.toPx() * knob
                drawCircle(c.ink.copy(alpha = 0.18f), size + 2.dp.toPx(), at + Offset(0f, 2.dp.toPx()))
                drawCircle(androidx.compose.ui.graphics.Color.White, size, at)
                drawCircle(c.signal, size * 0.34f, at)
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            RollingNumber(minutes)
            Text(if (minutes == 1) "minute" else "minutes", style = MaterialTheme.typography.titleSmall, color = c.inkSoft)
            if (detail != null) Mono(detail)
        }
    }
}

/** A number whose digits roll: up when it grows, down when it shrinks, and only those that change. */
@Composable
fun RollingNumber(value: Int) {
    val reduced = LocalReducedMotion.current
    var last by remember { mutableIntStateOf(value) }
    val up = value >= last
    LaunchedEffect(value) { last = value }
    Row {
        val text = value.toString()
        text.forEachIndexed { i, digit ->
            androidx.compose.runtime.key(text.length - i) {
                AnimatedContent(
                    digit,
                    transitionSpec = {
                        if (reduced) {
                            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        } else {
                            val way = if (up) 1 else -1
                            (slideInVertically(tween(180)) { it * way / 2 } + fadeIn(tween(160)) togetherWith
                                slideOutVertically(tween(180)) { -it * way / 2 } + fadeOut(tween(110))).using(SizeTransform(clip = false))
                        }
                    },
                    label = "digit",
                ) { d -> Text(d.toString(), style = MaterialTheme.typography.displayMedium.copy(fontSize = 64.sp, lineHeight = 64.sp)) }
            }
        }
    }
}
