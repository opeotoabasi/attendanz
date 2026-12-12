package dev.attendanz.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.attendanz.app.R
import kotlinx.coroutines.launch

/** The status colours and words of each kind of result. */
@Composable
fun outcomeLook(kind: OutcomeKind): StatusLook = look(
    when (kind) {
        OutcomeKind.ACCEPTED -> Status.PRESENT
        OutcomeKind.REVIEW -> Status.REVIEW
        OutcomeKind.SAVED -> Status.WAITING
        OutcomeKind.REFUSED -> Status.REFUSED
    },
)

fun outcomeTitle(kind: OutcomeKind): String = when (kind) {
    OutcomeKind.ACCEPTED -> "You're checked in"
    OutcomeKind.REVIEW -> "Recorded"
    OutcomeKind.SAVED -> "Saved on this phone"
    OutcomeKind.REFUSED -> "Not recorded"
}

@DrawableRes
fun outcomeIcon(kind: OutcomeKind): Int = when (kind) {
    OutcomeKind.ACCEPTED -> R.drawable.ic_check
    OutcomeKind.REVIEW -> R.drawable.ic_clock
    OutcomeKind.SAVED -> R.drawable.ic_upload
    OutcomeKind.REFUSED -> R.drawable.ic_cross
}

/**
 * The moment a check-in lands, in place of the radar and the same size as it: the disc
 * springs in, one ring bursts out, and the mark draws itself over 320 ms: a tick (accepted),
 * a clock hand (waiting for a person), an arrow (waiting for the network) or a cross. Success
 * buzzes once. With animations off, everything simply appears (the buzz stays).
 */
@Composable
fun CheckinOutcome(kind: OutcomeKind, message: String, key: Any, onDone: () -> Unit) {
    val l = outcomeLook(kind)
    val glyph = App.colors.surface
    val reduced = LocalReducedMotion.current
    val disc = remember(key) { Animatable(if (reduced) 1f else 0f) }
    val stroke = remember(key) { Animatable(if (reduced) 1f else 0f) }
    val burst = remember(key) { Animatable(if (reduced) 1f else 0f) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(key) {
        if (kind == OutcomeKind.ACCEPTED) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        if (reduced) return@LaunchedEffect
        launch { burst.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
        disc.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 300f))
        stroke.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
    }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(220.dp)) {
                val c = Offset(size.width / 2, size.height / 2)
                val r = size.minDimension / 2
                // Two quiet rings that stay, and one that bursts out and fades.
                drawCircle(l.color.copy(alpha = 0.35f), r * 0.74f * disc.value, c, style = Stroke(1.5.dp.toPx()))
                drawCircle(l.color.copy(alpha = 0.22f), r * 0.92f * disc.value, c, style = Stroke(1.5.dp.toPx()))
                val p = burst.value
                if (p in 0.01f..0.99f) drawCircle(l.color.copy(alpha = 0.5f * (1 - p)), r * (0.55f + 0.45f * p), c, style = Stroke(3.dp.toPx()))
            }
            Canvas(Modifier.size(128.dp).scale(disc.value)) {
                drawCircle(l.color)
                val w = size.width
                // Each stroke of the mark, as points; drawn one after another.
                val strokes: List<List<Pair<Float, Float>>> = when (kind) {
                    OutcomeKind.ACCEPTED -> listOf(listOf(0.30f to 0.52f, 0.44f to 0.66f, 0.71f to 0.38f))
                    OutcomeKind.REVIEW -> listOf(listOf(0.5f to 0.28f, 0.5f to 0.52f, 0.66f to 0.62f))
                    OutcomeKind.SAVED -> listOf(listOf(0.5f to 0.70f, 0.5f to 0.32f), listOf(0.36f to 0.46f, 0.5f to 0.31f, 0.64f to 0.46f))
                    OutcomeKind.REFUSED -> listOf(listOf(0.36f to 0.36f, 0.64f to 0.64f), listOf(0.64f to 0.36f, 0.36f to 0.64f))
                }
                strokes.forEachIndexed { i, points ->
                    val share = 1f / strokes.size
                    val progress = ((stroke.value - i * share) / share).coerceIn(0f, 1f)
                    if (progress <= 0f) return@forEachIndexed
                    val path = Path().apply {
                        moveTo(w * points[0].first, w * points[0].second)
                        points.drop(1).forEach { (x, y) -> lineTo(w * x, w * y) }
                    }
                    val measure = PathMeasure().apply { setPath(path, false) }
                    val part = Path()
                    measure.getSegment(0f, measure.length * progress, part, true)
                    drawPath(part, glyph, style = Stroke(w * 0.085f, cap = StrokeCap.Round))
                }
            }
        }
        Text(outcomeTitle(kind), style = MaterialTheme.typography.titleLarge, color = l.color, textAlign = TextAlign.Center)
        Text(outcomeBody(message), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        QuietButton(onClick = onDone, color = l.color) { ButtonLabel("Done") }
    }
}

/** The sentence under the title, without repeating the title ("Recorded. …" under "Recorded"). */
fun outcomeBody(message: String): String = when {
    message == "Checked in." -> "You are marked present."
    message.startsWith("Recorded. ") -> message.removePrefix("Recorded. ")
    message.startsWith("Not recorded: ") -> message.removePrefix("Not recorded: ").replaceFirstChar { it.uppercase() }
    else -> message
}
