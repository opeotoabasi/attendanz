package dev.attendanz.app.ui

import androidx.compose.runtime.LaunchedEffect
import dev.attendanz.app.sound.SoundPermissions
import dev.attendanz.app.net.MyCourseDto
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.Manifest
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
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.device.DeviceState
import dev.attendanz.app.net.LectureDto

/** "Evening, Ada.": the top of Today. */
fun greeting(name: String?): String {
    val part = when (java.time.LocalTime.now(LAGOS).hour) {
        in 5..11 -> "Morning"
        in 12..16 -> "Afternoon"
        else -> "Evening"
    }
    return if (name.isNullOrBlank()) "$part." else "$part, ${firstName(name)}."
}

/** Today: the one thing to do now on black, then the semester and what is next. */
@Composable
fun TodayTab(
    vm: HomeViewModel,
    runner: RunnerViewModel,
    checkin: CheckinViewModel,
    klass: ClassViewModel,
    photo: PhotoViewModel,
    review: ReviewViewModel,
    notices: NoticesViewModel,
    onFind: (FindMode) -> Unit,
    onScanQr: () -> Unit,
    onLive: () -> Unit,
    onReview: () -> Unit,
    onTakePhoto: () -> Unit,
    onWeek: () -> Unit,
    onWaiting: () -> Unit,
    onHistory: () -> Unit,
    onStart: () -> Unit,
    planBanner: @Composable () -> Unit = {},
    demoCard: @Composable () -> Unit = {},
) {
    val runs = klass.klass?.runs == true
    Column {
        Mono(java.time.LocalDate.now(LAGOS).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.UK)), caps = true, size = 14.sp)
        Text(greeting(vm.name), style = PageTitle)
    }
    demoCard()
    val broadcast by runner.broadcast.collectAsState()
    if (runs) {
        SessionStatus(runner, onOpen = onLive)
        if (broadcast !is BroadcastStatus.Live && broadcast !is BroadcastStatus.Starting) StartHero(onStart)
        if (review.waiting > 0) ReviewRow(review.waiting, onReview)
    }
    if (!vm.me.isStudent) return
    if (vm.waitingForRep) {
        Notice(
            "Your class rep has to approve your matric number. You can check in after that.",
            NoticeKind.INFO,
            title = "Waiting for your class rep.",
            action = { QuietButton(onClick = vm::refresh) { ButtonLabel("Check again") } },
        )
        return
    }
    val bound = vm.device is DeviceState.Bound
    if (vm.device != null && !bound) DeviceSection(vm)
    planBanner()
    if (!vm.me.demo && vm.consentCurrent && (photo.status == "none" || photo.status == "rejected")) PhotoPrompt(photo.status == "rejected", onTakePhoto)
    val records by checkin.recent.collectAsState()
    val open = checkin.sessions?.firstOrNull { s -> !s.checkedIn && records.none { it.sessionId == s.sessionId } } ?: checkin.sessions?.firstOrNull()
    val lecture = klass.week?.firstOrNull { it.sessionId != null && it.sessionId == open?.sessionId }
    val mine = records.firstOrNull { open != null && it.sessionId == open.sessionId && it.status != null && it.status != "rejected" }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) onScanQr() else checkin.say("Without the camera permission you cannot scan the QR code.")
    }
    val context = LocalContext.current
    val mineLive = (broadcast as? BroadcastStatus.Live)?.sessionId
    if (!runs || (open != null && open.sessionId != mineLive)) CheckinHero(
        ready = bound,
        offline = checkin.sessions == null,
        code = open?.courseCode?.uppercase(),
        title = open?.courseTitle,
        detail = lecture?.let { listOfNotNull(it.venue, "${clockTime(it.startsAt)}–${clockTime(it.endsAt)}").joinToString(" · ") },
        until = open?.let {
            val left = epochMillis(it.expiresAt) - runner.serverNowFrom(ticking(1_000))
            if (left <= 0) LaunchedEffect(it.sessionId) { checkin.refreshToday() }
            if (left < 3_600_000) "closes in ${clockLeft(left)}" else "until ${clockTime(it.expiresAt)}"
        },
        checkedInAt = mine?.let { millisClock(it.createdAtMillis) } ?: open?.takeIf { it.checkedIn }?.myCheckinAt?.let { clockTime(it) },
        toReview = (open?.myStatus ?: mine?.status) == "pending_review",
        onCheckIn = { onFind(FindMode.AUTO) },
        onBluetooth = { onFind(FindMode.BLUETOOTH) },
        onSound = { onFind(FindMode.SOUND) },
        onQr = { if (SoundPermissions.hasCamera(context)) onScanQr() else camera.launch(Manifest.permission.CAMERA) },
    )
    if (!vm.consentCurrent) Reconsent(vm)
    val waiting by checkin.waiting.collectAsState()
    if (waiting > 0) {
        Notice(
            if (waiting == 1) "1 check-in is waiting to send." else "$waiting check-ins are waiting to send.",
            NoticeKind.INFO,
            icon = R.drawable.ic_upload,
            action = { QuietButton(onClick = onWaiting) { ButtonLabel("See") } },
        )
    }
    ErrorText(checkin.error)
    NoticesCard(notices)
    SemesterCards(checkin.semester)
    UpNext(klass.week, onWeek)
    if (runs) CheckinHistory(checkin, limit = 3, onSeeAll = onHistory)
}

