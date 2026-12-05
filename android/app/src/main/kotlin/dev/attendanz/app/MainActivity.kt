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
import dev.attendanz.app.ui.AttendanzTheme
import dev.attendanz.app.ui.HomeScreen
import dev.attendanz.app.ui.MainViewModel
import dev.attendanz.app.ui.Screen
import dev.attendanz.app.ui.SignInScreen

// FragmentActivity, because BiometricPrompt needs one.
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as AttendanzApp).container
        setContent {
            AttendanzTheme {
                Surface(Modifier.fillMaxSize()) {
                    val vm = viewModel { MainViewModel(container) }
                    when (val s = vm.screen) {
                        Screen.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        Screen.SignIn -> SignInScreen(vm.signIn)
                        is Screen.Home -> HomeScreen(s.me, onSignOut = vm::signOut)
                    }
                }
            }
        }
    }
}
