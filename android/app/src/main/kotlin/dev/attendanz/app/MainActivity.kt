package dev.attendanz.app

import android.os.Bundle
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
import dev.attendanz.app.ui.ServerAddressCard
import dev.attendanz.app.ui.SignInScreen
import dev.attendanz.app.ui.SoundTestCard

// FragmentActivity, because BiometricPrompt needs one.
class MainActivity : FragmentActivity() {
    private val container get() = (application as AttendanzApp).container

    override fun onStart() {
        super.onStart()
        container.foreground.current = this
    }

    override fun onStop() {
        if (container.foreground.current === this) container.foreground.current = null
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Draw behind the status and navigation bars; every screen pads itself clear of them.
        enableEdgeToEdge()
        val container = container
        val serverCard: @Composable () -> Unit = { ServerAddressCard(container.serverAddress, container::changeServerAddress) }
        setContent {
            AttendanzTheme {
                Surface(Modifier.fillMaxSize()) {
                    val vm = viewModel { MainViewModel(container) }
                    when (val s = vm.screen) {
                        Screen.Loading -> AppBackground {
                            CircularProgressIndicator(Modifier.align(Alignment.Center))
                        }
                        Screen.SignIn -> SignInScreen(vm.signIn, extra = serverCard)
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
                            val review = viewModel(key = "review-" + s.me.id) { ReviewViewModel(container) }
                            val register = viewModel(key = "register-" + s.me.id) { RegisterViewModel(container) }
                            // Pages: "home" (the tabs), "finding", "waiting", "live", "week", "history", "class",
                            // "course:<id>", "qr-show", "qr-scan", "register", "review" or "my-photo". No
                            // navigation library.
                            var page by rememberSaveable { mutableStateOf("home") }
                            var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
                            var findMode by rememberSaveable { mutableStateOf(FindMode.NONE) }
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
                                } else {
                                    runner.refresh()
                                    page = "home"
                                }
                            }
                            BackHandler(enabled = page != "home", onBack = back)
                            val selfie = checkin.selfieRequest
                            if (selfie != null) BackHandler(onBack = checkin::cancelSelfie)
                            when {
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
                                else -> {
                                    var sheet by rememberSaveable { mutableStateOf(false) }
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
                                        onStartSession = { if (status is BroadcastStatus.Live) page = "live" else sheet = true },
                                    ) { shown ->
                                        when (shown) {
                                            Tab.TODAY -> TodayTab(
                                                home, runner, checkin, klass, photo, review,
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
                                            )
                                            Tab.CLASS -> ClassTab(
                                                klass, runner, review,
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
                                                onSignOut = vm::signOut,
                                                extra = {
                                                    serverCard()
                                                    if (home.consentCurrent) SoundTestCard { AndroidSoundIn(container.app) }
                                                },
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
                }
            }
        }
    }
}