/** The rep's main button: take attendance. */
@Composable
fun StartHero(onStart: () -> Unit) {
    val c = App.colors
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = c.hero, contentColor = c.onHero) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Mono("Your class", color = c.onHero, caps = true)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Class starting?", style = MaterialTheme.typography.titleLarge)
                Text("Start attendance and your classmates can check in.", style = MaterialTheme.typography.bodyLarge, color = c.heroSoft)
            }
            PrimaryButton(onClick = onStart, modifier = Modifier.fillMaxWidth()) {
                Text("Start attendance", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Icon(painterResource(R.drawable.ic_arrow_right), null, Modifier.padding(end = 8.dp).size(22.dp))
            }
        }
    }
}

/** Asks for the enrolment photo at the top of the page until it is done. */
@Composable
fun PhotoPrompt(rejected: Boolean, onTake: () -> Unit) {
    GroupCard(border = App.colors.signal) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                IconBadge(R.drawable.ic_camera)
                Column(Modifier.weight(1f)) {
                    Text(if (rejected) "Take a new photo" else "Add your photo", style = MaterialTheme.typography.titleMedium)
                    Hint(if (rejected) "Your last photo was not accepted." else "So your class rep can check your selfies.")
                }
            }
            PrimaryButton(onClick = onTake, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Take photo") }
        }
    }
}

/**
 * The black card: the session open now with its orange Check in. With nothing open, or no
 * internet to know, it still offers to look, because the room is what counts.
 */
