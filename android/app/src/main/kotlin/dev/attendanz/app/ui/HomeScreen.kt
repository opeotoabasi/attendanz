package dev.attendanz.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.unit.dp
import dev.attendanz.app.device.DeviceState
import dev.attendanz.app.net.LectureDto

/** "Good morning, Ada": the Home tab's title. */
fun greeting(name: String?): String {
    val part = when (java.time.LocalTime.now(LAGOS).hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }
    return if (name.isNullOrBlank()) part else "$part, ${name.trim().split(" ").first()}"
}

/** Home: what to do now. The live session (reps), checking in, what is next. */
@Composable
fun HomeTab(
    vm: HomeViewModel,
    runner: RunnerViewModel,
    checkin: CheckinViewModel,
    klass: ClassViewModel,
    photo: PhotoViewModel,
    review: ReviewViewModel,
    onShowQr: () -> Unit,
    onScanQr: () -> Unit,
    onReview: () -> Unit,
    onTakePhoto: () -> Unit,
) {
    val runs = klass.klass?.runs == true
    if (runs) SessionStatus(runner, onShowQr)
    if (runs && review.waiting > 0) {
        Tile("Review", "${review.waiting} waiting for you", Modifier, onReview, highlighted = true)
    }
    if (!vm.me.isStudent) return
    val bound = vm.device is DeviceState.Bound
    if (vm.device != null && !bound) DeviceSection(vm)
    CheckinSection(checkin, home = vm, ready = bound, onScanQr = onScanQr)
    UpNext(klass.week)
    if (vm.consentCurrent && (photo.status == "none" || photo.status == "rejected")) {
        Tile(
            "Add your photo",
            if (photo.status == "rejected") "Your last photo was not accepted. Take another." else "So your class rep can check your selfies.",
            Modifier,
            onTakePhoto,
        )
    }
}

/** The lecture happening now, or the next one this week. */
@Composable
private fun UpNext(week: List<LectureDto>?) {
    val now = System.currentTimeMillis()
    val next = week.orEmpty()
        .filter { it.takes && !it.cancelled && epochMillis(it.endsAt) > now }
        .minByOrNull { epochMillis(it.startsAt) } ?: return
    val happening = epochMillis(next.startsAt) <= now
    Section(if (happening) "Happening now" else "Next lecture") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(clockTime(next.startsAt), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
                Hint(if (next.date == todayInLagos().toString()) "today" else dayLabel(next.date))
            }
            Column(Modifier.weight(1f)) {
                Text("${next.courseCode} · ${next.courseTitle}", style = MaterialTheme.typography.titleSmall)
                Hint(listOfNotNull("until ${clockTime(next.endsAt)}", next.venue).joinToString(", "))
            }
            if (next.live) Pill("Open", Leaf)
        }
    }
}

/** Timetable: this week's lectures. */
@Composable
fun TimetableTab(klass: ClassViewModel) {
    if (klass.week == null) {
        Section("This week") { Hint("Your lectures appear here once your class rep has set the timetable.") }
    } else {
        WeekSection(klass)
    }
}

/** Class: the class, and for reps the register, review and management. */
@Composable
fun ClassTab(
    klass: ClassViewModel,
    runner: RunnerViewModel,
    review: ReviewViewModel,
    onShowQr: () -> Unit,
    onManageClass: () -> Unit,
    onRegister: () -> Unit,
    onReview: () -> Unit,
) {
    val runs = klass.klass?.runs == true
    if (runs) {
        SessionStatus(runner, onShowQr)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("Attendance", "Who came, and CSV files", Modifier.weight(1f), onRegister)
            Tile(
                "Review",
                if (review.waiting > 0) "${review.waiting} waiting" else "Nothing waiting",
                Modifier.weight(1f),
                onReview,
                highlighted = review.waiting > 0,
            )
        }
    }
    ClassCard(klass, onManageClass)
}

/** Activity: the student's own check-ins. */
@Composable
fun ActivityTab(checkin: CheckinViewModel) {
    CheckinHistory(checkin)
}

/** Settings: the account, this phone, the photo, and testing tools. */
@Composable
fun SettingsScreen(
    vm: HomeViewModel,
    photo: PhotoViewModel,
    onTakePhoto: () -> Unit,
    onSignOut: () -> Unit,
    onBack: () -> Unit,
    extra: @Composable () -> Unit,
) {
    Page("Settings", onBack) {
        Section("Your account") {
            NameRow(vm)
            Hint(vm.me.email)
            vm.me.matricNo?.let { Hint("Matric number $it") }
        }
        if (vm.me.isStudent) {
            DeviceSection(vm)
            PhotoSection(photo, consented = vm.consentCurrent, onTake = onTakePhoto)
        }
        extra()
        SecondaryButton(onClick = onSignOut, modifier = Modifier.padding(top = 8.dp)) { Text("Sign out") }
    }
}

/** A big tap target: a title and one line of detail. Filled blue when it needs attention. */
@Composable
fun Tile(title: String, detail: String, modifier: Modifier, onClick: () -> Unit, highlighted: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.96f else 1f, spring(dampingRatio = 0.5f), label = "tile")
    Surface(
        onClick = onClick,
        modifier = modifier.scale(scale),
        shape = MaterialTheme.shapes.large,
        color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (highlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = if (highlighted) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
