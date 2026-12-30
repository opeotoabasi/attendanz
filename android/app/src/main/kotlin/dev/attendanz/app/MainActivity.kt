package dev.attendanz.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.attendanz.app.device.DeviceState
import dev.attendanz.app.ui.NoticesViewModel
import dev.attendanz.app.ui.OpeningScreen
import kotlinx.coroutines.flow.MutableStateFlow
import dev.attendanz.app.broadcast.BroadcastStatus
import dev.attendanz.app.ui.tabsFor
import dev.attendanz.app.ui.LiveScreen
import dev.attendanz.app.ui.TimetableScreen
import dev.attendanz.app.ui.WaitingScreen
import dev.attendanz.app.ui.FindingScreen
import dev.attendanz.app.ui.FindMode
import dev.attendanz.app.ui.MeTab
import dev.attendanz.app.ui.HistoryScreen
import dev.attendanz.app.ui.HistoryTab
import dev.attendanz.app.ui.TodayTab
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import dev.attendanz.app.ui.StartSessionSheet
import dev.attendanz.app.ui.ClassTab
import dev.attendanz.app.ui.Tab
import dev.attendanz.app.ui.MainShell
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.attendanz.app.ui.AppBackground
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.attendanz.app.ble.AndroidScanner
import dev.attendanz.app.checkin.SyncWorker
import dev.attendanz.app.sound.AndroidSoundIn
import dev.attendanz.app.ui.AttendanzTheme
import dev.attendanz.app.ui.CheckinViewModel
import dev.attendanz.app.ui.ClassScreen
import dev.attendanz.app.ui.ClassViewModel
import dev.attendanz.app.ui.CourseScreen
import dev.attendanz.app.ui.CourseViewModel
import dev.attendanz.app.ui.HomeViewModel
import dev.attendanz.app.ui.MainViewModel
import dev.attendanz.app.ui.PhotoCaptureScreen
import dev.attendanz.app.ui.PhotoViewModel
import dev.attendanz.app.ui.RegisterScreen
import dev.attendanz.app.ui.RegisterViewModel
import dev.attendanz.app.ui.ReviewScreen
import dev.attendanz.app.ui.ReviewViewModel
import dev.attendanz.app.ui.QrScanScreen
import dev.attendanz.app.ui.QrShowScreen
import dev.attendanz.app.ui.RunnerViewModel
import dev.attendanz.app.ui.Screen
import dev.attendanz.app.ui.SignInScreen
import dev.attendanz.app.ui.AboutScreen
import dev.attendanz.app.ui.AdminScreen
import dev.attendanz.app.ui.AdminViewModel
import dev.attendanz.app.ui.BROADCAST_NEEDS_BLUETOOTH
import dev.attendanz.app.ui.BluetoothGate
import dev.attendanz.app.ui.PlanViewModel
import dev.attendanz.app.ui.PlanSheet
import dev.attendanz.app.ui.PlanBanner
import dev.attendanz.app.ui.PlanRow
import dev.attendanz.app.ui.AppSheet
import dev.attendanz.app.ui.DemoCard
import dev.attendanz.app.ui.DemoViewModel
import dev.attendanz.app.ui.GroupLabel
import dev.attendanz.app.ui.PaidDialog
import dev.attendanz.app.ui.PayFlow
import dev.attendanz.app.ui.NoticesRow
import dev.attendanz.app.ui.PrivacyScreen
import dev.attendanz.app.ui.SettingsScreen
import dev.attendanz.app.ui.SoundTestCard
import dev.attendanz.app.ui.TourScreen

