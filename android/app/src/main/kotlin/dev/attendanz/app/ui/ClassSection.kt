package dev.attendanz.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp

/** The student's class, or how to set it up with a rep code (ADR 0013). */
@Composable
fun ClassCard(vm: ClassViewModel, onManage: () -> Unit) {
    when (val s = vm.state) {
        ClassState.Loading -> Section("Your class") { CircularProgressIndicator() }
        is ClassState.Failed -> Section("Your class") {
            ErrorText(s.message)
            TextButton(onClick = vm::refresh) { Text("Try again") }
        }
        ClassState.NotSetUp -> Section("Your class") {
            Text("Your class rep has not set up your class yet. When they do, your courses and timetable appear here by themselves.")
            TextButton(onClick = vm::refresh, enabled = !vm.busy) { Text("Refresh") }
            ClaimForm(vm)
        }
        is ClassState.Ready -> Section(s.klass.name) {
            val k = s.klass
            Text(
                when (k.myRole) {
                    "rep" -> "You are the class rep."
                    "assistant" -> "You are an assistant rep." + (k.repName?.let { " Class rep: $it." } ?: "")
                    else -> k.repName?.let { "Class rep: $it" } ?: "No class rep at the moment."
                },
            )
            if (k.runs) Button(onClick = onManage) { Text("Manage class") } else ClaimForm(vm, compact = true)
        }
    }
}

/** Enter the one-time code the project admin gave the class rep. */
@Composable
private fun ClaimForm(vm: ClassViewModel, compact: Boolean = false) {
    var open by remember { mutableStateOf(!compact) }
    var code by remember { mutableStateOf("") }
    if (!open) {
        TextButton(onClick = { open = true }) { Text("I have a class rep code") }
        return
    }
    Text(
        "Class rep? Enter the code you were given. It works once, and only for your own class.",
        style = MaterialTheme.typography.bodySmall,
    )
    OutlinedTextField(
        value = code,
        onValueChange = { code = it.uppercase().take(24) },
        label = { Text("Rep code, e.g. EEG25-K7QM-4XHD") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { vm.claim(code) }, enabled = !vm.busy && code.length >= 8) { Text("Become class rep") }
        if (compact) TextButton(onClick = { open = false }) { Text("Cancel") }
    }
    if (vm.busy) CircularProgressIndicator()
    ErrorText(vm.message)
}

/** Lectures of the courses this student takes, today and the next six days. */
@Composable
fun WeekSection(vm: ClassViewModel) {
    val week = vm.week ?: return
    val mine = week.filter { it.takes }
    Section("Your lectures this week") {
        if (mine.isEmpty()) {
            Text("Nothing planned. Your class rep sets the timetable.")
            return@Section
        }
        val today = todayInLagos().toString()
        mine.groupBy { it.date }.forEach { (date, lectures) ->
            Text(if (date == today) "Today" else dayLabel(date), style = MaterialTheme.typography.labelLarge)
            lectures.forEach { lec ->
                LectureLine(lec)
                if (lec.live) Text("Attendance is open: use Check in.", color = MaterialTheme.colorScheme.primary)
            }
            HorizontalDivider()
        }
        TextButton(onClick = vm::refresh) { Text("Refresh") }
    }
}
