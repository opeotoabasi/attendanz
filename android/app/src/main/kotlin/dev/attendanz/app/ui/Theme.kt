package dev.attendanz.app.ui

import android.app.Activity
import android.provider.Settings
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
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
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.attendanz.app.R

// --- Colour: paper, ink, and one orange signal --------------------------------------------------

/** Every colour the app uses, by role. Status colours always come with their glyph and word. */
@Immutable
data class AppColors(
    val page: Color,
    val surface: Color,
    val sunken: Color,
    val ink: Color,
    val inkSoft: Color,
    val hairline: Color,
    val signal: Color,
    val onSignal: Color,
    val signalTint: Color,
    /** The signal as words or a small icon: the orange itself is too pale to read on paper. */
    val signalText: Color,
    /** The black card that holds the one thing to do now, and the island. */
    val hero: Color,
    val onHero: Color,
    val heroSoft: Color,
    val heroLine: Color,
    val present: Color,
    val presentTint: Color,
    val review: Color,
    val reviewTint: Color,
    val refused: Color,
    val refusedTint: Color,
    val waiting: Color,
    val waitingTint: Color,
    val absent: Color,
    val absentTint: Color,
)

private val LightColors = AppColors(
    page = Color(0xFFF0EFEA), surface = Color(0xFFFFFFFF), sunken = Color(0xFFE3E1DA),
    ink = Color(0xFF15151A), inkSoft = Color(0xFF5E5E66), hairline = Color(0xFFDEDCD4),
    signal = Color(0xFFF05A22), onSignal = Color(0xFF15151A), signalTint = Color(0xFFFBE4D8), signalText = Color(0xFFA8330F),
    hero = Color(0xFF15151A), onHero = Color(0xFFF0EFEA), heroSoft = Color(0xFFABABAE), heroLine = Color(0xFF3A3A41),
    present = Color(0xFF1D6B45), presentTint = Color(0xFFDDEEE3),
    review = Color(0xFF7A5200), reviewTint = Color(0xFFF8EBC8),
    refused = Color(0xFFA3123A), refusedTint = Color(0xFFFADCE3),
    waiting = Color(0xFFA8330F), waitingTint = Color(0xFFFBE4D8),
    absent = Color(0xFF5E5E66), absentTint = Color(0xFFE3E1DA),
)

private val DarkColors = AppColors(
    page = Color(0xFF15151A), surface = Color(0xFF212127), sunken = Color(0xFF2C2C33),
    ink = Color(0xFFF0EFEA), inkSoft = Color(0xFFABABAE), hairline = Color(0xFF35353C),
    signal = Color(0xFFF05A22), onSignal = Color(0xFF15151A), signalTint = Color(0xFF3B2015), signalText = Color(0xFFFFA27C),
    hero = Color(0xFF26262C), onHero = Color(0xFFF0EFEA), heroSoft = Color(0xFFABABAE), heroLine = Color(0xFF45454D),
    present = Color(0xFF6BCF9A), presentTint = Color(0xFF15321F),
    review = Color(0xFFF0C05A), reviewTint = Color(0xFF33280C),
    refused = Color(0xFFFF93A8), refusedTint = Color(0xFF3D1420),
    waiting = Color(0xFFFFA27C), waitingTint = Color(0xFF3B2015),
    absent = Color(0xFFABABAE), absentTint = Color(0xFF2C2C33),
)

val LocalAppColors = staticCompositionLocalOf { LightColors }

/** The current palette: `App.colors.present`. */
object App {
    val colors: AppColors @Composable get() = LocalAppColors.current
}

