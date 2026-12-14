package dev.attendanz.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.attendanz.app.R
import dev.attendanz.app.net.ArrivalDto
import dev.attendanz.app.net.MyCourseDto
import dev.attendanz.app.net.MyPlanDto
import dev.attendanz.app.net.PlanOptionDto
import dev.attendanz.app.net.TransferDto
import dev.attendanz.app.net.BankDto
import dev.attendanz.core.ShortId
import dev.attendanz.core.Signal
import kotlinx.coroutines.delay
import java.time.OffsetDateTime

/*
 * "See how it works": the app's own screens with made-up people, for someone with no account,
 * no school email and no second phone (a judge, say). Nothing is sent, saved or paid.
 */

private data class Step(val title: String, val text: String)

private val STEPS = listOf(
    Step("Every class, the same", "Names shouted, people crowding, friends answering for friends."),
    Step("The rep starts", "One button. Their phone sends a code that changes every 15 seconds. Tap it."),
    Step("You check in", "Your phone hears the code, you use your fingerprint. Try it."),
    Step("The class arrives", "The rep watches names land, live. These classmates are made up."),
    Step("No data, dead phone", "Check-ins wait and send later. The rep can mark someone by hand."),
    Step("The register", "Each student sees their own figures. The rep saves or shares a PDF."),
    Step("Paying, with Novac", "Three months free, then ₦300 or ₦500. Pick a way and try it."),
    Step("Why it can be trusted", "For attendance and for money, the phone's word is never enough."),
    Step("That's Attendanz", "Right place. Right person. No shouting."),
)

/** Made-up classmates. */
private val CLASSMATES = listOf("Chioma", "Tunde", "Aisha", "Emeka", "Funke", "Ibrahim", "Ngozi", "Seyi", "Zainab", "Femi", "Ada", "Musa")

@Composable
fun TourScreen(onClose: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(0) }
    val last = step == STEPS.lastIndex
    val next: () -> Unit = { if (step < STEPS.lastIndex) step++ else onClose() }
    val back: () -> Unit = { if (step > 0) step-- else onClose() }
    BackHandler(onBack = back)
    AppBackground {
        Column(Modifier.fillMaxSize()) {
            // A fresh stage for each step, so going back starts it again.
            Box(Modifier.weight(1f).fillMaxWidth()) { key(step) { Stage(step, next) } }
            Caption(step, last, onBack = back, onNext = next)
        }
    }
}

@Composable
private fun Caption(step: Int, last: Boolean, onBack: () -> Unit, onNext: () -> Unit) {
    val c = App.colors
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = c.hero, contentColor = c.onHero) {
        Column(Modifier.navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Mono("Demo · sample data · ${step + 1} of ${STEPS.size}", color = c.heroSoft, caps = true)
            Text(STEPS[step].title, style = MaterialTheme.typography.titleLarge)
            Text(STEPS[step].text, style = MaterialTheme.typography.bodySmall, color = c.heroSoft, minLines = 2)
            Row(verticalAlignment = Alignment.CenterVertically) {
                QuietButton(onClick = onBack, color = c.onHero) { ButtonLabel(if (step == 0) "Close" else "Back") }
                Box(Modifier.weight(1f))
                PrimaryButton(onClick = onNext) { ButtonLabel(if (last) "Finish" else "Next") }
            }
        }
    }
}

@Composable
private fun Stage(step: Int, next: () -> Unit) {
    when (step) {
        0 -> RollCall()
        1 -> Padded {
            Mono("Mon 14 Dec", caps = true)
            Text("Morning, Tunde.", style = PageTitle)
            StartHero(onStart = next)
        }
        2 -> CheckingIn()
        3 -> Arriving()
        4 -> OfflineAndByHand()
        5 -> Register()
        6 -> Paying(next)
        7 -> Trust()
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                LogoMark(Modifier.size(120.dp))
                Text("attendanz", style = MaterialTheme.typography.displaySmall)
                Mono("No shouting.", caps = true)
            }
        }
    }
}

