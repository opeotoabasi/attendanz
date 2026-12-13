package dev.attendanz.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.attendanz.app.AppContainer
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.MeDto
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Loading : Screen

    data object SignIn : Screen

    data class Home(val me: MeDto) : Screen
}

/** Decides which top-level screen to show. */
class MainViewModel(private val c: AppContainer) : ViewModel() {
    var screen by mutableStateOf<Screen>(Screen.Loading)
        private set

    var signIn = newSignIn()
        private set

    private fun newSignIn() = SignInState(viewModelScope, c.auth) { me -> screen = Screen.Home(me) }

    init {
        viewModelScope.launch {
            c.load()
            if (!c.tokens.signedIn) toSignIn() else screen = homeFromCacheOrServer()
            // Only once the screen is known. Someone already signed in has no use for a code.
            c.codeFromLink.filterNotNull().collect { code ->
                c.codeFromLink.value = null
                if (screen == Screen.SignIn) signIn.useCode(code)
            }
        }
        viewModelScope.launch { c.signedOut.collect { toSignIn() } }
    }

    private suspend fun homeFromCacheOrServer(): Screen {
        val cached = c.auth.cachedProfile()
        val fresh = try {
            c.auth.refreshProfile()
        } catch (e: ApiException) {
            if (e.code == 401) return Screen.SignIn
            null // offline: carry on with the cached profile
        }
        return (fresh ?: cached)?.let { Screen.Home(it) } ?: Screen.SignIn
    }

    fun signOut() {
        viewModelScope.launch {
            c.auth.signOut()
            toSignIn()
        }
    }

    private fun toSignIn() {
        signIn = newSignIn()
        screen = Screen.SignIn
    }
}

