package dev.attendanz.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.attendanz.app.R
import dev.attendanz.app.broadcast.BroadcastStatus

/** The four places of the app, in the floating island at the bottom. */
enum class Tab(val label: String, @param:DrawableRes val icon: Int) {
    HOME("Home", R.drawable.ic_home),
    TIMETABLE("Timetable", R.drawable.ic_calendar),
    CLASS("Class", R.drawable.ic_class),
    ACTIVITY("Activity", R.drawable.ic_records),
}

/** Room left under the scrolling content so the island never hides the last card. */
val IslandClearance: Dp = 170.dp

/**
 * The main screen: a fixed top bar (clear of the camera and status icons), the current tab
 * scrolling between, and the island floating over it. Reps also get the Start session button.
 */
@Composable
fun MainShell(
    tab: Tab,
    onTab: (Tab) -> Unit,
    title: String,
    subtitle: String?,
    onSettings: () -> Unit,
    runs: Boolean,
    broadcast: BroadcastStatus,
    onStartSession: () -> Unit,
    content: @Composable ColumnScope.(Tab) -> Unit,
) {
    AppBackground {
        Column(Modifier.fillMaxSize()) {
            TopBar(title, subtitle, onSettings)
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { if (forward) it / 8 else -it / 8 }) togetherWith
                        fadeOut(tween(160))
                },
                modifier = Modifier.weight(1f),
                label = "tab",
            ) { shown ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Spacer(Modifier.height(4.dp))
                    content(shown)
                    Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(IslandClearance))
                }
            }
        }
        GlassIsland(
            tab = tab,
            onTab = onTab,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp),
        )
        if (runs) {
            StartSessionButton(
                live = broadcast is BroadcastStatus.Live,
                onClick = onStartSession,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = 96.dp),
            )
        }
    }
}

/** The page title, and the settings button at the top right. Never under the status bar. */
@Composable
private fun TopBar(title: String, subtitle: String?, onSettings: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            AnimatedContent(title, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "title") {
                Text(it, style = PageTitle)
            }
            if (subtitle != null) Hint(subtitle)
        }
        GlassIconButton(R.drawable.ic_settings, "Settings", onSettings)
    }
}

/** A round frosted button holding one icon. */
@Composable
fun GlassIconButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.88f else 1f, spring(dampingRatio = 0.45f), label = "icon")
    Box(
        Modifier
            .size(48.dp)
            .scale(scale)
            .glass(CircleShape, elevation = 6.dp)
            .clickable(source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = description, tint = MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * Frosted glass: a see-through light fill brighter at the top, a bright rim fading to a faint
 * blue edge, and a soft blue shadow so it floats over the page.
 */
@Composable
fun Modifier.glass(shape: androidx.compose.ui.graphics.Shape, elevation: Dp = 18.dp): Modifier {
    val surface = MaterialTheme.colorScheme.surface
    val primary = MaterialTheme.colorScheme.primary
    return this
        .shadow(elevation, shape, ambientColor = primary.copy(alpha = 0.25f), spotColor = primary.copy(alpha = 0.35f))
        .clip(shape)
        .background(Brush.verticalGradient(listOf(surface.copy(alpha = 0.92f), surface.copy(alpha = 0.72f))))
        .border(
            1.dp,
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), primary.copy(alpha = 0.18f))),
            shape,
        )
}

private val ItemWidth = 78.dp

/**
 * The floating island. The highlight under the chosen tab moves like a drop of liquid: its
 * leading edge sets off first and the trailing edge catches up, so it stretches on the way
 * and settles round.
 */
@Composable
private fun GlassIsland(tab: Tab, onTab: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val index = tab.ordinal
    val last = remember { mutableIntStateOf(index) }
    val right = index >= last.intValue
    SideEffect { last.intValue = index }
    val reduced = LocalReducedMotion.current
    val fast = spring<Dp>(dampingRatio = 0.72f, stiffness = 700f)
    val slow = spring<Dp>(dampingRatio = 0.8f, stiffness = 220f)
    val target = ItemWidth * index
    val start by animateDpAsState(target, if (reduced) tween(0) else if (right) slow else fast, label = "start")
    val end by animateDpAsState(target + ItemWidth, if (reduced) tween(0) else if (right) fast else slow, label = "end")

    Box(modifier.glass(RoundedCornerShape(50)).padding(6.dp)) {
        Box(
            Modifier
                .offset { IntOffset(start.roundToPx(), 0) }
                .width(end - start)
                .height(58.dp)
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.primaryContainer),
        )
        Row {
            Tab.entries.forEach { t -> IslandItem(t, t == tab) { onTab(t) } }
        }
    }
}

@Composable
private fun IslandItem(tab: Tab, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.86f else 1f, spring(dampingRatio = 0.45f), label = "item")
    val color by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "itemColor",
    )
    Column(
        Modifier
            .width(ItemWidth)
            .height(58.dp)
            .scale(scale)
            .clickable(source, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(tab.icon), contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Text(tab.label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

/** The rep's floating button. While a session is live it says so, with a pulsing dot. */
@Composable
private fun StartSessionButton(live: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.9f else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy), label = "fab")
    val color by animateColorAsState(if (live) Leaf else MaterialTheme.colorScheme.primary, label = "fabColor")
    Surface(
        onClick = onClick,
        modifier = modifier.scale(scale),
        shape = RoundedCornerShape(50),
        color = color,
        contentColor = Color.White,
        shadowElevation = 10.dp,
        interactionSource = source,
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedContent(live, transitionSpec = { scaleIn() togetherWith scaleOut() }, label = "fabIcon") { isLive ->
                if (isLive) {
                    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                        SignalRings(active = true, modifier = Modifier.fillMaxSize(), color = Color.White)
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Color.White))
                    }
                } else {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(22.dp))
                }
            }
            Text(if (live) "Live session" else "Start session", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** The sheet behind Start session: the live session if any, then everything to start one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartSessionSheet(
    runner: RunnerViewModel,
    lectures: List<dev.attendanz.app.net.LectureDto>?,
    onShowQr: () -> Unit,
    onScheduleChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Opens fully: there is no half-open stop.
    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    val status by runner.broadcast.collectAsState()
    // A session starting from the sheet closes it, so the rep sees the live count.
    LaunchedEffect(Unit) {
        runner.broadcast.drop(1).collect { if (it is BroadcastStatus.Starting) onDismiss() }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(if (status is BroadcastStatus.Live) "Your session" else "Start a session", style = PageTitle)
            SessionStatus(runner, onShowQr)
            StartSession(runner, lectures, onScheduleChanged)
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }
}
