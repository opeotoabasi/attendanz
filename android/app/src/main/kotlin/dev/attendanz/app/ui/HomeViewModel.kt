package dev.attendanz.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.attendanz.app.AppContainer
import dev.attendanz.app.device.DeviceState
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.MeDto
import dev.attendanz.app.security.BiometricStatus
import dev.attendanz.app.security.KeyMode
import kotlinx.coroutines.launch

/** The home screen: this phone's binding, and (later milestones) sessions and check-ins. */
class HomeViewModel(private val c: AppContainer, val me: MeDto) : ViewModel() {
    var device by mutableStateOf<DeviceState?>(null)
        private set
    var biometric by mutableStateOf(c.keys.biometricStatus())
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)
        private set

    init {
        c.userId = me.id
        refresh()
    }

    fun refresh() {
        biometric = c.keys.biometricStatus()
        if (!me.isStudent) return
        viewModelScope.launch { device = c.devices.state(me.id) }
    }

    /** Bind this phone. Uses the biometric key when the phone can, else ADR 0010's fallback. */
    fun setUpPhone() {
        if (busy) return
        val status = c.keys.biometricStatus().also { biometric = it }
        val mode = when (status) {
            BiometricStatus.READY -> KeyMode.BIOMETRIC
            BiometricStatus.NO_STRONG_BIOMETRIC -> KeyMode.PLAIN
            BiometricStatus.NONE_ENROLLED, BiometricStatus.TEMPORARILY_UNAVAILABLE -> return
        }
        busy = true
        message = null
        viewModelScope.launch {
            try {
                c.devices.bind(me.id, mode)
                device = c.devices.state(me.id)
            } catch (e: ApiException) {
                message = e.message
            } catch (e: IllegalStateException) {
                message = "This phone could not create a secure key: ${e.message}"
            } finally {
                busy = false
            }
        }
    }
}