@Composable
fun CheckinHero(
    ready: Boolean,
    offline: Boolean,
    code: String?,
    title: String?,
    detail: String?,
    until: String?,
    checkedInAt: String?,
    toReview: Boolean,
    onCheckIn: () -> Unit,
    onBluetooth: () -> Unit,
    onSound: () -> Unit,
    onQr: () -> Unit,
) {
    val c = App.colors
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = c.hero, contentColor = c.onHero) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiveDot(on = code != null)
                Mono(if (code != null) "Session open" else if (offline) "No internet" else "Nothing open", Modifier.weight(1f), color = c.onHero, caps = true)
                if (until != null) Mono(until, color = c.heroSoft)
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    code ?: if (offline) "In a lecture?" else "No class right now.",
                    style = if (code != null) MaterialTheme.typography.displaySmall.copy(fontSize = 42.sp, lineHeight = 46.sp) else MaterialTheme.typography.titleLarge,
                )
                Text(
                    title ?: if (offline) "You can still check in. It sends when you are back online." else "When your class rep starts taking attendance, it shows here.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (title != null) c.onHero else c.heroSoft,
                )
                if (detail != null) Mono(detail, color = c.heroSoft)
            }
            if (checkedInAt != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatusPill(if (toReview) "To be reviewed" else "You're in", if (toReview) Status.REVIEW else Status.PRESENT)
                    Mono("since $checkedInAt", color = c.heroSoft)
                }
                return@Column
            }
            PrimaryButton(onClick = onCheckIn, enabled = ready, modifier = Modifier.fillMaxWidth()) {
                Text(if (code != null) "Check in" else "Look for my class", Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Icon(painterResource(R.drawable.ic_arrow_right), null, Modifier.padding(end = 8.dp).size(22.dp))
            }
            if (ready) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HeroChip(R.drawable.ic_bluetooth, "Bluetooth", Modifier.weight(1.45f), onBluetooth)
                    HeroChip(R.drawable.ic_wave, "Sound", Modifier.weight(1.15f), onSound)
                    HeroChip(R.drawable.ic_qr, "QR", Modifier.weight(0.9f), onQr)
                }
                Text("Check in listens for Bluetooth and sound together.", style = MaterialTheme.typography.bodySmall, color = c.heroSoft)
            } else {
                Text("Set up this phone first.", style = MaterialTheme.typography.bodySmall, color = c.heroSoft)
            }
        }
    }
}

@Composable
private fun HeroChip(icon: Int, text: String, modifier: Modifier, onClick: () -> Unit) {
    val c = App.colors
    Surface(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(50), color = Color.Transparent, contentColor = c.onHero, border = BorderStroke(1.dp, c.heroLine)) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Icon(painterResource(icon), null, Modifier.size(17.dp))
            CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyMedium) { ButtonLabel(text) }
        }
    }
}

/** Below this the figure turns orange: many universities ask for 75% before an exam. */
private const val LOW_PERCENT = 75

/** Each course's attendance so far, one to a line. Nothing until a class has been held. */
@Composable
fun SemesterCards(courses: List<MyCourseDto>) {
    val held = courses.filter { it.percent != null }
    if (held.isEmpty()) return
    val c = App.colors
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("This semester", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (held.any { it.percent!! < LOW_PERCENT }) Hint("orange is below $LOW_PERCENT%")
    }
    GroupCard {
        held.forEachIndexed { i, m ->
            if (i > 0) RowDivider()
            val low = m.percent!! < LOW_PERCENT
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Mono(m.code.uppercase(), color = if (low) c.signalText else c.ink, size = 15.sp)
                        Hint("${m.present} of ${m.held} classes")
                    }
                    Text("${m.percent}%", style = MaterialTheme.typography.titleLarge, color = if (low) c.signalText else c.ink)
                }
                Progress(m.percent!! / 100f, color = if (low) c.signal else c.ink)
            }
        }
    }
}

/** "3 waiting for you": a calm row that opens the review queue. */
@Composable
private fun ReviewRow(waiting: Int, onReview: () -> Unit) {
    GroupCard(border = App.colors.review.copy(alpha = 0.6f)) {
        ListRow(
            title = "Review",
            subtitle = "$waiting waiting for you",
            leading = { IconBadge(R.drawable.ic_eye, tint = App.colors.review, background = App.colors.reviewTint) },
            onClick = onReview,
        )
    }
}

/** The lecture happening now, or the next one; a tap opens the week. */
@Composable
private fun UpNext(week: List<LectureDto>?, onWeek: () -> Unit) {
    val now = System.currentTimeMillis()
    val next = week.orEmpty().filter { it.takes && !it.cancelled && epochMillis(it.endsAt) > now }.minByOrNull { epochMillis(it.startsAt) }
    if (next == null) {
        GroupCard { ListRow("This week", subtitle = "Your timetable", leading = { IconBadge(R.drawable.ic_calendar) }, onClick = onWeek) }
        return
    }
    UpNextRow(next, happening = epochMillis(next.startsAt) <= now, onWeek)
}

