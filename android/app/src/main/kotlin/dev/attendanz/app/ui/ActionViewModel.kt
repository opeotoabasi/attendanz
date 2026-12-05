package dev.attendanz.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.attendanz.app.net.ApiException
import kotlinx.coroutines.launch

/** One action at a time, with a busy flag and a message for the screen. */
abstract class ActionViewModel : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        protected set

    /** Runs [block]; an API failure becomes [message]. [onDone] runs only on success. */
    protected fun act(onDone: () -> Unit = {}, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        viewModelScope.launch {
            try {
                block()
                onDone()
            } catch (e: ApiException) {
                message = e.message
            } finally {
                busy = false
            }
        }
    }
}
