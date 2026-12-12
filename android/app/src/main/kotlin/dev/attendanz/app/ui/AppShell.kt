package dev.attendanz.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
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
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.attendanz.app.R
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.net.LectureDto
import kotlinx.coroutines.flow.drop

/** The places of the app, in the floating island at the bottom: three for everyone. */
enum class Tab(val label: String, @param:DrawableRes val icon: Int) {
    TODAY("Today", R.drawable.ic_home),
    CLASS("Class", R.drawable.ic_users),
    HISTORY("History", R.drawable.ic_clock),
    ME("Me", R.drawable.ic_user),
}

/** Reps run a class; everyone else looks back at their check-ins there (reps find theirs on Today). */
fun tabsFor(runs: Boolean): List<Tab> = listOf(Tab.TODAY, if (runs) Tab.CLASS else Tab.HISTORY, Tab.ME)

/** Room left under the scrolling content so the island never covers the last card. */
val IslandClearance: Dp = 120.dp

/** The design's easing: things arrive fast and settle; they leave quietly. */
val EnterEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
val ExitEasing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

/**
 * The main screen: a fixed top bar (clear of the camera and the status icons), the current tab
 * scrolling beneath it, and the island floating over the bottom. Reps get the round Start
 * button beside the island, on its own, so the tabs never squeeze.
 */
@Composable
fun MainShell(
    tab: Tab,
    onTab: (Tab) -> Unit,
    name: String?,
    runs: Boolean,
    broadcast: BroadcastStatus,
    onStartSession: () -> Unit,
    content: @Composable ColumnScope.(Tab) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    AppBackground {
        Column(Modifier.fillMaxSize()) {
            TopBar(name, runs, onMe = if (tab == Tab.ME) null else { { onTab(Tab.ME) } })
            AnimatedContent(
                targetState = tab,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    if (reduced) {
                        fadeIn(tween(100)) togetherWith fadeOut(tween(100))
                    } else {
                        (fadeIn(tween(220, easing = EnterEasing)) + slideInHorizontally(tween(220, easing = EnterEasing)) { if (forward) 48 else -48 }) togetherWith
                            fadeOut(tween(120, easing = ExitEasing))
                    }
                },
                modifier = Modifier.weight(1f),
                label = "tab",
            ) { shown ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Spacer(Modifier.height(4.dp))
                    content(shown)
                    Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(IslandClearance))
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassIsland(tabsFor(runs), tab, onTab)
            if (runs) StartButton(live = broadcast is BroadcastStatus.Live, onClick = onStartSession)
        }
    }
}

/** The name of the app, and who is signed in. Never under the status bar. */
@Composable
private fun TopBar(name: String?, runs: Boolean, onMe: (() -> Unit)?) {
    val c = App.colors
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp).height(48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Wordmark(Modifier.weight(1f))
        if (runs) {
            Box(Modifier.border(1.dp, c.ink, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp)) { Mono("Class rep", color = c.ink, caps = true, size = 12.sp) }
        }
        if (onMe != null) {
            Surface(onClick = onMe, shape = CircleShape, color = c.ink, contentColor = c.page, modifier = Modifier.size(48.dp).semantics { contentDescription = "Me" }) {
                Box(contentAlignment = Alignment.Center) { Mono(initials(name), color = c.page, size = 14.sp) }
            }
        }
    }
}

/** An orange square and the app's name: the whole logo. */
@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(12.dp).background(App.colors.signal))
        Text("attendanz", style = MaterialTheme.typography.titleLarge, maxLines = 1)
    }
}

/** A round white button holding one icon, with a hairline: settings, back. */
@Composable
fun GlassIconButton(@DrawableRes icon: Int, description: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.88f else 1f, spring(dampingRatio = 0.5f, stiffness = 800f), label = "icon")
    Box(
        Modifier
            .size(48.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(App.colors.surface)
            .border(1.dp, App.colors.hairline, CircleShape)
            .clickable(source, indication = null, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = App.colors.ink)
    }
}

/**
 * Frosted glass for the island: a see-through fill brighter at the top, a bright rim fading to
 * a faint edge, and a soft shadow so it floats. No blur: budget phones pay dearly for it.
 */
@Composable
fun Modifier.glass(shape: Shape, elevation: Dp = 18.dp): Modifier {
    val c = App.colors
    return this
        .shadow(elevation, shape, ambientColor = c.ink.copy(alpha = 0.16f), spotColor = c.ink.copy(alpha = 0.16f))
        .clip(shape)
        .background(c.hero.copy(alpha = 0.95f))
        .border(1.dp, c.heroLine.copy(alpha = 0.7f), shape)
}

private val ItemWidth = 80.dp

