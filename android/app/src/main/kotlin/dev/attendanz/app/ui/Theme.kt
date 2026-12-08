package dev.attendanz.app.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// --- Palette: white and cobalt, navy ink -------------------------------------------------------

/** The action colour: buttons, the check-in radar, links. */
val Cobalt = Color(0xFF2251CC)
private val CobaltDeep = Color(0xFF16388F)
private val Sky = Color(0xFFDCE6FF)
private val Ink = Color(0xFF0F1E3D)
private val InkSoft = Color(0xFF4A5878)
private val Mist = Color(0xFFF3F6FC)
private val Line = Color(0xFFD7DFEF)

/** Accepted, present. */
val Leaf = Color(0xFF1F8A5B)

/** Waiting for a person to review. */
val Amber = Color(0xFFB86E00)

private val Light = lightColorScheme(
    primary = Cobalt,
    onPrimary = Color.White,
    primaryContainer = Sky,
    onPrimaryContainer = CobaltDeep,
    secondary = InkSoft,
    tertiary = Amber,
    background = Mist,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFEDF1FA),
    onSurfaceVariant = InkSoft,
    outline = Color(0xFF9AA8C4),
    outlineVariant = Line,
    error = Color(0xFFC2362B),
    errorContainer = Color(0xFFFCE4E1),
    onErrorContainer = Color(0xFF7A1A12),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8EADFF),
    onPrimary = Color(0xFF0A2066),
    primaryContainer = Color(0xFF1E3A85),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFFB3BFD8),
    tertiary = Color(0xFFFFB95C),
    background = Color(0xFF0B1426),
    onBackground = Color(0xFFE6ECF8),
    surface = Color(0xFF121E36),
    onSurface = Color(0xFFE6ECF8),
    surfaceVariant = Color(0xFF1A2844),
    onSurfaceVariant = Color(0xFFB3BFD8),
    outline = Color(0xFF5D6E91),
    outlineVariant = Color(0xFF26365A),
    error = Color(0xFFFFB4AA),
    errorContainer = Color(0xFF5C1710),
    onErrorContainer = Color(0xFFFFDAD5),
)

/** One family (the phone's own), a clear scale: tight, heavy headings; calm body text. */
private val Type = Typography().let { t ->
    t.copy(
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.8).sp),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.5).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 17.sp, letterSpacing = 0.sp),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = 0.sp),
        bodyLarge = t.bodyLarge.copy(lineHeight = 24.sp, letterSpacing = 0.15.sp),
        bodyMedium = t.bodyMedium.copy(lineHeight = 21.sp),
        bodySmall = t.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = 0.1.sp),
    )
}

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

/** True when the person has turned animations off (Settings → Accessibility). */
val LocalReducedMotion = staticCompositionLocalOf { false }

@Composable
fun AttendanzTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val reduced = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = Type,
        shapes = AppShapes,
    ) {
        androidx.compose.runtime.CompositionLocalProvider(LocalReducedMotion provides reduced, content = content)
    }
}

// --- Background: the room's signal, as faint rings from the top corner -------------------------

private fun DrawScope.rings(center: Offset, color: Color, from: Float, gap: Float, count: Int, phase: Float = 0f) {
    for (i in 0 until count) {
        val r = from + (i + phase) * gap
        // Fade in as a ring is born, out as it reaches the edge.
        val fade = (1f - (i + phase) / count) * ((i + phase) * 2f).coerceAtMost(1f)
        if (r > 0f && fade > 0.01f) drawCircle(color.copy(alpha = color.alpha * fade), r, center, style = Stroke(1.dp.toPx()))
    }
}

/** The page behind every screen: pale blue-white with signal rings, never plain. */
@Composable
fun AppBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .fillMaxSize()
            .background(colors.background)
            .drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(colors.primary.copy(alpha = 0.10f), Color.Transparent),
                        center = Offset(size.width, 0f),
                        radius = size.width * 1.1f,
                    ),
                )
                rings(Offset(size.width * 0.95f, -size.width * 0.05f), colors.primary.copy(alpha = 0.10f), 60.dp.toPx(), 44.dp.toPx(), 12)
            },
        content = content,
    )
}

/**
 * Rings spreading from the centre while [active]: a session broadcasting, or a phone
 * listening for one. Still when animations are turned off.
 */
@Composable
fun SignalRings(active: Boolean, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.primary) {
    val moving = active && !LocalReducedMotion.current
    val phase by if (moving) {
        rememberInfiniteTransition(label = "rings").animateFloat(
            0f,
            1f,
            infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
            label = "phase",
        )
    } else {
        remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    }
    val alpha by animateFloatAsState(if (active) 0.35f else 0.14f, tween(400), label = "alpha")
    Box(
        modifier.drawBehind {
            val c = Offset(size.width / 2, size.height / 2)
            rings(c, color.copy(alpha = alpha), size.minDimension * 0.30f, size.minDimension * 0.05f, 4, phase)
        },
    )
}

// --- Cards --------------------------------------------------------------------------------------

/** A titled card used across screens: white, a hairline edge, no shadow. */
@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/** For settings and account details: no edge, so the main cards stand out. */
@Composable
fun QuietSection(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

/** What went wrong and what to do, on a soft red panel that slides in. */
@Composable
fun ErrorText(message: String?) {
    AnimatedVisibility(message != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Surface(
            Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ) {
            Text(message.orEmpty(), Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Smaller grey text for explanations under a heading or a row. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A small round-ended label: "Present", "Live", "To be reviewed". */
@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(50), color = color.copy(alpha = 0.12f), contentColor = color) {
        Text(text, Modifier.padding(horizontal = 10.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
    }
}

// --- Buttons: they give a little under the finger, and spring back ----------------------------

@Composable
private fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val scale by animateFloatAsState(
        if (pressed && !reduced) 0.95f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "press",
    )
    return this.scale(scale)
}

private val ButtonPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)

/** The main action of a card. */
@Composable
fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        modifier = modifier.pressScale(source),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        contentPadding = ButtonPadding,
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
        interactionSource = source,
        content = content,
    )
}

/** An alternative next to a main action. */
@Composable
fun SecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.pressScale(source),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        contentPadding = ButtonPadding,
        border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant),
        interactionSource = source,
        content = content,
    )
}

/** A small action in text: "Refresh", "Change name". */
@Composable
fun QuietButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    TextButton(
        onClick = onClick,
        modifier = modifier.pressScale(source),
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        interactionSource = source,
        content = content,
    )
}

/** Text in the brand's style for a title: kept here so every screen uses the same one. */
val PageTitle: TextStyle @Composable get() = MaterialTheme.typography.headlineMedium