private fun scheme(c: AppColors, dark: Boolean) = (if (dark) darkColorScheme() else lightColorScheme()).copy(
    primary = c.signal, onPrimary = c.onSignal, primaryContainer = c.signalTint, onPrimaryContainer = c.signalText,
    // Every role is set: Material's own defaults are purple.
    inversePrimary = c.signal, surfaceTint = c.signal,
    secondary = c.inkSoft, onSecondary = c.surface, secondaryContainer = c.signalTint, onSecondaryContainer = c.signalText,
    tertiary = c.review, onTertiary = c.surface, tertiaryContainer = c.reviewTint, onTertiaryContainer = c.review,
    inverseSurface = c.ink, inverseOnSurface = c.page, surfaceBright = c.surface, surfaceDim = c.sunken,
    background = c.page, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
    surfaceVariant = c.sunken, onSurfaceVariant = c.inkSoft, outline = c.inkSoft, outlineVariant = c.hairline,
    error = c.refused, onError = c.surface, errorContainer = c.refusedTint, onErrorContainer = c.refused,
    surfaceContainerLowest = c.surface, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
    surfaceContainerHigh = c.surface, surfaceContainerHighest = c.sunken, scrim = Color.Black,
)

// --- Type: Bricolage Grotesque to shout, IBM Plex Sans to read, IBM Plex Mono for facts --------

private val Bricolage = FontFamily(Font(R.font.bricolage_bold, FontWeight.Bold))
private val BricolageDisplay = FontFamily(Font(R.font.bricolage_display, FontWeight.Bold))
private val Plex = FontFamily(
    Font(R.font.plex_sans_regular, FontWeight.Normal),
    Font(R.font.plex_sans_semibold, FontWeight.SemiBold),
    Font(R.font.plex_sans_bold, FontWeight.Bold),
)
val PlexMono = FontFamily(
    Font(R.font.plex_mono_regular, FontWeight.Normal),
    Font(R.font.plex_mono_medium, FontWeight.Medium),
)

private fun style(family: FontFamily, weight: FontWeight, size: Int, line: Int, spacing: Double = 0.0) =
    TextStyle(fontFamily = family, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)

private val Type = Typography(
    displayLarge = style(BricolageDisplay, FontWeight.Bold, 88, 88, -2.0).copy(fontFeatureSettings = "tnum"),
    displayMedium = style(BricolageDisplay, FontWeight.Bold, 56, 58, -1.5).copy(fontFeatureSettings = "tnum"),
    displaySmall = style(Bricolage, FontWeight.Bold, 34, 40, -0.8),
    headlineLarge = style(Bricolage, FontWeight.Bold, 34, 40, -0.8),
    headlineMedium = style(Bricolage, FontWeight.Bold, 29, 35, -0.9),
    headlineSmall = style(Bricolage, FontWeight.Bold, 20, 26, -0.3),
    titleLarge = style(Bricolage, FontWeight.Bold, 24, 30, -0.4),
    titleMedium = style(Plex, FontWeight.SemiBold, 17, 24),
    titleSmall = style(Plex, FontWeight.SemiBold, 15, 20),
    bodyLarge = style(Plex, FontWeight.Normal, 16, 24),
    bodyMedium = style(Plex, FontWeight.Normal, 14, 20),
    bodySmall = style(Plex, FontWeight.Normal, 13, 18),
    labelLarge = style(Plex, FontWeight.SemiBold, 16, 20),
    labelMedium = style(Plex, FontWeight.SemiBold, 13, 18),
    labelSmall = style(Plex, FontWeight.SemiBold, 13, 16),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(14.dp), // text fields
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(20.dp), // cards and groups
    large = RoundedCornerShape(28.dp), // the stage, the live card, sheet tops
    extraLarge = RoundedCornerShape(28.dp),
)

/** True when the person has turned animations off (Settings → Accessibility). */
val LocalReducedMotion = staticCompositionLocalOf { false }

/** The person's choice in Settings; kept on the phone. */
enum class ThemeMode(val wire: String, val label: String) {
    SYSTEM("system", "Follow phone"),
    LIGHT("light", "Light"),
    DARK("dark", "Dark");

    companion object {
        fun fromWire(wire: String?): ThemeMode = entries.firstOrNull { it.wire == wire } ?: SYSTEM
    }
}