@Composable
private fun Padded(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().topClearance().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

private val SHOUTS = listOf("Adebayo!", "Present!", "Chinedu!", "PRESENT!", "Aisha!", "Present sir!", "Fatima… Fatima?!", "Abeg, I answered!")

@Composable
private fun RollCall() {
    val reduced = LocalReducedMotion.current
    var shown by remember { mutableIntStateOf(if (reduced) SHOUTS.size else 0) }
    LaunchedEffect(Unit) {
        while (shown < SHOUTS.size) {
            delay(550)
            shown++
        }
    }
    Padded {
        SHOUTS.forEachIndexed { i, shout -> Shout(shout, calling = i % 2 == 0, visible = i < shown) }
        AnimatedVisibility(shown == SHOUTS.size) { Text("This is me. Every. Single. Class.", style = MaterialTheme.typography.titleLarge) }
    }
}

/** One voice in the roll call: the rep's on the left, the answers on the right. */
@Composable
private fun Shout(text: String, calling: Boolean, visible: Boolean) {
    val c = App.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = if (calling) Alignment.CenterStart else Alignment.CenterEnd) {
        AnimatedVisibility(visible) {
            Surface(shape = RoundedCornerShape(18.dp), color = if (calling) c.surface else c.signalTint) {
                Text(text, Modifier.padding(horizontal = 18.dp, vertical = 10.dp), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun CheckingIn() {
    // 0 the class is open, 1 looking, 2 found, 3 in.
    var phase by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(phase) {
        if (phase == 1) {
            delay(1_500)
            phase = 2
        }
    }
    val found = Nearby(ShortId(7), "EEE101 · Circuit Theory", "strong · Bluetooth + sound", setOf(Signal.BLE, Signal.AUDIO), false)
    when (phase) {
        0 -> Padded {
            Mono("Mon 14 Dec", caps = true)
            Text("Morning, Chioma.", style = PageTitle)
            CheckinHero(
                ready = true, offline = false, code = "EEE101", title = "Circuit Theory", detail = "LT1 · 10:00–12:00", until = "closes in 04:12",
                checkedInAt = null, toReview = false, onCheckIn = { phase = 1 }, onBluetooth = { phase = 1 }, onSound = { phase = 1 }, onQr = { phase = 1 },
            )
        }
        1, 2 -> {
            // Once the class is found, bring its Check in button up from below the radar.
            val scroll = rememberScrollState()
            LaunchedEffect(phase) {
                if (phase == 2) {
                    delay(700)
                    scroll.animateScrollTo(scroll.maxValue)
                }
            }
            Column(
                Modifier.fillMaxSize().topClearance().verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FindingView(
                    scanning = phase == 1, listening = phase == 1, nearby = if (phase == 2) listOf(found) else emptyList(), busy = false,
                    fingerprint = true, soundAllowed = true, soundNeeded = false, error = null,
                    onCheckIn = { phase = 3 }, onAgain = {}, onSound = {}, onQr = {},
                )
            }
        }
        else -> ResultScreen(
            OutcomeKind.ACCEPTED, "Checked in.",
            Receipt("EEE101 · Circuit Theory", System.currentTimeMillis(), "Bluetooth + sound", "ATZ-DEMO-0001", true),
            "EEG/2025/041", "Chioma", phase, onDone = { phase = 0 },
        )
    }
}

@Composable
private fun Arriving() {
    val flights = remember { mutableStateListOf<Flight>() }
    val latest = remember { mutableStateListOf<ArrivalDto>() }
    var checkedIn by remember { mutableIntStateOf(31) }
    LaunchedEffect(Unit) {
        CLASSMATES.forEachIndexed { i, name ->
            delay(1_100)
            flights += Flight("demo-$i", name, false)
        }
    }
    DarkScope {
        LiveView(
            course = "EEE101", tier = "Open", checkedIn = checkedIn, students = 48, toReview = 0, flights = flights, latest = latest.toList(),
            codeLine = "code 1a2b3c4d · new in 9 s", soundLine = "on", closesIn = 222_000, left = 0.74f, problem = null, warning = null, busy = false,
            onLanded = { landed ->
                if (flights.remove(landed)) {
                    checkedIn++
                    latest.add(0, ArrivalDto(landed.id, landed.name, "EEG/2025/0${40 + checkedIn % 50}", OffsetDateTime.now().toString(), "present"))
                    while (latest.size > 3) latest.removeAt(latest.lastIndex)
                }
            },
            onBack = {}, onSound = {}, onMissing = {}, onShowQr = {}, onReview = {}, onMore = {}, onEnd = {},
        )
    }
}

@Composable
private fun OfflineAndByHand() {
    var marked by rememberSaveable { mutableStateOf(false) }
    Padded {
        Text("When things go wrong", style = PageTitle)
        Notice("1 check-in is waiting to send.", NoticeKind.OFFLINE, title = "No internet:")
        Hint("It is signed on the phone, and sends by itself once there is data.")
        GroupLabel("Phone flat? The rep's register")
        GroupCard {
            ListRow(
                title = "Ibrahim Sani",
                subtitle = if (marked) "EEG/2025/052 · Phone died" else "EEG/2025/052 · not checked in",
                trailing = {
                    if (marked) {
                        StatusPill("Marked by rep", Status.PRESENT)
                    } else {
                        SecondaryButton(onClick = { marked = true }) { ButtonLabel("Mark present") }
                    }
                },
            )
        }
        Hint("Every mark by hand records who made it and why, and the student sees it.")
    }
}

private fun course(code: String, title: String, held: Int, present: Int) = MyCourseDto(code, code, title, held, present, 0)

@Composable
private fun Register() {
    var saved by rememberSaveable { mutableStateOf(false) }
    Padded {
        SemesterCards(listOf(course("EEE101", "Circuit Theory", 12, 11), course("MTH101", "Elementary Mathematics", 10, 6)))
        GroupLabel("For the rep")
        if (saved) {
            Section("") { SavedFileActions("EEE101-sheet.pdf", onShare = {}, onOpen = {}, onPrint = {}, onDone = { saved = false }) }
        } else {
            PrimaryButton(onClick = { saved = true }, icon = R.drawable.ic_document, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Save PDF") }
            Hint("Everyone by matric number, a tick under each class they attended.")
        }
    }
}

private val SAMPLE_PLAN = MyPlanDto(
    state = "trial", accessUntil = "2027-03-14T10:00:00+01:00", daysLeft = 9, canPay = true, testMode = true,
    plans = listOf(PlanOptionDto("half", "6 months", 300), PlanOptionDto("year", "1 year", 500)),
)

@Composable
private fun Paying(next: () -> Unit) {
    // 0 plans, 1 transfer, 2 USSD banks, 3 USSD code, 4 card, 5 confirming.
    var phase by rememberSaveable { mutableIntStateOf(0) }
    var paid by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(phase) {
        if (phase == 5) {
            delay(1_600)
            phase = 0
            paid = true
        }
    }
    if (paid) PaidDialog("14 Jun 2027", onDone = { paid = false })
    when (phase) {
        0 -> Padded { PlanSheet(SAMPLE_PLAN, busy = false, message = null, onPay = { _, way -> phase = if (way == PayWay.TRANSFER) 1 else if (way == PayWay.USSD) 2 else 4 }, onDone = next) }
        1 -> TransferScreen(
            TransferDto("Demo Bank", "0123456789", "Chioma (demo)", 300.0, 20), millisLeft = 1_180_000, busy = false, message = null,
            onPaid = { phase = 5 }, onNewNumber = {}, onBack = { phase = 0 }, testMode = true,
        )
        2, 3 -> UssdScreen(
            banks = listOf(BankDto("000", "Demo Bank 1"), BankDto("001", "Demo Bank 2")), bank = if (phase == 3) "Demo Bank 1" else null,
            dial = if (phase == 3) "*000*1#" else null, busy = false, message = null,
            onBank = { phase = 3 }, onDial = {}, onPaid = { phase = 5 }, onRetry = {}, onBack = { phase = if (phase == 3) 2 else 0 }, testMode = true,
        )
        4 -> Padded {
            Text("Card or wallet", style = PageTitle)
            Section("") {
                Text("Novac's own secure page opens inside the app for cards, OPay and PalmPay.", style = MaterialTheme.typography.bodyLarge)
                Hint("Card details go only to Novac. Attendanz never sees them.")
                PrimaryButton(onClick = { phase = 5 }, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Simulate payment") }
                QuietButton(onClick = { phase = 0 }, modifier = Modifier.fillMaxWidth()) { ButtonLabel("Other ways to pay") }
            }
        }
        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Confirming your payment…", style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun Trust() {
    Padded {
        Section("A check-in") {
            Fact("The room's code changes every 15 seconds, so a photo of it is soon useless.")
            Fact("Your own phone signs it with a key that stays in its hardware.")
            Fact("One phone per student.")
            Fact("Anything doubtful goes to your rep. A machine never rejects anyone.")
        }
        Section("A payment") {
            Fact("Novac's keys live only on our server.")
            Fact("The app never decides you paid: our server asks Novac.")
            Fact("Amount, currency and reference must match, and each payment counts once.")
            Fact("A reversed payment takes its time back.")
        }
    }
}

@Composable
private fun Fact(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("•", style = MaterialTheme.typography.bodyLarge, color = App.colors.signalText)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