/**
 * The floating island. The tint behind the chosen tab moves like a drop of liquid: its leading
 * edge sets off first and the trailing edge catches up, so it stretches on the way and settles
 * round. With animations off, it fades between tabs instead of travelling.
 */
@Composable
private fun GlassIsland(tabs: List<Tab>, tab: Tab, onTab: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val index = tabs.indexOf(tab).coerceAtLeast(0)
    val last = remember { mutableIntStateOf(index) }
    val right = index >= last.intValue
    SideEffect { last.intValue = index }
    val reduced = LocalReducedMotion.current
    val fast = spring<Dp>(dampingRatio = 0.75f, stiffness = 700f)
    val slow = spring<Dp>(dampingRatio = 0.8f, stiffness = 230f)
    val target = ItemWidth * index
    val start by animateDpAsState(target, if (reduced) tween(0) else if (right) slow else fast, label = "start")
    val end by animateDpAsState(target + ItemWidth, if (reduced) tween(0) else if (right) fast else slow, label = "end")

    Box(modifier.glass(RoundedCornerShape(34.dp)).padding(6.dp)) {
        Box(
            Modifier
                .offset { IntOffset(start.roundToPx(), 0) }
                .width(end - start)
                .height(56.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(App.colors.onHero),
        )
        Row { tabs.forEach { t -> IslandItem(t, t == tab) { onTab(t) } } }
    }
}

@Composable
private fun IslandItem(tab: Tab, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.88f else 1f, spring(dampingRatio = 0.5f, stiffness = 800f), label = "item")
    val color by animateColorAsState(if (selected) Color(0xFF15151A) else App.colors.heroSoft, tween(220), label = "itemColor")
    Column(
        Modifier
            .width(ItemWidth)
            .height(56.dp)
            .scale(scale)
            .clickable(source, indication = null, onClick = onClick)
            .semantics { contentDescription = tab.label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(tab.icon), contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Text(tab.label, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1, softWrap = false)
    }
}

/**
 * The rep's round Start button, set beside the island, never inside it. While a session is
 * live its rings pulse (1200 ms), it reads Live, and it opens the live screen.
 */
@Composable
private fun StartButton(live: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val scale by animateFloatAsState(if (pressed && !reduced) 0.9f else 1f, spring(dampingRatio = 0.55f, stiffness = 300f), label = "start")
    val c = App.colors
    val color = c.signal
    val pulse by if (live && !reduced) {
        rememberInfiniteTransition(label = "live").animateFloat(0f, 1f, infiniteRepeatable(tween(1200)), label = "pulse")
    } else {
        remember { mutableFloatStateOf(0f) }
    }
    Box(Modifier.size(68.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(68.dp).drawBehind {
                if (live) {
                    val r = size.minDimension / 2
                    drawCircle(color.copy(alpha = 0.35f * (1 - pulse)), r * (0.84f + 0.16f * pulse), Offset(size.width / 2, size.height / 2), style = Stroke(2.dp.toPx()))
                }
            },
        )
        Surface(
            onClick = onClick,
            modifier = Modifier.size(60.dp).scale(scale).semantics { contentDescription = if (live) "Live session" else "Start session" },
            shape = CircleShape,
            color = color,
            contentColor = c.onSignal,
            shadowElevation = 8.dp,
            interactionSource = source,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                AnimatedContent(live, transitionSpec = { scaleIn(tween(220)) togetherWith scaleOut(tween(120)) }, label = "startIcon") { isLive ->
                    Icon(painterResource(if (isLive) R.drawable.ic_broadcast else R.drawable.ic_add), null, Modifier.size(22.dp))
                }
                Text(if (live) "Live" else "Start", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** A sheet that slides up over a fading scrim: 28dp top corners, page colour. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val state = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = App.colors.page,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        scrimColor = Color.Black.copy(alpha = 0.52f),
        content = content,
    )
}

/** The sheet behind Start: the live session if any, then everything to start one. */
@Composable
fun StartSessionSheet(
    runner: RunnerViewModel,
    lectures: List<LectureDto>?,
    onScheduleChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val status by runner.broadcast.collectAsState()
    // A session starting from the sheet closes it, so the rep sees the live count.
    LaunchedEffect(Unit) {
        runner.broadcast.drop(1).collect { if (it is BroadcastStatus.Starting) onDismiss() }
    }
    AppSheet(onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (status is BroadcastStatus.Live) "Your session" else "New session", Modifier.weight(1f), style = PageTitle)
                AnimatedVisibility(runner.offline) { StatusPill("Offline", Status.WAITING, icon = R.drawable.ic_wifi_off) }
            }
            SessionStatus(runner, onOpen = onDismiss)
            StartSession(runner, lectures, onScheduleChanged)
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }
}
