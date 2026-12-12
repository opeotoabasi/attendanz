package dev.attendanz.app.ui

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawWithCache
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** A place on the radar: [angle] in degrees clockwise from the right, [reach] 0 (centre) to 1 (edge). */
data class RadarSpot(val angle: Float, val reach: Float) {
    fun offset(radius: Float): Offset {
        val a = angle / 180f * PI.toFloat()
        return Offset(cos(a) * reach * radius, sin(a) * reach * radius)
    }
}

/**
 * Where something called [id] shows on the radar. Always the same place for the same id, and
 * neighbours in a list land far apart. It is only a place to draw: phones cannot tell direction.
 */
fun spotFor(id: String, nearest: Float = 0.5f, farthest: Float = 0.85f): RadarSpot {
    val h = id.hashCode().toLong() and 0xffffffffL
    val mixed = (h * 2654435761L) and 0xffffffffL
    return RadarSpot(angle = (mixed % 360).toFloat(), reach = nearest + (farthest - nearest) * ((mixed / 360) % 100) / 100f)
}

/**
 * Three rings and, while [sweeping], a beam going round every 2.6 s. [content] is placed from
 * the centre. With animations off the beam is left out and the rings stay.
 */
@Composable
fun Radar(
    sweeping: Boolean,
    @DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    coreSize: Dp = 60.dp,
    /** Time left, 1 to 0: an orange edge that runs down. Null for none. */
    left: (() -> Float)? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val c = App.colors
    val moving = sweeping && !LocalReducedMotion.current
    val angle = if (moving) {
        rememberInfiniteTransition(label = "radar").animateFloat(
            0f, 360f, infiniteRepeatable(tween(2600, easing = LinearEasing)), label = "sweep",
        )
    } else {
        remember { mutableFloatStateOf(-45f) }
    }
    // Each part is its own layer, drawn once. Only the beam moves, and it moves by turning its
    // finished picture, which costs the phone almost nothing a frame.
    Box(modifier, contentAlignment = Alignment.Center) {
        if (sweeping) Beam(c.signal, 0.38f, Modifier.matchParentSize().graphicsLayer { rotationZ = angle.value })
        if (left != null) {
            Box(
                Modifier.matchParentSize().graphicsLayer {}.drawBehind {
                    val edge = 4.dp.toPx()
                    val d = size.minDimension - edge
                    drawArc(c.signal, -90f, 360f * left().coerceIn(0f, 1f), false, Offset((size.width - d) / 2, (size.height - d) / 2), Size(d, d), style = Stroke(edge, cap = StrokeCap.Round))
                },
            )
        }
        Rings(c.ink, 0.44f, 0.72f, Modifier.matchParentSize())
        Box(Modifier.size(coreSize).clip(CircleShape).background(c.ink), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(coreSize * 0.45f), tint = c.page)
        }
        content()
    }
}

/** The radar's three rings; [inner] and [middle] are parts of its radius. Drawn once. */
@Composable
internal fun Rings(color: Color, inner: Float, middle: Float, modifier: Modifier) = Box(
    modifier.graphicsLayer {}.drawWithCache {
        val r = size.minDimension / 2
        val line = Stroke(1.dp.toPx())
        val dashes = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 6.dp.toPx())))
        onDrawBehind {
            drawCircle(color, r * inner, style = line)
            drawCircle(color.copy(alpha = 0.22f), r * middle, style = line)
            drawCircle(color.copy(alpha = 0.32f), r - line.width, style = dashes)
        }
    },
)

/** The beam, its bright edge pointing right. [modifier] turns it. */
@Composable
internal fun Beam(color: Color, strength: Float, modifier: Modifier) = Box(
    modifier.drawWithCache {
        val r = size.minDimension / 2
        val middle = Offset(size.width / 2, size.height / 2)
        val faint = color.copy(alpha = 0f)
        val brush = Brush.sweepGradient(0f to faint, 0.80f to faint, 1f to color.copy(alpha = strength), center = middle)
        onDrawBehind {
            drawArc(brush, startAngle = 288f, sweepAngle = 72f, useCenter = true, topLeft = Offset(middle.x - r, middle.y - r), size = Size(2 * r, 2 * r))
        }
    },
)

