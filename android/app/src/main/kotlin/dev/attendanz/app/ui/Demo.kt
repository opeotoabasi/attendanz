package dev.attendanz.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.attendanz.app.AppContainer
import dev.attendanz.app.R
import dev.attendanz.app.net.ApiException
import dev.attendanz.app.net.EmailBody
import dev.attendanz.app.net.RoleBody
import dev.attendanz.app.net.api
import dev.attendanz.app.net.errorMessage

/** The demo class (ADR 0031): be the rep or a student, and add a second person. */
class DemoViewModel(private val c: AppContainer) : ActionViewModel() {
    fun choose(rep: Boolean, onChanged: () -> Unit) = act(onChanged) {
        val r = api { c.api.demoRole(RoleBody(rep)) }
        if (!r.isSuccessful) throw ApiException(r.code(), r.errorMessage())
    }

    fun add(email: String) = act {
        val address = email.trim().lowercase()
        val r = api { c.api.demoInvite(EmailBody(address)) }
        if (!r.isSuccessful) throw ApiException(r.code(), r.errorMessage())
        message = "Added. On their phone they tap Try the demo class and use $address."
    }
}

/** At the top of Today for someone in a demo class. */
@Composable
fun DemoCard(isRep: Boolean, busy: Boolean, message: String?, onRole: (Boolean) -> Unit, onAdd: (String) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    GroupCard(border = App.colors.signal) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Mono("Demo class · made-up classmates", caps = true)
            SegmentedChoice(listOf("Student", "Class rep"), if (isRep) 1 else 0) { if (!busy && (it == 1) != isRep) onRole(it == 1) }
            Hint(
                if (isRep) "Start attendance and watch your classmates arrive."
                else "You see what a student sees. Switch to Class rep to take attendance.",
            )
            if (isRep) {
                SecondaryButton(onClick = { adding = true }, enabled = !busy, icon = R.drawable.ic_add, modifier = Modifier.fillMaxWidth()) {
                    ButtonLabel("Add someone")
                }
            }
            message?.let { Notice(it, NoticeKind.INFO) }
        }
    }
    if (adding) {
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add someone to your class") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("A second person with their own phone. Use an email they can read, not a school one.")
                    LabeledField("Their email", value = email, onValueChange = { email = it.trim() })
                }
            },
            containerColor = App.colors.surface,
            confirmButton = {
                QuietButton(
                    onClick = {
                        adding = false
                        onAdd(email)
                        email = ""
                    },
                    enabled = "@" in email,
                ) { ButtonLabel("Add") }
            },
            dismissButton = { QuietButton(onClick = { adding = false }) { ButtonLabel("Cancel") } },
        )
    }
}

/** What the demo keeps, said before anything is sent. */
internal const val DEMO_CONSENT_TEXT =
    "The demo keeps the name and email you type, your phone's check-in key if you set one up, " +
        "and what you do in your demo class. All of it is deleted after 7 days. If you try a " +
        "payment, Novac receives your name and email."