@Composable
fun AttendanzTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val reduced = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    // The status and navigation bar icons follow the app's colours, not the phone's.
    val view = LocalView.current
    DisposableEffect(dark) {
        (view.context as? Activity)?.window?.let { window ->
            val bars = WindowCompat.getInsetsController(window, view)
            bars.isAppearanceLightStatusBars = !dark
            bars.isAppearanceLightNavigationBars = !dark
        }
        onDispose {}
    }
    val colors = if (dark) DarkColors else LightColors
    MaterialTheme(colorScheme = scheme(colors, dark), typography = Type, shapes = AppShapes) {
        CompositionLocalProvider(LocalAppColors provides colors, LocalReducedMotion provides reduced, content = content)
    }
}

/** Draws [content] in the dark palette whatever the phone's theme: the rep's live screen. */
@Composable
fun DarkScope(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme(DarkColors, true), typography = Type, shapes = AppShapes) {
        CompositionLocalProvider(LocalAppColors provides DarkColors, LocalContentColor provides DarkColors.ink, content = content)
    }
}

/** Facts in the typewriter face: times, codes, matric numbers. Shrinks before it wraps. */
@Composable
fun Mono(text: String, modifier: Modifier = Modifier, color: Color = App.colors.inkSoft, size: TextUnit = 13.sp, caps: Boolean = false) {
    Text(
        if (caps) text.uppercase() else text,
        modifier,
        style = TextStyle(fontFamily = PlexMono, fontSize = size, lineHeight = size * 1.4f, letterSpacing = if (caps) 1.4.sp else 0.sp),
        color = color,
    )
}

/** Clear of the status bar and the camera cut-out, whichever comes lower, with air under them. */
@Composable
fun Modifier.topClearance(): Modifier =
    windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)).padding(top = 14.dp)

/** Page titles: "Evening, Edet.", "Timetable". */
val PageTitle: TextStyle @Composable get() = MaterialTheme.typography.headlineMedium

// --- The motif: a dot sending out rings ---------------------------------------------------------

private fun DrawScope.ring(center: Offset, radius: Float, color: Color, width: Float) {
    if (radius > 0f && color.alpha > 0.005f) drawCircle(color, radius, center, style = Stroke(width))
}

/** The page behind every screen: plain paper, with ink for its words. */
@Composable
fun AppBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val c = App.colors
    Box(
        modifier
            .fillMaxSize()
            .background(c.page),
    ) {
        CompositionLocalProvider(LocalContentColor provides c.ink) { content() }
    }
}

/**
 * The halo around the radar, the live count and empty states. Still: two soft discs. While
 * [active]: three rings grow and fade, 600 ms apart, on an 1800 ms loop. Still again when
 * animations are off; the caption then carries the state.
 */
@Composable
fun SignalRings(active: Boolean, modifier: Modifier = Modifier, color: Color = App.colors.signal) {
    val moving = active && !LocalReducedMotion.current
    val phase by if (moving) {
        rememberInfiniteTransition(label = "rings").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "phase",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }
    Box(
        modifier.drawBehind {
            val c = Offset(size.width / 2, size.height / 2)
            val r = size.minDimension / 2
            drawCircle(color.copy(alpha = 0.10f), r, c)
            drawCircle(color.copy(alpha = 0.12f), r * 0.80f, c)
            if (moving) {
                for (i in 0 until 3) {
                    val p = (phase + i / 3f) % 1f
                    ring(c, r * (0.62f + 0.38f * p), color.copy(alpha = 0.45f * (1f - p) * (p * 4f).coerceAtMost(1f)), 2.dp.toPx())
                }
            }
        },
    )
}

// --- Labels and text ------------------------------------------------------------------------------

/** A small heading above a group of rows: "FOUND CLASSES", "YOUR ACCOUNT". */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Mono(text, modifier.padding(start = 4.dp, top = 6.dp), caps = true)
}

/** Smaller grey text for explanations under a heading or a row. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier, color: Color = App.colors.inkSoft, align: TextAlign? = null) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = color, textAlign = align)
}

/**
 * A button's words: always one line. If they do not fit, they shrink a little (never below
 * 13sp) before anything is cut, so no button ever wraps onto two lines.
 */
