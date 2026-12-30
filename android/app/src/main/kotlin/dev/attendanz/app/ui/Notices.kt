package dev.attendanz.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.viewModelScope
import dev.attendanz.app.AppContainer
import dev.attendanz.app.R
import dev.attendanz.app.notify.NoticeChoice
import kotlinx.coroutines.launch

/** Being told when a class opens: the question on Today and the switch in Me. */
class NoticesViewModel(c: AppContainer) : ActionViewModel() {
    private val notices = c.notices
    val available = notices.available
    val viaGoogle = notices.viaGoogle
    val choice = notices.choice

    init {
        viewModelScope.launch { notices.load() }
    }

    /** On, but Android has not been asked to allow notifications yet (once only). */
    suspend fun shouldAskPermission(): Boolean = choice.value == NoticeChoice.ON && !notices.permissionAsked()

    fun permissionAsked() {
        viewModelScope.launch { notices.markPermissionAsked() }
    }

    fun turnOn() = act { notices.turnOn() }

    fun decline() = act { notices.decline() }

    fun refused() {
        message = "Notifications are blocked. Allow them for Attendanz in your phone's settings."
    }
}

/** Turns notices on, asking for Android's permission first where there is one (Android 13). */
@Composable
private fun turnOnAction(vm: NoticesViewModel): () -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.turnOn() else vm.refused()
    }
    return {
        when {
            NotificationManagerCompat.from(context).areNotificationsEnabled() -> vm.turnOn()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> vm.refused()
        }
    }
}

/**
 * On Today. Notices are on from the start when they come from Attendanz alone, so the only thing
 * asked is Android's own permission (Android 13 and up), once. Where Google would deliver them the
 * question is put first, once.
 */
@Composable
fun NoticesCard(vm: NoticesViewModel) {
    val choice by vm.choice.collectAsState()
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(choice) {
        if (choice == NoticeChoice.ON && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !NotificationManagerCompat.from(context).areNotificationsEnabled() && vm.shouldAskPermission()
        ) {
            vm.permissionAsked() // marked first: asked once, whatever the answer
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    if (!vm.available || choice != NoticeChoice.NOT_ASKED) return
    NoticesQuestion(busy = vm.busy, message = vm.message, onTurnOn = turnOnAction(vm), onDecline = vm::decline, viaGoogle = vm.viaGoogle)
}

@Composable
fun NoticesQuestion(busy: Boolean, message: String?, onTurnOn: () -> Unit, onDecline: () -> Unit, viaGoogle: Boolean = true) {
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(R.drawable.ic_bell)
                Column(Modifier.weight(1f)) {
                    Text("Know when class opens", style = MaterialTheme.typography.titleMedium)
                    Hint("A notification with a Check in button, as soon as your rep starts.")
                }
            }
            Hint(
                if (viaGoogle) {
                    "Google delivers it. It holds only the course and the closing time, never your name."
                } else {
                    "Attendanz looks once a minute while it is running. A phone that has closed it in the background may not tell you."
                },
            )
            ErrorText(message)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(onClick = onDecline, enabled = !busy, modifier = Modifier.weight(1f)) { ButtonLabel("Not now") }
                PrimaryButton(onClick = onTurnOn, enabled = !busy, modifier = Modifier.weight(1.4f)) { ButtonLabel("Notify me") }
            }
        }
    }
}

/** The switch in Me. */
@Composable
fun NoticesRow(vm: NoticesViewModel) {
    if (!vm.available) return
    val choice by vm.choice.collectAsState()
    val turnOn = turnOnAction(vm)
    val on = choice == NoticeChoice.ON
    val blocked = on && !NotificationManagerCompat.from(LocalContext.current).areNotificationsEnabled()
    GroupCard {
        ListRow(
            title = "Tell me when class opens",
            subtitle = if (blocked) "Blocked in your phone's settings" else "A notification with a Check in button",
            leading = { IconBadge(R.drawable.ic_bell) },
            trailing = {
                Switch(checked = on, onCheckedChange = { if (it) turnOn() else vm.decline() }, enabled = !vm.busy && choice != NoticeChoice.NOT_LOADED)
            },
        )
    }
    ErrorText(vm.message)
}