/** A class the phone can hear: an orange dot with its course code, springing in. */
@Composable
fun BoxScope.RadarFind(label: String, spot: RadarSpot, radius: Dp) {
    val reduced = LocalReducedMotion.current
    val pop = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 260f)) }
    val c = App.colors
    Box(
        Modifier
            .align(Alignment.Center)
            .offset { spot.offset(radius.toPx()).let { IntOffset(it.x.roundToInt(), it.y.roundToInt()) } }
            .graphicsLayer { scaleX = pop.value; scaleY = pop.value },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(30.dp).drawBehind {
                drawCircle(c.signal, style = Stroke(1.5.dp.toPx()))
                drawCircle(c.signal, size.minDimension * 0.25f)
            },
        )
        Box(Modifier.offset(y = (-34).dp).clip(MaterialTheme.shapes.small).background(c.ink).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Mono(label, color = c.page)
        }
    }
}

/** The first name to show in an arrival's circle: "Adébáyọ̀ Ọlá" is "Adébáyọ̀", no name is "?". */
fun firstName(name: String?): String = name?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotEmpty() } ?: "?"

/** One student on their way from the radar to the count. */
data class Flight(val id: String, val name: String, val toReview: Boolean)

/** How far a flight has got: [pop] 0 to 1 as the circle appears, [fly] 0 to 1 on its way to the count. */
data class FlightProgress(val pop: Float, val fly: Float)

private val BubbleSize = 76.dp

/**
 * The circle of one arrival, drawn at a moment of its flight: it swells up at [start] with a
 * ring going out from it, then curves to [target], shrinking into the number.
 */
@Composable
fun ArrivalBubble(flight: Flight, start: Offset, target: Offset, progress: () -> FlightProgress) {
    val c = App.colors
    val color = if (flight.toReview) c.review else c.signal
    Box(
        Modifier
            .size(BubbleSize)
            .graphicsLayer {
                val p = progress()
                val at = curve(start, target, p.fly)
                translationX = at.x - size.width / 2
                translationY = at.y - size.height / 2
                val scale = p.pop * (1f - 0.78f * p.fly)
                scaleX = scale
                scaleY = scale
                alpha = if (p.fly > 0.85f) (1f - p.fly) / 0.15f else 1f
            }
            .drawBehind {
                val p = progress()
                if (p.fly == 0f && p.pop < 1f) drawCircle(color.copy(alpha = 0.6f * (1f - p.pop)), size.minDimension * (0.5f + 0.5f * p.pop), style = Stroke(2.dp.toPx()))
                drawCircle(color)
            },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides c.onSignal, LocalTextStyle provides MaterialTheme.typography.titleSmall) {
            ButtonLabel(flight.name, Modifier.padding(horizontal = 5.dp), smallest = 9)
        }
    }
}

/** A point on the way from [a] to [b], bowing to the side so the circle swings in. */
fun curve(a: Offset, b: Offset, t: Float): Offset {
    val middle = Offset((a.x + b.x) / 2 + (a.y - b.y) * 0.28f, (a.y + b.y) / 2)
    val u = 1 - t
    return a * (u * u) + middle * (2 * u * t) + b * (t * t)
}

/** It leaves slowly and arrives fast, as if pulled in. */
private val PullEasing = CubicBezierEasing(0.5f, 0f, 0.75f, 0.2f)

/** Runs one [flight]: pops up, waits long enough to be read, flies, then says it has landed. */
@Composable
private fun FlyingArrival(flight: Flight, order: Int, start: Offset, target: Offset, onLanded: (Flight) -> Unit) {
    val pop = remember { Animatable(0f) }
    val fly = remember { Animatable(0f) }
    val landed by rememberUpdatedState(onLanded)
    LaunchedEffect(flight.id) {
        delay(order * 220L)
        pop.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = 320f))
        delay(750)
        fly.animateTo(1f, tween(620, easing = PullEasing))
        landed(flight)
    }
    ArrivalBubble(flight, start, target) { FlightProgress(pop.value, fly.value) }
}

/**
 * Everyone in [queue] on their way to the count, at most [AT_ONCE] on screen. [centre] and
 * [radius] place the radar, [target] the middle of the number, all in this layer's pixels.
 */
@Composable
fun ArrivalFlights(queue: List<Flight>, centre: Offset, radius: Float, target: Offset, onLanded: (Flight) -> Unit) {
    if (centre == Offset.Unspecified || target == Offset.Unspecified) return
    queue.take(AT_ONCE).forEachIndexed { i, f ->
        androidx.compose.runtime.key(f.id) {
            // Where it started in line is kept, so moving up the line does not restart it.
            val order = remember { i }
            val start = centre + spotFor(f.id, nearest = 0.45f, farthest = 0.75f).offset(radius)
            FlyingArrival(f, order, start, target, onLanded)
        }
    }
}

private const val AT_ONCE = 5

/** More than this waiting and the rest are counted straight away: a full hall must not lag behind. */
const val MOST_WAITING = 15
