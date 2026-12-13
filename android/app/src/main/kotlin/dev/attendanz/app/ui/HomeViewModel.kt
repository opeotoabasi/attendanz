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

    /** Signed up with no school email and not yet approved by the class rep. */
    var waitingForRep by mutableStateOf(me.waitingForRep)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var name by mutableStateOf(me.name)
        private set
    /** False when the consent text changed: sound and camera wait until it is agreed (ADR 0019). */
    var consentCurrent by mutableStateOf(me.consentCurrent)
        private set
    var consentError by mutableStateOf<String?>(null)
        private set
    var nameError by mutableStateOf<String?>(null)
        private set

    init {
        c.userId = me.id
        refresh()
    }

    fun refresh() {
        biometric = c.keys.biometricStatus()
        if (!me.isStudent) return
        viewModelScope.launch { device = c.devices.state(me.id) }
        if (waitingForRep) {
            viewModelScope.launch {
                try {
                    waitingForRep = c.auth.refreshProfile().waitingForRep
                } catch (e: ApiException) {
                    // Offline: ask again next time.
                }
            }
        }
    }

    fun agreeToConsent() {
        val version = me.consentPolicyVersion ?: return
        viewModelScope.launch {
            try {
                consentCurrent = c.auth.giveConsent(version).consentCurrent
                consentError = null
            } catch (e: ApiException) {
                consentError = e.message
            }
        }
    }

    /** Returns through [onDone] with true once the server has the new name. */
    fun rename(newName: String, onDone: (Boolean) -> Unit) {
        if (newName.isBlank()) {
            nameError = "Enter a name."
            return onDone(false)
        }
        nameError = null
        viewModelScope.launch {
            val ok = try {
                name = c.auth.rename(newName).name
                true
            } catch (e: ApiException) {
                nameError = e.message
                false
            }
            onDone(ok)
        }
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