@Composable
fun ButtonLabel(text: String, modifier: Modifier = Modifier, smallest: Int = 13) {
    val style = LocalTextStyle.current.copy(color = LocalContentColor.current, textAlign = TextAlign.Center)
    val max: TextUnit = style.fontSize.takeIf { it != TextUnit.Unspecified } ?: 16.sp
    BasicText(
        text,
        modifier,
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = smallest.sp, maxFontSize = max, stepSize = 0.5.sp),
    )
}

// --- Surfaces -------------------------------------------------------------------------------------

/** A titled card: white, 20dp corners, a hairline edge, no shadow. [trailing] sits at the title's right. */
@Composable
fun Section(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = App.colors.surface,
        border = BorderStroke(1.dp, App.colors.hairline),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (title.isNotEmpty() || trailing != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    trailing?.invoke()
                }
            }
            content()
        }
    }
}

/** A group of rows under a [GroupLabel], in one card, separated by hairlines. */
@Composable
fun QuietSection(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GroupLabel(title)
        GroupCard(content = content)
    }
}

/** A card holding rows; put [RowDivider] between them. */
@Composable
fun GroupCard(modifier: Modifier = Modifier, border: Color = App.colors.hairline, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = App.colors.surface,
        border = BorderStroke(1.dp, border),
    ) { Column(content = content) }
}

@Composable
fun RowDivider() = HorizontalDivider(color = App.colors.hairline)

/**
 * One row in a group: a title and an optional line under it, something on the left, and an
 * action or status on the right. The text column takes the room left, so a long title wraps
 * inside the card and never pushes the right side off it.
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    subtitleColor: Color = App.colors.inkSoft,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    extra: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    val inner = @Composable {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leading?.invoke()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = subtitleColor)
                extra?.invoke(this)
            }
            trailing?.invoke()
            if (onClick != null && trailing == null) {
                Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(20.dp), tint = App.colors.inkSoft)
            }
        }
    }
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier, color = Color.Transparent, interactionSource = source) { inner() }
    } else {
        Box(modifier) { inner() }
    }
}

/** A round tinted badge holding one icon: the start of a row or an empty state. */
@Composable
fun IconBadge(@DrawableRes icon: Int, tint: Color = App.colors.signalText, background: Color = App.colors.signalTint, size: Dp = 40.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(background), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, Modifier.size(size * 0.5f), tint = tint)
    }
}

/** A round letter: who someone is, at a glance. */
@Composable
fun Avatar(name: String?, size: Dp = 44.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(App.colors.signalTint), contentAlignment = Alignment.Center) {
        Text((name?.trim()?.firstOrNull() ?: '?').uppercase(), style = MaterialTheme.typography.titleMedium, color = App.colors.signalText)
    }
}

// --- One status language: colour, glyph and word together ---------------------------------------

enum class Status { PRESENT, REVIEW, WAITING, REFUSED, ABSENT, INFO }

data class StatusLook(val color: Color, val tint: Color, @param:DrawableRes val icon: Int?)

@Composable
fun look(status: Status): StatusLook {
    val c = App.colors
    return when (status) {
        Status.PRESENT -> StatusLook(c.present, c.presentTint, R.drawable.ic_check)
        Status.REVIEW -> StatusLook(c.review, c.reviewTint, R.drawable.ic_clock)
        Status.WAITING -> StatusLook(c.waiting, c.waitingTint, R.drawable.ic_upload)
        Status.REFUSED -> StatusLook(c.refused, c.refusedTint, R.drawable.ic_cross)
        Status.ABSENT -> StatusLook(c.absent, c.absentTint, null)
        Status.INFO -> StatusLook(c.signalText, c.signalTint, null)
    }
}

/** A small round-ended label with its glyph: "✓ Present", "◷ To be reviewed". */
@Composable
fun StatusPill(text: String, status: Status, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null) {
    val l = look(status)
    Pill(text, l.color, modifier, tint = l.tint, icon = icon ?: l.icon)
}

