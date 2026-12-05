package dev.attendanz.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.attendanz.app.ble.AndroidScanner
import dev.attendanz.app.checkin.SyncWorker
import dev.attendanz.app.ui.AttendanzTheme
import dev.attendanz.app.ui.CheckinViewModel
import dev.attendanz.app.ui.HomeScreen
import dev.attendanz.app.ui.HomeViewModel
import dev.attendanz.app.ui.MainViewModel
import dev.attendanz.app.ui.RunnerViewModel
import dev.attendanz.app.ui.Screen
import dev.attendanz.app.ui.SignInScreen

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
        val container = container
        setContent {
            AttendanzTheme {
                Surface(Modifier.fillMaxSize()) {
                    val vm = viewModel { MainViewModel(container) }
                    when (val s = vm.screen) {
                        Screen.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        Screen.SignIn -> SignInScreen(vm.signIn)
                        is Screen.Home -> {
                            val home = viewModel(key = s.me.id) { HomeViewModel(container, s.me) }
                            val runner = viewModel(key = "runner-" + s.me.id) { RunnerViewModel(container) }
                            val checkin = viewModel(key = "checkin-" + s.me.id) {
                                CheckinViewModel(
                                    container,
                                    AndroidScanner(container.app),
                                    onKeyLost = home::refresh,
                                    onQueued = { SyncWorker.request(container.app) },
                                )
                            }
                            HomeScreen(home, runner, checkin, onSignOut = vm::signOut)
                        }
                    }
                }
            }
        }
    }
}