// FragmentActivity, because BiometricPrompt needs one.
class MainActivity : FragmentActivity() {
    /** "Check in" was pressed on a notice; cleared once the check-in page is open. */
    private val checkInAsked = MutableStateFlow(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_CHECK_IN) checkInAsked.value = true
        takeCode(intent)
    }

    /** attendanz://signin/123456 (ADR 0029) and attendanz://paid (ADR 0030), from our pages. */
    private fun takeCode(intent: Intent) {
        val link = intent.data ?: return
        if (intent.action != Intent.ACTION_VIEW || link.scheme != "attendanz") return
        when (link.host) {
            "signin" -> container.codeFromLink.value = link.lastPathSegment
            // Back from paying: only a reason to ask the server, which asks Novac (ADR 0030).
            "paid" -> container.paymentReturned.value++
        }
    }

    companion object {
        private const val ACTION_CHECK_IN = "dev.attendanz.CHECK_IN"

        fun checkInIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setAction(ACTION_CHECK_IN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private val container get() = (application as AttendanzApp).container

    override fun onStart() {
        super.onStart()
        container.foreground.current = this
        container.watcher.start()
    }

    override fun onStop() {
        if (container.foreground.current === this) container.foreground.current = null
        container.watcher.left()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Draw behind the status and navigation bars; every screen pads itself clear of them.
        enableEdgeToEdge()
        val container = container
        // Not again when Android rebuilds the screen or it is reopened from the recent apps.
        val fromNotice = intent.action == ACTION_CHECK_IN && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        if (savedInstanceState == null && fromNotice) checkInAsked.value = true
        val fresh = savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0
        if (fresh) takeCode(intent)
        setContent {
            val theme by container.theme.collectAsStateWithLifecycle()
            AttendanzTheme(theme) {
                Surface(Modifier.fillMaxSize()) {
                    val vm = viewModel { MainViewModel(container) }
                    var tour by rememberSaveable { mutableStateOf(false) }
                    // The radar plays once, when the app is opened; never in the way of a notice or a link.
                    var opened by rememberSaveable { mutableStateOf(checkInAsked.value || container.codeFromLink.value != null) }
                    if (!opened) OpeningScreen(ready = vm.screen != Screen.Loading) { opened = true }
                    when (val s = vm.screen) {
                        Screen.Loading -> if (opened) {
                            AppBackground { CircularProgressIndicator(Modifier.align(Alignment.Center)) }
                        }
                        Screen.SignIn -> if (opened)  SignInScreen(vm.signIn, onTour = { tour = true })
                        is Screen.Home -> {
                            val home = viewModel(key = s.me.id) { HomeViewModel(container, s.me) }
                            val runner = viewModel(key = "runner-" + s.me.id) { RunnerViewModel(container) }
                            val klass = viewModel(key = "class-" + s.me.id) { ClassViewModel(container) }
                            val checkin = viewModel(key = "checkin-" + s.me.id) {
                                CheckinViewModel(
                                    container,
                                    AndroidScanner(container.app),
                                    soundIn = { AndroidSoundIn(container.app) },
                                    onKeyLost = home::refresh,
                                    onQueued = { SyncWorker.request(container.app) },
                                )
                            }
                            val photo = viewModel(key = "photo-" + s.me.id) { PhotoViewModel(container) }
                            val notices = viewModel(key = "notices-" + s.me.id) { NoticesViewModel(container) }
                            val plan = viewModel(key = "plan-" + s.me.id) { PlanViewModel(container) }
                            val demo = viewModel(key = "demo-" + s.me.id) { DemoViewModel(container) }
                            // Back from Novac's page without the link (the browser was just closed).
                            LifecycleResumeEffect(Unit) {
                                plan.checkPending()
                                onPauseOrDispose {}
                            }
                            if (plan.sheetOpen) {
                                AppSheet(onDismiss = { plan.sheetOpen = false }) {
                                    PlanSheet(plan.plan, plan.busy, plan.message, onPay = plan::pay, onDone = { plan.sheetOpen = false }, onPaid = { plan.confirm(it) })
                                }
                            }
                            val review = viewModel(key = "review-" + s.me.id) { ReviewViewModel(container) }
                            val register = viewModel(key = "register-" + s.me.id) { RegisterViewModel(container) }
                            // Pages: "home" (the tabs), "finding", "waiting", "live", "week", "history", "class",
                            // "course:<id>", "qr-show", "qr-scan", "register", "review", "my-photo",
                            // "settings", "privacy" or "about". No navigation library.
                            var page by rememberSaveable { mutableStateOf("home") }
                            var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
                            var findMode by rememberSaveable { mutableStateOf(FindMode.NONE) }
                            var sheet by rememberSaveable { mutableStateOf(false) }
                            // A confirmed payment goes to Today, with the news on top.
                            plan.justPaid?.let { until ->
                                LaunchedEffect(until) {
                                    page = "home"
                                    tab = Tab.TODAY
                                }
                                PaidDialog(until, onDone = plan::seenPaid)
                            }
                            // Leaving a page reloads what it may have changed: the class's
                            // lectures, and the courses the home screen can start sessions for.
                            val back = {
                                if (page.startsWith("course:")) {
                                    klass.refreshSchedule()
                                    page = "class"
                                } else if (page == "finding") {
                                    checkin.stopScan()
                                    checkin.clearOutcome()
                                    page = "home"
                                } else if (page == "qr-show") {
                                    page = "live"
                                } else if (page == "privacy" || page == "about") {
                                    page = "settings"
                                } else {
                                    runner.refresh()
                                    page = "home"
                                }
                            }
                            val asked by checkInAsked.collectAsStateWithLifecycle()
                            LaunchedEffect(asked, home.device) {
                                val device = home.device
                                if (!asked || device == null) return@LaunchedEffect
                                checkInAsked.value = false
                                // A phone not set up yet stays on Today, which says so.
                                if (device is DeviceState.Bound && checkin.selfieRequest == null) {
                                    checkin.clearOutcome()
                                    findMode = FindMode.AUTO
                                    page = "finding"
                                }
                            }
                            LaunchedEffect(Unit) { container.notices.opened.collect { if (s.me.isStudent) checkin.refreshToday() } }
                            BackHandler(enabled = page != "home", onBack = back)
                            val broadcasting by runner.broadcast.collectAsState()
                            val records by checkin.recent.collectAsState()
                            val classOpen = s.me.isStudent && home.device is DeviceState.Bound &&
                                checkin.sessions?.any { open -> !open.checkedIn && records.none { it.sessionId == open.sessionId } } == true
                            // The finding page and the start sheet ask for themselves.
                            val bluetoothWhy = when {
                                !opened || plan.paying != null || checkin.selfieRequest != null || page == "finding" || (sheet && page == "home") -> null
                                broadcasting is BroadcastStatus.Live -> BROADCAST_NEEDS_BLUETOOTH
                                classOpen && page == "home" -> "A class is open now. Your phone needs Bluetooth to check in."
                                else -> null
                            }
                            BluetoothGate(bluetoothWhy)
                            val selfie = checkin.selfieRequest
                            if (selfie != null) BackHandler(onBack = checkin::cancelSelfie)
                            when {
                                // Everything above is already loading under the radar.
                                !opened -> Unit
                                plan.paying != null -> PayFlow(plan, returnUrl = BuildConfig.API_BASE_URL + "payments/return")
                                selfie != null -> PhotoCaptureScreen(
                                    title = "Selfie for ${selfie.target.label}",
                                    instruction = "${selfie.gesture.instruction}, facing the camera.",
                                    onPhoto = checkin::onSelfie,
                                    onBack = checkin::cancelSelfie,
                                    onSkip = checkin::skipSelfie,
                                )
                                page == "my-photo" -> PhotoCaptureScreen(
                                    title = "Your photo",
                                    instruction = "Face the camera in good light, with nothing covering your face.",
                                    onPhoto = {
                                        photo.submit(it)
                                        page = "home"
                                    },
                                    onBack = back,
                                )
                                page == "register" -> RegisterScreen(register, onLeave = back)
                                page == "review" -> ReviewScreen(review, onBack = back)
                                page == "qr-scan" -> QrScanScreen(
                                    onText = checkin::onQrText,
                                    onDone = {
                                        findMode = FindMode.NONE
                                        page = "finding"
                                    },
                                    onBack = back,
                                )
                                page == "finding" -> FindingScreen(
                                    checkin,
                                    home,
                                    findMode,
                                    onBegan = { findMode = FindMode.NONE },
                                    onScanQr = { page = "qr-scan" },
                                    onBack = back,
                                )
                                page == "waiting" -> WaitingScreen(checkin, onBack = back)
                                page == "week" -> TimetableScreen(klass, onBack = back)
                                page == "live" -> LiveScreen(
                                    runner,
                                    onShowQr = { page = "qr-show" },
                                    onReview = { page = "review" },
                                    onRegister = { page = "register" },
                                    onBack = back,
                                )
                                page == "qr-show" -> QrShowScreen(container.broadcast, onBack = back)
                                page == "class" -> ClassScreen(klass, onOpenCourse = { page = "course:$it" }, onBack = back)
                                page.startsWith("course:") -> {
                                    val id = page.removePrefix("course:")
                                    val course = viewModel(key = "course-$id") { CourseViewModel(container, id) }
                                    CourseScreen(course, onBack = back)
                                }
                                page == "history" -> HistoryScreen(checkin, onBack = back)
                                page == "settings" -> SettingsScreen(
                                    theme,
                                    onTheme = container::setTheme,
                                    onPrivacy = { page = "privacy" },
                                    onAbout = { page = "about" },
                                    onBack = back,
                                    onTour = { tour = true },
                                    plan = { PlanRow(plan.plan, onOpen = plan::open) },
                                    notices = {
                                        if (s.me.isStudent && notices.available) {
                                            GroupLabel("Notifications")
                                            NoticesRow(notices)
                                        }
                                    },
                                    extra = { if (home.consentCurrent) SoundTestCard { AndroidSoundIn(container.app) } },
                                )
                                page == "privacy" -> PrivacyScreen(onBack = back)
                                page == "about" -> AboutScreen(onBack = back, onAdmin = { page = "admin" })
                                page == "admin" -> AdminScreen(viewModel(key = "admin-" + s.me.id) { AdminViewModel(container) }, onBack = back)
                                else -> {
                                    val runs = klass.klass?.runs == true
                                    val status by runner.broadcast.collectAsState()
                                    BackHandler(enabled = tab != Tab.TODAY) { tab = Tab.TODAY }
                                    LifecycleResumeEffect(Unit) {
                                        klass.refreshIfStale()
                                        if (s.me.isStudent) checkin.refreshToday()
                                        onPauseOrDispose {}
                                    }
                                    // Made an assistant rep since the app started: load what they now run.
                                    LaunchedEffect(runs) {
                                        if (runs) {
                                            runner.refresh()
                                            review.load()
                                        }
                                    }
                                    LaunchedEffect(Unit) { if (s.me.isStudent) photo.load() }
                                    // Became or stopped being a rep: keep to a tab that is there.
                                    val shownTab = if (tab in tabsFor(runs)) tab else Tab.TODAY
                                    MainShell(
                                        tab = shownTab,
                                        onTab = { tab = it },
                                        name = home.name,
                                        runs = runs,
                                        broadcast = status,
                                        onRound = {
                                            when {
                                                status is BroadcastStatus.Live -> page = "live"
                                                // A phone not set up yet stays on Today, which says so.
                                                home.device !is DeviceState.Bound -> tab = Tab.TODAY
                                                else -> {
                                                    checkin.clearOutcome()
                                                    findMode = FindMode.AUTO
                                                    page = "finding"
                                                }
                                            }
                                        },
                                    ) { shown ->
                                        when (shown) {
                                            Tab.TODAY -> TodayTab(
                                                home, runner, checkin, klass, photo, review, notices,
                                                onFind = {
                                                    checkin.clearOutcome()
                                                    findMode = it
                                                    page = "finding"
                                                },
                                                onScanQr = { page = "qr-scan" },
                                                onLive = { page = "live" },
                                                onReview = { page = "review" },
                                                onTakePhoto = { page = "my-photo" },
                                                onWeek = { page = "week" },
                                                onWaiting = { page = "waiting" },
                                                onHistory = { page = "history" },
                                                onStart = { sheet = true },
                                                planBanner = { PlanBanner(plan.plan, onOpen = plan::open) },
                                                demoCard = {
                                                    if (s.me.demo) {
                                                        DemoCard(
                                                            isRep = runs,
                                                            busy = demo.busy,
                                                            message = demo.message,
                                                            onRole = { rep ->
                                                                demo.choose(rep) {
                                                                    klass.refresh()
                                                                    plan.load()
                                                                }
                                                            },
                                                            onAdd = demo::add,
                                                        )
                                                    }
                                                },
                                            )
                                            Tab.CLASS -> ClassTab(
                                                klass, runner, review,
                                                demo = s.me.demo,
                                                onLive = { page = "live" },
                                                onManageClass = { page = "class" },
                                                onRegister = { page = "register" },
                                                onReview = { page = "review" },
                                            )
                                            Tab.HISTORY -> HistoryTab(checkin)
                                            Tab.ME -> MeTab(
                                                home, klass, photo,
                                                onWeek = { page = "week" },
                                                onTakePhoto = { page = "my-photo" },
                                                onSettings = { page = "settings" },
                                                onSignOut = vm::signOut,
                                            )
                                        }
                                    }
                                    if (sheet) {
                                        StartSessionSheet(
                                            runner,
                                            klass.week,
                                            onScheduleChanged = {
                                                klass.refreshSchedule()
                                                runner.refresh()
                                            },
                                            onDismiss = {
                                                sheet = false
                                                // A session started here: go and watch them come in.
                                                if (runner.broadcast.value is BroadcastStatus.Starting) page = "live"
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (tour) Surface(Modifier.fillMaxSize()) { TourScreen(onClose = { tour = false }) }
                }
            }
        }
    }
}
