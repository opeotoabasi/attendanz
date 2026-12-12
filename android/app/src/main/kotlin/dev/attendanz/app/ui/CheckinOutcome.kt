package dev.attendanz.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.hypot

private val Paper = Color(0xFFF0EFEA)
private val Ink = Color(0xFF15151A)

/** The whole screen's colour for each result; always dark enough for paper-white words. */
private fun ground(kind: OutcomeKind): Color = when (kind) {
    OutcomeKind.ACCEPTED -> Color(0xFF1D6B45)
    OutcomeKind.REVIEW -> Color(0xFF7A5200)
    OutcomeKind.SAVED -> Ink
    OutcomeKind.REFUSED -> Color(0xFF8E1034)
}

fun outcomeTitle(kind: OutcomeKind): String = when (kind) {
    OutcomeKind.ACCEPTED -> "You're in."
    OutcomeKind.REVIEW -> "Recorded."
    OutcomeKind.SAVED -> "Saved on your phone."
    OutcomeKind.REFUSED -> "Not recorded."
}

private fun outcomeTag(kind: OutcomeKind): String = when (kind) {
    OutcomeKind.ACCEPTED -> "accepted"
    OutcomeKind.REVIEW -> "to be reviewed"
    OutcomeKind.SAVED -> "waiting to send"
    OutcomeKind.REFUSED -> "refused"
}

/** The sentence under the title, without repeating the title ("Recorded. …" under "Recorded"). */
fun outcomeBody(message: String): String = when {
    message == "Checked in." -> "You are marked present. Your class rep can see it now."
    message.startsWith("Recorded. ") -> message.removePrefix("Recorded. ")
    message.startsWith("Saved on this phone. ") -> message.removePrefix("Saved on this phone. ")
    message.startsWith("Not recorded: ") -> message.removePrefix("Not recorded: ").replaceFirstChar { it.uppercase() }
    else -> message
}

/**
 * The moment a check-in lands: the result's colour floods out over the screen from where the
 * radar was, the mark springs in and draws itself, then the words and the receipt rise. A
 * success buzzes once. With animations off it is simply there (the buzz stays).
 */
@Composable
fun ResultScreen(kind: OutcomeKind, message: String, receipt: Receipt?, matricNo: String?, name: String?, key: Any, onDone: () -> Unit) {
    val reduced = LocalReducedMotion.current
    val from = if (reduced) 1f else 0f
    val flood = remember(key) { Animatable(from) }
    val disc = remember(key) { Animatable(from) }
    val mark = remember(key) { Animatable(from) }
    val rise = remember(key) { Animatable(from) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(key) {
        if (kind == OutcomeKind.ACCEPTED) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        if (reduced) return@LaunchedEffect
        launch { flood.animateTo(1f, tween(480, easing = FastOutSlowInEasing)) }
        launch {
            kotlinx.coroutines.delay(220)
            disc.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 280f))
        }
        launch {
            kotlinx.coroutines.delay(420)
            mark.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        }
        kotlinx.coroutines.delay(380)
        rise.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 220f))
    }
    val color = ground(kind)
    LightStatusIcons()
    Box(
        Modifier.fillMaxSize().background(App.colors.page).drawBehind {
            drawCircle(color, hypot(size.width, size.height) * flood.value, Offset(size.width / 2, size.height * 0.35f))
        },
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 20.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Mono(
                    listOfNotNull(receipt?.let { millisClock(it.atMillis) }, outcomeTag(kind)).joinToString(" · "),
                    Modifier.padding(top = 24.dp, bottom = 12.dp),
                    color = Paper.copy(alpha = 0.85f),
                    caps = true,
                )
                DrawnMark(kind, color, disc = { disc.value }, stroke = { mark.value })
                Column(
                    Modifier.graphicsLayer {
                        alpha = rise.value.coerceIn(0f, 1f)
                        translationY = (1f - rise.value) * 48.dp.toPx()
                    },
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(outcomeTitle(kind), style = MaterialTheme.typography.displaySmall.copy(fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-1.6).sp), color = Paper)
                    Text(outcomeBody(message), style = MaterialTheme.typography.bodyLarge, color = Paper.copy(alpha = 0.88f))
                    if (receipt != null && kind != OutcomeKind.REFUSED) ReceiptCard(receipt, matricNo, name)
                    Spacer(Modifier.height(16.dp))
                }
            }
            Surface(onClick = onDone, shape = ButtonShape, color = Paper, contentColor = Ink, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                Box(Modifier.padding(vertical = 18.dp), contentAlignment = Alignment.Center) { Text("Done", style = MaterialTheme.typography.labelLarge) }
            }
        }
    }
}