/** A small round-ended label. Never wraps. */
@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier, tint: Color = color.copy(alpha = 0.13f), @DrawableRes icon: Int? = null) {
    Surface(modifier, shape = RoundedCornerShape(50), color = tint, contentColor = color) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) Icon(painterResource(icon), null, Modifier.size(14.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
        }
    }
}

enum class NoticeKind { ERROR, WARNING, INFO, OFFLINE, QUIET }

/**
 * A tinted panel with an icon: what is going on, and what to do. Errors are red; being offline
 * is a calm blue, never red. [title] is set in bold before the text.
 */
// The kind comes second because every call names it; the modifier is rarely used.
@Suppress("ModifierParameter")
@Composable
fun Notice(
    text: String,
    kind: NoticeKind = NoticeKind.INFO,
    modifier: Modifier = Modifier,
    title: String? = null,
    @DrawableRes icon: Int? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val c = App.colors
    val (fg, bg, glyph) = when (kind) {
        NoticeKind.ERROR -> Triple(c.refused, c.refusedTint, R.drawable.ic_warning)
        NoticeKind.WARNING -> Triple(c.review, c.reviewTint, R.drawable.ic_warning)
        NoticeKind.INFO -> Triple(c.waiting, c.waitingTint, R.drawable.ic_info)
        NoticeKind.OFFLINE -> Triple(c.waiting, c.waitingTint, R.drawable.ic_wifi_off)
        NoticeKind.QUIET -> Triple(c.inkSoft, c.sunken, R.drawable.ic_clock)
    }
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = bg, contentColor = fg) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon ?: glyph), null, Modifier.size(20.dp))
            val words = if (title != null) "$title $text" else text
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    if (title != null) {
                        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold))
                        append(title)
                        pop()
                        append(" ")
                        append(text)
                    } else {
                        append(words)
                    }
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            action?.invoke()
        }
    }
}

/** What went wrong and what to do, sliding in and out. */
@Composable
fun ErrorText(message: String?) {
    AnimatedVisibility(message != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
        Notice(message.orEmpty(), NoticeKind.ERROR)
    }
}

/** An empty page: the motif, one icon, a title and a sentence, and maybe one action. */
@Composable
fun EmptyState(@DrawableRes icon: Int, title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(140.dp), contentAlignment = Alignment.Center) {
            SignalRings(active = false, modifier = Modifier.fillMaxSize())
            Box(Modifier.size(64.dp).clip(CircleShape).background(App.colors.signal), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, Modifier.size(28.dp), tint = App.colors.onSignal)
            }
        }
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = App.colors.inkSoft, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

/** "Class setup · 3 of 4 done", as a row of segments. */
@Composable
fun SetupStrip(done: Int, total: Int, text: String) {
    Section("Class setup", trailing = { Text("$done of $total done", style = MaterialTheme.typography.labelMedium) }) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(total) { i ->
                val on by animateFloatAsState(if (i < done) 1f else 0f, tween(400), label = "seg")
                Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(App.colors.sunken)) {
                    Box(Modifier.fillMaxWidth(on).height(6.dp).background(App.colors.present))
                }
            }
        }
        Hint(text)
    }
}

/** A text field with its label above it, as the design has them. */
@Composable
fun LabeledField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    isError: Boolean = false,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    minLines: Int = 1,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = App.colors.inkSoft)
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = placeholder?.let { { Text(it, color = App.colors.inkSoft.copy(alpha = 0.7f)) } },
            singleLine = singleLine,
            minLines = minLines,
            enabled = enabled,
            isError = isError,
            textStyle = textStyle,
            keyboardOptions = keyboardOptions,
            shape = MaterialTheme.shapes.extraSmall,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = App.colors.surface,
                unfocusedContainerColor = App.colors.surface,
                disabledContainerColor = App.colors.sunken,
                unfocusedBorderColor = App.colors.hairline,
                focusedBorderColor = App.colors.signal,
            ),
        )
    }
}

