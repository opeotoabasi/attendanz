package dev.attendanz.app.ui

import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.attendanz.app.device.DeviceState

@Composable
fun HomeScreen(
    vm: HomeViewModel,
    runner: RunnerViewModel,
    checkin: CheckinViewModel,
    klass: ClassViewModel,
    onManageClass: () -> Unit,
    onShowQr: () -> Unit,
    onScanQr: () -> Unit,
    onSignOut: () -> Unit,
    photo: PhotoViewModel,
    review: ReviewViewModel,
    onRegister: () -> Unit,
    onReview: () -> Unit,
    onTakePhoto: () -> Unit,
    extra: @Composable () -> Unit = {},
) {
    val me = vm.me
    LifecycleResumeEffect(Unit) {
        klass.refreshIfStale()
        onPauseOrDispose {}
    }
    // Made an assistant rep since the app started: load the courses they now run.
    val runs = klass.klass?.runs == true
    LaunchedEffect(runs) {
        if (runs) {
            runner.refresh()
            review.load()
        }
    }
    LaunchedEffect(Unit) { if (me.isStudent) photo.load() }
    AppBackground {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Greeting(vm.name, me.matricNo ?: me.email, klass.klass?.name)
        if (klass.klass?.runs == true) {
            RunnerSection(runner, klass.week, onShowQr) {
                klass.refreshSchedule()
                runner.refresh()
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("Attendance", "Who came, and CSV files", Modifier.weight(1f), onRegister)
                Tile(
                    "Review",
                    if (review.waiting > 0) "${review.waiting} waiting for you" else "Nothing waiting",
                    Modifier.weight(1f),
                    onReview,
                    badge = review.waiting,
                )
            }
        }
        if (me.isStudent) {
            CheckinSection(checkin, home = vm, ready = vm.device is DeviceState.Bound, onScanQr = onScanQr)
            WeekSection(klass)
            ClassCard(klass, onManageClass)
            DeviceSection(vm)
            PhotoSection(photo, consented = vm.consentCurrent, onTake = onTakePhoto)
        }
        QuietSection("Your account") {
            NameRow(vm)
            Hint(me.email)
            me.matricNo?.let { Hint("Matric number $it") }
            QuietButton(onClick = onSignOut) { Text("Sign out") }
        }
        extra()
        Spacer(Modifier.height(24.dp))
    }
    }
}

/** "Good morning, Ada", the class, and a round initial: who is signed in, at a glance. */
@Composable
private fun Greeting(name: String?, detail: String, className: String?) {
    val hour = java.time.LocalTime.now(LAGOS).hour
    val part = when (hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                (name?.firstOrNull() ?: '?').uppercase(),
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(if (name != null) "$part, $name" else part, style = MaterialTheme.typography.headlineSmall)
            Hint(listOfNotNull(className, detail).joinToString("  ·  "))
        }
    }
}

/** A big tap target for the rep's two daily jobs. */
@Composable
private fun Tile(title: String, detail: String, modifier: Modifier, onClick: () -> Unit, badge: Int = 0) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.96f else 1f, spring(dampingRatio = 0.5f), label = "tile")
    Surface(
        onClick = onClick,
        modifier = modifier.scale(scale),
        shape = MaterialTheme.shapes.large,
        color = if (badge > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (badge > 0) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = if (badge > 0) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        interactionSource = source,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = LocalContentColor.current.copy(alpha = 0.8f))
        }
    }
}

/** The name lecturers and class reps see. Suggested from the email; the person may change it. */
@Composable
private fun NameRow(vm: HomeViewModel) {
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    if (!editing) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(vm.name ?: "No name yet", style = MaterialTheme.typography.titleMedium)
            QuietButton(onClick = { draft = vm.name.orEmpty(); editing = true }) { Text("Change name") }
        }
        return
    }
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it.take(100) },
        label = { Text("Your name, as lecturers and class reps will see it") },
        singleLine = true,
        enabled = !saving,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton(onClick = {
            saving = true
            vm.rename(draft) { ok -> saving = false; if (ok) editing = false }
        }, enabled = !saving) { Text("Save") }
        QuietButton(onClick = { editing = false }, enabled = !saving) { Text("Cancel") }
    }
    ErrorText(vm.nameError)
}
