package dev.attendanz.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

/** The students the opening radar finds, in the order the beam passes them. */
private val Found = listOf(
    RadarSpot(-50f, 0.62f), RadarSpot(5f, 0.84f), RadarSpot(62f, 0.58f),
    RadarSpot(118f, 0.86f), RadarSpot(172f, 0.66f), RadarSpot(222f, 0.84f),
)

private const val BEAM_FROM = -90f

/** How far through its life the student at [i] is when the beam has made [turn] of a round (0 to 1). */
fun foundAt(turn: Float, i: Int): Float {
    val passed = (Found[i].angle - BEAM_FROM) / 360f * 0.80f
    return ((turn - passed) / 0.20f).coerceIn(0f, 1f)
}

private const val ROUND_MILLIS = 1900

/**
 * Shown while the app opens: a radar goes round once, and each student it passes pops up as an
 * orange circle that turns green and is ticked. It finishes its round, then [onDone]; if the app
 * is still loading it goes round again. With animations off it is only the name.
 */
@Composable
fun OpeningScreen(ready: Boolean, onDone: () -> Unit) {
    val isReady by rememberUpdatedState(ready)
    val done by rememberUpdatedState(onDone)
    val reduced = LocalReducedMotion.current
    val turn = remember { Animatable(0f) }
    val leave = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (!reduced) {
            do {
                turn.snapTo(0f)
                turn.animateTo(1f, tween(ROUND_MILLIS, easing = LinearEasing))
            } while (!isReady)
            leave.animateTo(1f, tween(260, easing = ExitEasing))
        } else {
            snapshotFlow { isReady }.first { it }
        }
        done()
    }
    OpeningView(turn = { turn.value }, leave = { leave.value })
}

@Composable
fun OpeningView(turn: () -> Float, leave: () -> Float) {
    val c = App.colors
    AppBackground {
        Column(
            Modifier.align(Alignment.Center).graphicsLayer {
                val l = leave()
                alpha = 1f - l
                scaleX = 1f + 0.12f * l
                scaleY = scaleX
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(280.dp).drawBehind {
                    val t = turn()
                    val r = size.minDimension / 2
                    val line = 1.dp.toPx()
                    drawCircle(c.ink, r * 0.40f, style = Stroke(line))
                    drawCircle(c.ink.copy(alpha = 0.22f), r * 0.70f, style = Stroke(line))
                    drawCircle(c.ink.copy(alpha = 0.32f), r - line, style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 6.dp.toPx()))))
                    // The beam is round by 80% of the time; the last student has the rest to be ticked.
                    val beam = (t / 0.80f).coerceAtMost(1f)
                    val fade = 1f - ((t - 0.80f) / 0.12f).coerceIn(0f, 1f)
                    rotate(BEAM_FROM + beam * 360f) {
                        drawArc(
                            Brush.sweepGradient(0f to c.signal.copy(alpha = 0f), 0.78f to c.signal.copy(alpha = 0f), 1f to c.signal.copy(alpha = 0.42f * fade), center = center),
                            startAngle = 280f, sweepAngle = 80f, useCenter = true,
                            topLeft = Offset(center.x - r, center.y - r), size = Size(2 * r, 2 * r),
                        )
                    }
                    drawCircle(c.ink, 26.dp.toPx())
                    // The logo's square, beating once a round.
                    val square = 13.dp.toPx() * (1f + 0.16f * kotlin.math.sin(t * Math.PI.toFloat()))
                    drawRect(c.signal, Offset(center.x - square / 2, center.y - square / 2), Size(square, square))
                    Found.forEachIndexed { i, spot -> student(center + spot.offset(r), foundAt(t, i), c.signal, c.present, c.page) }
                },
            )
            Spacer(Modifier.height(36.dp))
            Wordmark()
            Spacer(Modifier.height(4.dp))
            Mono("who's in the room", caps = true)
        }
    }
}

/** One student at [life] 0 to 1: pops up with a ring, turns green, is ticked. */
private fun DrawScope.student(at: Offset, life: Float, found: Color, ticked: Color, paper: Color) {
    if (life <= 0f) return
    val pop = (life / 0.35f).coerceAtMost(1f)
    // Overshoots to 1.15 and comes back, like a small spring.
    val scale = if (pop < 1f) pop * (1.15f + 0.3f * (1 - pop)) else 1f + 0.15f * (1f - ((life - 0.35f) / 0.15f).coerceIn(0f, 1f))
    val r = 15.dp.toPx()
    if (life < 0.6f) drawCircle(found.copy(alpha = 0.5f * (1f - life / 0.6f)), r * (1f + 1.4f * life / 0.6f), at, style = Stroke(2.dp.toPx()))
    val green = ((life - 0.4f) / 0.2f).coerceIn(0f, 1f)
    drawCircle(androidx.compose.ui.graphics.lerp(found, ticked, green), r * scale, at)
    if (green < 1f) {
        // A little person: head and shoulders.
        val c = paper.copy(alpha = 1f - green)
        drawCircle(c, r * 0.24f * scale, at + Offset(0f, -r * 0.26f * scale))
        drawArc(c, 180f, 180f, true, at + Offset(-r * 0.44f * scale, r * 0.10f * scale), Size(r * 0.88f * scale, r * 0.84f * scale))
    }
    val tick = ((life - 0.6f) / 0.4f).coerceIn(0f, 1f)
    if (tick > 0f) {
        val whole = Path().apply {
            moveTo(at.x - r * 0.42f, at.y + r * 0.02f)
            lineTo(at.x - r * 0.10f, at.y + r * 0.34f)
            lineTo(at.x + r * 0.44f, at.y - r * 0.30f)
        }
        val measure = PathMeasure().apply { setPath(whole, false) }
        val part = Path()
        measure.getSegment(0f, measure.length * tick, part, true)
        drawPath(part, paper, style = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round))
    }
}
