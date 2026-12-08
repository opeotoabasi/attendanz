package dev.attendanz.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

private fun colorOf(kind: OutcomeKind, scheme: androidx.compose.material3.ColorScheme): Color = when (kind) {
    OutcomeKind.ACCEPTED -> Leaf
    OutcomeKind.REVIEW -> scheme.tertiary
    OutcomeKind.SAVED -> scheme.primary
    OutcomeKind.REFUSED -> scheme.error
}

private fun titleOf(kind: OutcomeKind): String = when (kind) {
    OutcomeKind.ACCEPTED -> "You're checked in"
    OutcomeKind.REVIEW -> "Recorded"
    OutcomeKind.SAVED -> "Saved on this phone"
    OutcomeKind.REFUSED -> "Not recorded"
}

/**
 * The moment a check-in lands: a disc springs in, a burst of rings goes out, and the mark is
 * drawn — a tick when accepted, a clock hand when it waits for a person or the network, a
 * cross when refused. [key] restarts it for each new check-in.
 */
@Composable
fun CheckinOutcome(kind: OutcomeKind, message: String, key: Any) {
    val color = colorOf(kind, MaterialTheme.colorScheme)
    val reduced = LocalReducedMotion.current
    val disc = remember(key) { Animatable(if (reduced) 1f else 0f) }
    val stroke = remember(key) { Animatable(if (reduced) 1f else 0f) }
    val burst = remember(key) { Animatable(if (reduced) 1f else 0f) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(key) {
        if (kind == OutcomeKind.ACCEPTED) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        if (reduced) return@LaunchedEffect
        launch { burst.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
        disc.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
        stroke.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
    }
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = color.copy(alpha = 0.08f),
    ) {
        Column(
            Modifier.padding(vertical = 20.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(112.dp)) {
                    val c = Offset(size.width / 2, size.height / 2)
                    // The burst: two rings racing out and fading.
                    for (i in 0..1) {
                        val p = (burst.value - i * 0.18f).coerceIn(0f, 1f)
                        if (p in 0.01f..0.99f) {
                            drawCircle(color.copy(alpha = 0.35f * (1 - p)), size.minDimension * (0.28f + 0.22f * p), c, style = Stroke(2.dp.toPx()))
                        }
                    }
                }
                Canvas(Modifier.size(64.dp).scale(disc.value)) {
                    drawCircle(color)
                    val w = size.width
                    val path = Path()
                    when (kind) {
                        OutcomeKind.ACCEPTED -> {
                            path.moveTo(w * 0.28f, w * 0.52f)
                            path.lineTo(w * 0.44f, w * 0.67f)
                            path.lineTo(w * 0.73f, w * 0.36f)
                        }
                        OutcomeKind.REVIEW, OutcomeKind.SAVED -> {
                            path.moveTo(w * 0.5f, w * 0.26f)
                            path.lineTo(w * 0.5f, w * 0.52f)
                            path.lineTo(w * 0.68f, w * 0.62f)
                        }
                        OutcomeKind.REFUSED -> {
                            path.moveTo(w * 0.34f, w * 0.34f)
                            path.lineTo(w * 0.66f, w * 0.66f)
                            path.moveTo(w * 0.66f, w * 0.34f)
                            path.lineTo(w * 0.34f, w * 0.66f)
                        }
                    }
                    val measure = PathMeasure().apply { setPath(path, false) }
                    val part = Path()
                    measure.getSegment(0f, measure.length * stroke.value, part, true)
                    drawPath(part, Color.White, style = Stroke(w * 0.09f, cap = StrokeCap.Round))
                }
            }
            Text(titleOf(kind), style = MaterialTheme.typography.titleLarge, color = color)
            Text(message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }
}