/** The mark on its paper disc, drawn stroke by stroke: a tick, a clock hand, an arrow or a cross. */
@Composable
private fun DrawnMark(kind: OutcomeKind, color: Color, disc: () -> Float, stroke: () -> Float) {
    // Each stroke of the mark, as points; drawn one after another.
    val strokes: List<List<Pair<Float, Float>>> = when (kind) {
        OutcomeKind.ACCEPTED -> listOf(listOf(0.33f to 0.51f, 0.45f to 0.63f, 0.67f to 0.40f))
        OutcomeKind.REVIEW -> listOf(listOf(0.5f to 0.30f, 0.5f to 0.52f, 0.65f to 0.61f))
        OutcomeKind.SAVED -> listOf(listOf(0.5f to 0.68f, 0.5f to 0.33f), listOf(0.37f to 0.46f, 0.5f to 0.32f, 0.63f to 0.46f))
        OutcomeKind.REFUSED -> listOf(listOf(0.37f to 0.37f, 0.63f to 0.63f), listOf(0.63f to 0.37f, 0.37f to 0.63f))
    }
    Canvas(Modifier.size(92.dp).graphicsLayer { scaleX = disc(); scaleY = disc() }) {
        drawCircle(Paper)
        val w = size.width
        strokes.forEachIndexed { i, points ->
            val share = 1f / strokes.size
            val progress = ((stroke() - i * share) / share).coerceIn(0f, 1f)
            if (progress <= 0f) return@forEachIndexed
            val path = Path().apply {
                moveTo(w * points[0].first, w * points[0].second)
                points.drop(1).forEach { (x, y) -> lineTo(w * x, w * y) }
            }
            val measure = PathMeasure().apply { setPath(path, false) }
            val part = Path()
            measure.getSegment(0f, measure.length * progress, part, true)
            drawPath(part, color, style = Stroke(w * 0.07f, cap = StrokeCap.Round))
        }
    }
}

/** What was recorded, like a paper slip with a tear line. The number is the server's own. */
@Composable
private fun ReceiptCard(r: Receipt, matricNo: String?, name: String?) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = Paper, contentColor = Ink) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Fact("Course", r.label.substringBefore(" · "), Modifier.weight(1f), big = true)
                Fact("Time", millisClock(r.atMillis), Modifier.weight(1f), big = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Fact("Heard by", r.signals.replaceFirstChar { it.uppercase() }, Modifier.weight(1f))
                Fact("Signed with", if (r.fingerprint) "Fingerprint" else "This phone", Modifier.weight(1f))
            }
            Canvas(Modifier.fillMaxWidth().height(2.dp)) {
                drawLine(Ink.copy(alpha = 0.25f), Offset(0f, 1f), Offset(size.width, 1f), 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 4.dp.toPx())))
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Mono("Receipt", color = Ink.copy(alpha = 0.65f), caps = true, size = 12.sp)
                    Mono(r.reference ?: "comes once sent", color = Ink, size = 16.sp)
                }
                Column(horizontalAlignment = Alignment.End) {
                    matricNo?.let { Mono(it, color = Ink.copy(alpha = 0.65f)) }
                    name?.let { Mono(it, color = Ink.copy(alpha = 0.65f)) }
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String, modifier: Modifier, big: Boolean = false) {
    Column(modifier) {
        Mono(label, color = Ink.copy(alpha = 0.65f), caps = true, size = 12.sp)
        Text(value, style = if (big) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall)
    }
}
