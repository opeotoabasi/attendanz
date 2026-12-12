package dev.attendanz.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import dev.attendanz.app.R
import dev.attendanz.app.device.DeviceState
import dev.attendanz.app.net.LectureDto

/** "Good evening, Ada": the Home tab's title. */
fun greeting(name: String?): String {
    val part = when (java.time.LocalTime.now(LAGOS).hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        else -> "Good evening"
    }
    return if (name.isNullOrBlank()) part else "$part, ${name.trim().split(" ").first()}"
}

/** Home: what to do now. The live session (reps), checking in, what is next, recent check-ins. */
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
    onActivity: () -> Unit,
) {
    val runs = klass.klass?.runs == true
    if (runs) {
        SessionStatus(runner, onShowQr)
        if (review.waiting > 0) ReviewRow(review.waiting, onReview)
    }
    if (!vm.me.isStudent) return
    val bound = vm.device is DeviceState.Bound
    if (vm.device != null && !bound) DeviceSection(vm)
    CheckinSection(checkin, home = vm, ready = bound, onScanQr = onScanQr)
    UpNext(klass.week)
    if (vm.consentCurrent && (photo.status == "none" || photo.status == "rejected")) {
        GroupCard {
            ListRow(
                title = if (photo.status == "rejected") "Take a new photo" else "Add your photo",
                subtitle = if (photo.status == "rejected") "Your last photo was not accepted." else "So your class rep can check your selfies.",
                leading = { IconBadge(R.drawable.ic_camera) },
                onClick = onTakePhoto,
            )
        }
    }
    CheckinHistory(checkin, limit = 3, onSeeAll = onActivity)
}

/** "3 waiting for you": a calm amber row that opens the review queue. */
@Composable
private fun ReviewRow(waiting: Int, onReview: () -> Unit) {
    GroupCard(border = App.colors.review.copy(alpha = 0.6f)) {
        ListRow(
            title = "Review",
            subtitle = "$waiting waiting for you",
            leading = {
                Box(Modifier.size(32.dp).clip(CircleShape).background(App.colors.reviewTint), contentAlignment = Alignment.Center) {
                    Text("$waiting", style = MaterialTheme.typography.labelMedium, color = App.colors.review)
                }
            },
            onClick = onReview,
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
    GroupLabel(if (happening) "Happening now" else "Next lecture")
    GroupCard {
        LectureRow(next, showDay = !happening)
    }
}

/** A lecture as a row: the time in a column, the course, and its status. */
@Composable
fun LectureRow(lec: LectureDto, showDay: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.width(52.dp)) {
            Text(clockTime(lec.startsAt), style = MaterialTheme.typography.titleMedium)
            Hint(if (showDay) dayLabel(lec.date).substringBefore(' ') else clockTime(lec.endsAt))
        }
        Column(Modifier.weight(1f)) {
            Text(lec.courseCode, style = MaterialTheme.typography.titleMedium)
            Hint(listOfNotNull(lec.courseTitle, lec.venue).joinToString(" · "))
        }
        when {
            lec.cancelled -> StatusPill("Cancelled", Status.REFUSED)
            lec.live -> StatusPill("Open", Status.PRESENT)
        }
    }
}

/** Timetable: this week's lectures, a group a day. */
@Composable
fun TimetableTab(klass: ClassViewModel) {
    val mine = klass.week?.filter { it.takes }
    if (mine.isNullOrEmpty()) {
        EmptyState(
            R.drawable.ic_calendar,
            "Nothing planned",
            "Your class rep sets the timetable.",
            action = { QuietButton(onClick = klass::refresh) { ButtonLabel("Refresh") } },
        )
        return
    }
    WeekSection(klass)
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
            Tile("Attendance", "Who came, PDF and CSV", R.drawable.ic_document, Modifier.weight(1f), onRegister)
            Tile(
                "Review",
                if (review.waiting > 0) "${review.waiting} waiting" else "Nothing waiting",
                R.drawable.ic_eye,
                Modifier.weight(1f),
                onReview,
                waiting = review.waiting,
            )
        }
    }
    ClassCard(klass, onManageClass)
}

/** The student's whole check-in history (from "See all" on Home). */
@Composable
fun ActivityScreen(checkin: CheckinViewModel, onBack: () -> Unit) {
    Page("Activity", onBack, subtitle = "Your recent check-ins") {
        CheckinHistory(checkin)
    }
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
        QuietSection("Your account") {
            NameRow(vm)
            vm.me.matricNo?.let {
                RowDivider()
                ListRow(title = it, subtitle = "Matric number")
            }
            RowDivider()
            ListRow(title = vm.me.email, subtitle = "Email")
        }
        if (vm.me.isStudent) {
            GroupLabel("This phone")
            DeviceSection(vm)
            GroupLabel("Your photo")
            PhotoSection(photo, consented = vm.consentCurrent, onTake = onTakePhoto)
        }
        extra()
        SignOutButton(onSignOut)
    }
}

@Composable
private fun SignOutButton(onSignOut: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.96f else 1f, spring(dampingRatio = 0.8f, stiffness = 800f), label = "out")
    Surface(
        onClick = onSignOut,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).scale(scale),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
        color = App.colors.refusedTint,
        contentColor = App.colors.refused,
        interactionSource = source,
    ) {
        Box(Modifier.padding(vertical = 15.dp), contentAlignment = Alignment.Center) {
            Text("Sign out", style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** A big tap target with an icon, a title and one line. Amber-edged when something waits. */
@Composable
fun Tile(title: String, detail: String, icon: Int, modifier: Modifier, onClick: () -> Unit, waiting: Int = 0) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.96f else 1f, spring(dampingRatio = 0.8f, stiffness = 800f), label = "tile")
    val c = App.colors
    Surface(
        onClick = onClick,
        modifier = modifier.scale(scale),
        shape = MaterialTheme.shapes.medium,
        color = c.surface,
        border = BorderStroke(1.dp, if (waiting > 0) c.review.copy(alpha = 0.6f) else c.hairline),
        interactionSource = source,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (waiting > 0) IconBadge(icon, tint = c.review, background = c.reviewTint) else IconBadge(icon)
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (waiting > 0) StatusPill(detail, Status.REVIEW) else Hint(detail)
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
        ListRow(
            title = vm.name ?: "No name yet",
            subtitle = "Name",
            trailing = { QuietButton(onClick = { draft = vm.name.orEmpty(); editing = true }) { ButtonLabel("Change name") } },
        )
        return
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LabeledField(
            "Your name, as class reps will see it",
            value = draft,
            onValueChange = { draft = it.take(100) },
            enabled = !saving,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryButton(onClick = {
                saving = true
                vm.rename(draft) { ok -> saving = false; if (ok) editing = false }
            }, enabled = !saving, modifier = Modifier.weight(1f)) { ButtonLabel("Save") }
            SecondaryButton(onClick = { editing = false }, enabled = !saving, modifier = Modifier.weight(1f)) { ButtonLabel("Cancel") }
        }
        ErrorText(vm.nameError)
    }
}
