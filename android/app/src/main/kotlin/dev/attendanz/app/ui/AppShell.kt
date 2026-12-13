package dev.attendanz.app.ui

import kotlinx.coroutines.flow.filterNotNull
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Size
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
 * The main screen: a fixed top bar (clear of the camera and the status icons), the tabs side by
 * side beneath it (swipe, or tap the island), each scrolling on its own, and the island floating over the bottom. Reps get a round button
 * beside the island, on its own, so the tabs never squeeze.
 */
@Composable
fun MainShell(
    tab: Tab,
    onTab: (Tab) -> Unit,
    name: String?,
    runs: Boolean,
    broadcast: BroadcastStatus,
    onRound: () -> Unit,
    content: @Composable ColumnScope.(Tab) -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val tabs = tabsFor(runs)
    val index = tabs.indexOf(tab).coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = index) { tabs.size }
    val choose by rememberUpdatedState(onTab)
    val places by rememberUpdatedState(tabs)
    // A tap moves the pages; a swipe moves them first, and the tab follows once they rest.
    LaunchedEffect(index) {
        if (pager.currentPage != index) if (reduced) pager.scrollToPage(index) else pager.animateScrollToPage(index, animationSpec = tween(320, easing = EnterEasing))
    }
    LaunchedEffect(pager) {
        snapshotFlow { if (pager.isScrollInProgress) null else pager.currentPage }.drop(1).filterNotNull().collect { choose(places[it]) }
    }
    AppBackground {
        Column(Modifier.fillMaxSize()) {
            TopBar(name, runs, onMe = if (tab == Tab.ME) null else { { onTab(Tab.ME) } })
            // The neighbour is kept ready, so the first swipe does not stumble.
            HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 1, verticalAlignment = Alignment.Top, key = { tabs[it] }) { page ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Spacer(Modifier.height(4.dp))
                    content(tabs[page])
                    Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars).height(IslandClearance))
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassIsland(tabs, pager.currentPage, at = { pager.currentPage + pager.currentPageOffsetFraction }, onTab)
            if (runs) RoundButton(live = broadcast is BroadcastStatus.Live, onClick = onRound)
        }
    }
}

/** The name of the app, and who is signed in. Never under the status bar. */
@Composable
private fun TopBar(name: String?, runs: Boolean, onMe: (() -> Unit)?) {
    val c = App.colors
    Row(
        Modifier.fillMaxWidth().topClearance().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp).height(48.dp),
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

/**
 * The logo: the radar's ring open at one corner, the rep's square in the middle, and a student
 * found in the gap. The same drawing as ic_launcher_foreground and ic_notice.
 */
@Composable
fun LogoMark(modifier: Modifier = Modifier) {
    val c = App.colors
    Box(
        modifier.drawBehind {
            val u = size.minDimension / 60f // the mark is 60 units across
            val ring = 27f * u
            drawArc(c.ink, 0f, 270f, false, Offset(center.x - ring, center.y - ring), Size(2 * ring, 2 * ring), style = Stroke(6f * u, cap = StrokeCap.Round))
            drawRect(c.signal, Offset(center.x - 10f * u, center.y - 10f * u), Size(20f * u, 20f * u))
            drawCircle(c.signal, 6.5f * u, Offset(center.x + 20f * u, center.y - 20f * u))
        },
    )
}

/** The logo and the app's name. */
@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LogoMark(Modifier.size(24.dp))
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
 * Where the island's highlight starts and ends, in tabs, when the pages stand at [at] (0 is the
 * first, 0.5 halfway to the second). Like a drop of liquid, its leading edge runs ahead and its
 * trailing edge catches up, so it stretches on the way and is round again on arrival.
 */
fun dropAt(at: Float): Pair<Float, Float> {
    val from = kotlin.math.floor(at)
    val f = at - from
    return (from + f * f) to (from + 1 + f * (2 - f))
}

/** The floating island. Its highlight follows the pages, so it moves with the finger. */
@Composable
private fun GlassIsland(tabs: List<Tab>, nearest: Int, at: () -> Float, onTab: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val color = App.colors.onHero
    Box(modifier.glass(RoundedCornerShape(34.dp)).padding(6.dp)) {
        Row(
            Modifier.drawBehind {
                val (start, end) = dropAt(at().coerceIn(0f, tabs.size - 1f))
                val item = ItemWidth.toPx()
                drawRoundRect(color, Offset(start * item, 0f), Size((end - start) * item, size.height), CornerRadius(28.dp.toPx()))
            },
        ) { tabs.forEachIndexed { i, t -> IslandItem(t, i == nearest) { onTab(t) } } }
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
 * The rep's round button, set beside the island, never inside it: find my class. While the rep's
 * own session is live its rings pulse (1200 ms), it reads Live, and it opens the live screen.
 */
@Composable
private fun RoundButton(live: Boolean, onClick: () -> Unit) {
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
            modifier = Modifier.size(60.dp).scale(scale).semantics { contentDescription = if (live) "Live session" else "Find my class" },
            shape = CircleShape,
            color = color,
            contentColor = c.onSignal,
            shadowElevation = 8.dp,
            interactionSource = source,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                AnimatedContent(live, transitionSpec = { scaleIn(tween(220)) togetherWith scaleOut(tween(120)) }, label = "startIcon") { isLive ->
                    Icon(painterResource(if (isLive) R.drawable.ic_broadcast else R.drawable.ic_wave), null, Modifier.size(22.dp))
                }
                Text(if (live) "Live" else "Find", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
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

/** The sheet behind Start attendance: the live session if any, then everything to start one. */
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
