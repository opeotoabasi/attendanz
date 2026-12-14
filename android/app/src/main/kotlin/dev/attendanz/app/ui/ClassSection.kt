package dev.attendanz.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.attendanz.app.R

/** The student's class, or how to set it up with a rep code (ADR 0013). */
@Composable
fun ClassCard(vm: ClassViewModel, onManage: () -> Unit, demo: Boolean = false) {
    when (val s = vm.state) {
        ClassState.Loading -> Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
            CircularProgressIndicator(color = App.colors.signal)
        }
        is ClassState.Failed -> {
            ErrorText(s.message)
            QuietButton(onClick = vm::refresh) { ButtonLabel("Try again") }
        }
        ClassState.NotSetUp -> {
            EmptyState(
                R.drawable.ic_users,
                "Your class is not set up",
                "Your class rep has not set up your class yet. Ask them to, then check again.",
                action = { SecondaryButton(onClick = vm::refresh, enabled = !vm.busy) { ButtonLabel("Refresh") } },
            )
            IAmTheRep(vm)
            ClaimForm(vm, compact = true)
        }
        is ClassState.Ready -> {
            val k = s.klass
            GroupCard {
                ListRow(
                    title = k.name,
                    subtitle = when (k.myRole) {
                        "rep" -> "You are the class rep."
                        "assistant" -> "You are an assistant rep." + (k.repName?.let { " Class rep: $it." } ?: "")
                        else -> k.repName?.let { "Class rep: $it" } ?: "No class rep at the moment."
                    },
                    leading = { Avatar(k.name, 44.dp) },
                )
                if (k.runs) {
                    PrimaryButton(onClick = onManage, modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                        ButtonLabel("Manage class")
                    }
                }
            }
            // A demo class has its own switch and its own way of adding people.
            if (!k.runs && !demo) {
                if (k.repName == null) IAmTheRep(vm)
                ClaimForm(vm, compact = true)
            }
            if (k.runs && !demo) {
                Section("Invite your class") {
                    Hint("Post this link in the class group. It shows them how to get in.")
                    CopyShareButtons(vm.inviteMessage(k))
                }
            }
        }
    }
}

/** For a class with no rep yet: whoever says so first runs it (ADR 0028). */
@Composable
private fun IAmTheRep(vm: ClassViewModel) {
    var asking by remember { mutableStateOf(false) }
    PrimaryButton(onClick = { asking = true }, enabled = !vm.busy, modifier = Modifier.fillMaxWidth()) { ButtonLabel("I'm the class rep") }
    ErrorText(vm.message)
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Are you the class rep?") },
            text = { Text("You will run attendance for your class, and everyone in it sees your name as their rep.") },
            confirmButton = {
                QuietButton(onClick = {
                    asking = false
                    vm.startAsRep()
                }) { ButtonLabel("Yes, I am") }
            },
            dismissButton = { QuietButton(onClick = { asking = false }) { ButtonLabel("No") } },
        )
    }
}

/** Enter the one-time code the project admin gave the class rep. */
@Composable
private fun ClaimForm(vm: ClassViewModel, compact: Boolean = false) {
    var open by remember { mutableStateOf(!compact) }
    var code by remember { mutableStateOf("") }
    if (!open) {
        QuietButton(onClick = { open = true }) { ButtonLabel("I have a class rep code") }
        return
    }
    Section("I have a class rep code") {
        Hint("Enter the code you were given. It works once, and only for your own class.")
        LabeledField(
            "Class rep code",
            value = code,
            onValueChange = { code = it.uppercase().take(24) },
            placeholder = "e.g. EEG25-K7QM-4XHD",
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(onClick = { vm.claim(code) }, enabled = !vm.busy && code.length >= 8, modifier = Modifier.weight(1f)) { ButtonLabel("Use code") }
            if (compact) QuietButton(onClick = { open = false }) { ButtonLabel("Cancel") }
        }
        ErrorText(vm.message)
    }
}

/** Lectures of the courses this student takes, today and the next six days, a group a day. */
@Composable
fun WeekSection(vm: ClassViewModel) {
    val week = vm.week ?: return
    val mine = week.filter { it.takes }
    val today = todayInLagos().toString()
    mine.groupBy { it.date }.forEach { (date, lectures) ->
        GroupLabel(if (date == today) "Today" else dayLabel(date))
        GroupCard {
            lectures.forEachIndexed { i, lec ->
                if (i > 0) RowDivider()
                LectureRow(lec)
            }
        }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        QuietButton(onClick = vm::refresh) { ButtonLabel("Refresh") }
    }
}
