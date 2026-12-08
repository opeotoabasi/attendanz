package dev.attendanz.app.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
            QuietButton(onClick = vm::refresh) { Text("Try again") }
        }
        ClassState.NotSetUp -> Section("Your class") {
            Text("Your class rep has not set up your class yet. When they do, your courses and timetable appear here by themselves.")
            QuietButton(onClick = vm::refresh, enabled = !vm.busy) { Text("Refresh") }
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
            if (k.runs) PrimaryButton(onClick = onManage) { Text("Manage class") } else ClaimForm(vm, compact = true)
        }
    }
}

/** Enter the one-time code the project admin gave the class rep. */
@Composable
private fun ClaimForm(vm: ClassViewModel, compact: Boolean = false) {
    var open by remember { mutableStateOf(!compact) }
    var code by remember { mutableStateOf("") }
    if (!open) {
        QuietButton(onClick = { open = true }) { Text("I have a class rep code") }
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
        PrimaryButton(onClick = { vm.claim(code) }, enabled = !vm.busy && code.length >= 8) { Text("Become class rep") }
        if (compact) QuietButton(onClick = { open = false }) { Text("Cancel") }
    }
    if (vm.busy) CircularProgressIndicator()
    ErrorText(vm.message)
}

/** Lectures of the courses this student takes, today and the next six days. */
@Composable
fun WeekSection(vm: ClassViewModel) {
    val week = vm.week ?: return
    val mine = week.filter { it.takes }
    if (mine.isEmpty()) {
        Section("This week") { Hint("Nothing planned. Your class rep sets the timetable.") }
        return
    }
    val today = todayInLagos().toString()
    mine.groupBy { it.date }.forEach { (date, lectures) ->
        Section(if (date == today) "Today" else dayLabel(date)) {
            lectures.forEach { lec ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.width(56.dp)) {
                        Text(clockTime(lec.startsAt), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Hint(clockTime(lec.endsAt))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(lec.courseCode, style = MaterialTheme.typography.titleSmall)
                        Hint(listOfNotNull(lec.courseTitle, lec.venue).joinToString(", "))
                    }
                    when {
                        lec.cancelled -> Pill("Cancelled", MaterialTheme.colorScheme.error)
                        lec.live -> Pill("Open", Leaf)
                    }
                }
            }
        }
    }
    QuietButton(onClick = vm::refresh) { Text("Refresh") }
}