@Composable
fun UpNextRow(next: LectureDto, happening: Boolean, onWeek: () -> Unit) {
    GroupCard {
        ListRow(
            title = (if (happening) "Now · " else "Up next · ") + next.courseCode,
            subtitle = listOfNotNull(next.courseTitle, next.venue).joinToString(" · "),
            leading = {
                Column(Modifier.width(54.dp)) {
                    Mono(clockTime(next.startsAt), color = App.colors.ink, size = 16.sp)
                    if (!happening && next.date != todayInLagos().toString()) Hint(dayLabel(next.date).substringBefore(' '))
                }
            },
            onClick = onWeek,
        )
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

/** This week's lectures, a group a day. */
@Composable
fun TimetableScreen(klass: ClassViewModel, onBack: () -> Unit) {
    Page("This week", onBack) { Timetable(klass) }
}

@Composable
private fun Timetable(klass: ClassViewModel) {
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
    onLive: () -> Unit,
    onManageClass: () -> Unit,
    onRegister: () -> Unit,
    onReview: () -> Unit,
    demo: Boolean = false,
) {
    val runs = klass.klass?.runs == true
    Text("Class", style = PageTitle)
    if (runs) {
        SessionStatus(runner, onOpen = onLive)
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
    val asking = klass.klass?.takeIf { it.runs }?.joinRequests ?: 0
    if (asking > 0) {
        GroupCard {
            ListRow(
                title = "Waiting to join",
                subtitle = if (asking == 1) "1 person asks to join your class" else "$asking people ask to join your class",
                onClick = onManageClass,
            )
        }
    }
    ClassCard(klass, onManageClass, demo)
}

/** Every check-in from this phone, newest first. */
@Composable
fun HistoryScreen(checkin: CheckinViewModel, onBack: () -> Unit) {
    Page("History", onBack) { CheckinHistory(checkin) }
}

/** History, as a student's tab. */
@Composable
fun HistoryTab(checkin: CheckinViewModel) {
    Text("History", style = PageTitle)
    SemesterCards(checkin.semester)
    CheckinHistory(checkin)
}

/** Me: the account, the class, this phone, the photo, and the way to Settings. */
@Composable
fun MeTab(
    vm: HomeViewModel,
    klass: ClassViewModel,
    photo: PhotoViewModel,
    onWeek: () -> Unit,
    onTakePhoto: () -> Unit,
    onSettings: () -> Unit,
    onSignOut: () -> Unit,
) {
    Text("Me", style = PageTitle)
    GroupCard {
        NameRow(vm)
        vm.me.matricNo?.let {
            RowDivider()
            ListRow(title = it, subtitle = "Matric number")
        }
        RowDivider()
        ListRow(title = vm.me.email, subtitle = "Email")
    }
    if (vm.me.isStudent) {
        GroupCard { ListRow("This week", subtitle = "Your timetable", leading = { IconBadge(R.drawable.ic_calendar) }, onClick = onWeek) }
        if (klass.klass?.runs != true) {
            GroupLabel("Your class")
            ClassCard(klass, onManage = {}, demo = vm.me.demo)
        }
        GroupLabel("This phone")
        DeviceSection(vm)
        if (!vm.me.demo) {
            GroupLabel("Your photo")
            PhotoSection(photo, consented = vm.consentCurrent, onTake = onTakePhoto)
        }
    }
    GroupCard { ListRow("Settings", subtitle = "Appearance, privacy and help", leading = { IconBadge(R.drawable.ic_settings) }, onClick = onSettings) }
    SignOutButton(onSignOut)
}

@Composable
private fun SignOutButton(onSignOut: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !LocalReducedMotion.current) 0.96f else 1f, spring(dampingRatio = 0.8f, stiffness = 800f), label = "out")
    Surface(
        onClick = onSignOut,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).scale(scale),
        shape = ButtonShape,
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