/** A dashed box for developer tools, so nobody mistakes them for the app. */
@Composable
fun DevToolsBox(content: @Composable ColumnScope.() -> Unit) {
    val c = App.colors
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRoundRect(
                    c.inkSoft.copy(alpha = 0.6f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(20.dp.toPx()),
                    style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))),
                )
            }
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("DEVELOPER TOOLS", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.8.sp))
            Pill("Testing builds only", c.inkSoft, tint = c.sunken)
        }
        content()
    }
}

// --- Buttons: pills that give under the finger and spring back ---------------------------------

@Composable
private fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val scale by animateFloatAsState(
        if (pressed && !reduced) 0.96f else 1f,
        spring(dampingRatio = 0.8f, stiffness = 800f),
        label = "press",
    )
    return this.scale(scale)
}

val ButtonShape = RoundedCornerShape(18.dp)
private val ButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)

/** What a filled button is for: the orange action, a green yes, a red no, or plain ink. */
enum class Tone { SIGNAL, PRESENT, DANGER, INK }

/** The main action. Full pill, one line of words. */
@Composable
fun PrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: Tone = Tone.SIGNAL,
    @DrawableRes icon: Int? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val c = App.colors
    val source = remember { MutableInteractionSource() }
    val bg = when (tone) {
        Tone.SIGNAL -> c.signal
        Tone.PRESENT -> c.present
        Tone.DANGER -> c.refused
        Tone.INK -> c.ink
    }
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 52.dp).pressScale(source),
        enabled = enabled,
        shape = ButtonShape,
        contentPadding = ButtonPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = bg, contentColor = if (tone == Tone.SIGNAL) c.onSignal else c.page,
            disabledContainerColor = c.sunken, disabledContentColor = c.inkSoft,
        ),
        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
        interactionSource = source,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        content()
    }
}

/** An alternative next to a main action: a pill outline. [danger] makes it red ("Remove"). */
@Composable
fun SecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    @DrawableRes icon: Int? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val c = App.colors
    val source = remember { MutableInteractionSource() }
    val fg = if (danger) c.refused else c.ink
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 48.dp).pressScale(source),
        enabled = enabled,
        shape = ButtonShape,
        contentPadding = ButtonPadding,
        border = BorderStroke(1.dp, if (!enabled) c.hairline else if (danger) c.refused.copy(alpha = 0.7f) else c.ink.copy(alpha = 0.55f)),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Color.Transparent, contentColor = fg, disabledContentColor = c.inkSoft),
        interactionSource = source,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        content()
    }
}

/** A small action in text: "Refresh", "Change name", "Send now". */
@Composable
fun QuietButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = App.colors.signalText,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    TextButton(
        onClick = onClick,
        modifier = modifier.pressScale(source),
        enabled = enabled,
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.textButtonColors(contentColor = color),
        interactionSource = source,
        content = content,
    )
}

/** A button on a coloured card (the live card): white, or a soft white outline. */
@Composable
fun OnColorButton(text: String, modifier: Modifier = Modifier, filled: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val c = App.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = 48.dp).pressScale(source),
        shape = ButtonShape,
        color = if (filled) Color.White else Color.White.copy(alpha = 0.16f),
        contentColor = if (filled) c.hero else Color.White,
        border = if (filled) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
        interactionSource = source,
    ) {
        Box(Modifier.padding(horizontal = 14.dp, vertical = 13.dp), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.labelLarge) { ButtonLabel(text) }
        }
    }
}

/** A round icon-only button with a hairline: edit, delete. */
@Composable
fun IconAction(@DrawableRes icon: Int, description: String, onClick: () -> Unit, tint: Color = App.colors.ink, enabled: Boolean = true) {
    val source = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(44.dp).pressScale(source),
        shape = CircleShape,
        color = Color.Transparent,
        interactionSource = source,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), description, Modifier.size(20.dp), tint = if (enabled) tint else App.colors.inkSoft)
        }
    }
}

/** A faint border used where a card needs to stand apart without a shadow. */
fun Modifier.hairline(color: Color, shape: Shape): Modifier = this.border(1.dp, color, shape)
