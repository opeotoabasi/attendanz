package dev.attendanz.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.BorderStroke
import dev.attendanz.app.net.AdminStatsDto
import dev.attendanz.app.net.RouteTimingDto

// The hidden stats screen (ADR 0035). Everything on it is a count, a total or a timing.

private val INTERVALS = listOf(1 to "1 min", 5 to "5 min", 15 to "15 min", 30 to "30 min", 60 to "1 hour")

/** The password, then the numbers. Leaving the screen drops the pass. */
@Composable
fun AdminScreen(vm: AdminViewModel, onBack: () -> Unit) {
    DisposableEffect(Unit) { onDispose { vm.lock() } }
    val s = vm.stats
    Page("Stats", onBack, subtitle = s?.let { "Updated ${watTime(it.generatedAt)}, Nigerian time" }) {
        when {
            !vm.unlocked -> AdminPasswordForm(vm.message, vm.busy, vm::unlock)
            s == null -> {
                ErrorText(vm.message)
                if (vm.busy) Hint("Loading the numbers…") else QuietButton(vm::refresh) { Text("Try again") }
            }
            else -> {
                ErrorText(vm.message)
                AdminStatsContent(s, busy = vm.busy, onInterval = vm::pickInterval, onStep = vm::step, onRefresh = vm::refresh)
            }
        }
    }
}

@Composable
fun AdminPasswordForm(message: String?, busy: Boolean, onUnlock: (String) -> Unit) {
    // Held in memory for as long as this is on screen; never saved.
    val password = rememberTextFieldState()
    var shown by remember { mutableStateOf(false) }
    Section("Admin password") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Password", style = MaterialTheme.typography.bodySmall, color = App.colors.inkSoft)
            OutlinedSecureTextField(
                state = password,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
                trailingIcon = {
                    QuietButton({ shown = !shown }) { ButtonLabel(if (shown) "Hide" else "Show") }
                },
                textStyle = MaterialTheme.typography.bodyLarge,
                shape = MaterialTheme.shapes.extraSmall,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = App.colors.surface,
                    unfocusedContainerColor = App.colors.surface,
                    disabledContainerColor = App.colors.sunken,
                    unfocusedBorderColor = App.colors.hairline,
                    focusedBorderColor = App.colors.signal,
                ),
            )
        }
        PrimaryButton(
            onClick = {
                onUnlock(password.text.toString())
                password.clearText()
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = password.text.isNotEmpty() && !busy,
        ) { ButtonLabel(if (busy) "Checking…" else "Open the stats") }
        ErrorText(message)
    }
}

/** The numbers for one day. Separate from [AdminScreen] so it can be drawn with sample data. */
@Composable
fun AdminStatsContent(
    s: AdminStatsDto,
    busy: Boolean,
    onInterval: (Int) -> Unit,
    onStep: (Int) -> Unit,
    onRefresh: () -> Unit,
) {
    val today = watDay(s.generatedAt)
    val isToday = s.day == today
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        QuietButton({ onStep(-1) }, enabled = !busy) { Text("Earlier") }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(dayLabel(s.day), style = MaterialTheme.typography.titleMedium)
            Hint(if (isToday) "Today" else "A past day")
        }
        QuietButton({ onStep(1) }, enabled = !busy && !isToday) { Text("Later") }
    }
    SegmentedChoice(INTERVALS.map { it.second }, INTERVALS.indexOfFirst { it.first == s.intervalMinutes }.coerceAtLeast(0)) {
        if (!busy) onInterval(INTERVALS[it].first)
    }
    QuietButton(onRefresh, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Loading…" else "Refresh") }

    val onDay = s.checkins.sumOf { it.total }
    val ever = s.overview.firstOrNull { it.label == "check-ins" }?.value ?: 0.0
    val people = s.overview.firstOrNull { it.label == "users" }?.value ?: 0.0
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile(onDay.toString(), if (isToday) "check-ins today" else "check-ins that day", Modifier.weight(1f))
        Tile(statValue(ever), "check-ins ever", Modifier.weight(1f))
        Tile(statValue(people), "people", Modifier.weight(1f))
    }

    Section("Check-ins per ${intervalWords(s.intervalMinutes)}") { CheckinChart(s) }
    Section("How fast the server answers") { SpeedSection(s) }
    Section("Deleted and refused") { CountersSection(s) }
    QuietSection("Totals") {
        s.overview.forEachIndexed { i, row ->
            if (i > 0) RowDivider()
            ListRow(row.label.replaceFirstChar { it.uppercase() }, trailing = { Mono(statValue(row.value), color = App.colors.ink, size = 14.sp) })
        }
    }
}

private fun intervalWords(minutes: Int) = if (minutes == 60) "hour" else if (minutes == 1) "minute" else "$minutes minutes"

@Composable
private fun Tile(value: String, label: String, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxHeight(), shape = MaterialTheme.shapes.medium, color = App.colors.surface, border = BorderStroke(1.dp, App.colors.hairline)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value, style = MaterialTheme.typography.headlineMedium, maxLines = 1)
            Hint(label)
        }
    }
}

@Composable
private fun CheckinChart(s: AdminStatsDto) {
    if (s.checkins.none { it.total > 0 }) {
        Hint("No check-ins in this time.")
        return
    }
    val cols = columns(s.checkins.map { it.total.toFloat() - it.offline }, s.checkins.map { it.offline.toFloat() })
    val peak = s.checkins.maxBy { it.total }
    val all = s.checkins.sumOf { it.total }
    val offline = s.checkins.sumOf { it.offline }
    BarChart(
        columns = cols,
        label = { c ->
            val total = s.checkins.subList(c.from, c.to + 1).sumOf { it.total }
            val off = s.checkins.subList(c.from, c.to + 1).sumOf { it.offline }
            "${span(s.checkins[c.from].start, s.checkins[c.to].start)}: $total check-in${if (total == 1) "" else "s"}" +
                if (off > 0) ", $off sent offline" else ""
        },
        idle = "$all in all. Busiest: ${watTime(peak.start)}, ${peak.total}." + if (offline > 0) " $offline sent offline." else "",
        startLabel = watTime(s.checkins.first().start),
        endLabel = watTime(s.checkins.last().start),
        description = "Check-ins per ${intervalWords(s.intervalMinutes)}. $all in all, busiest at ${watTime(peak.start)} with ${peak.total}.",
    )
    Hint("Orange: sent straight away. Grey: sent later from a phone that was offline. Touch a bar for its numbers.")
}

private fun span(first: String, last: String) = if (first == last) watTime(first) else "${watTime(first)} to ${watTime(last)}"

@Composable
private fun SpeedSection(s: AdminStatsDto) {
    if (s.routes.isEmpty()) {
        Hint("Nothing timed in this day yet. The server saves its timings every 30 seconds.")
        return
    }
    val requests = s.routes.sumOf { it.count }
    val avg = s.routes.sumOf { it.avgMs * it.count } / requests
    val slowest = s.routes.maxOf { it.maxMs }
    val errors = s.routes.sumOf { it.errors }
    Text("Average ${millis(avg)} over $requests requests", style = MaterialTheme.typography.titleSmall)
    Hint("Slowest ${millis(slowest.toDouble())}. ${if (errors == 0) "No server errors." else "$errors server errors."}")

    val dense = denseByTime(s.timings.map { it.start }, s.timings.map { it.avgMs }, s.intervalMinutes)
    if (dense != null && dense.second.size > 1) {
        val (first, series) = dense
        val cols = columns(series, sum = false)
        BarChart(
            columns = cols,
            label = { c -> "${watTimeAfter(first, c.from * s.intervalMinutes)}: average ${millis(series.subList(c.from, c.to + 1).max().toDouble())}" },
            idle = "Average answer time in each ${intervalWords(s.intervalMinutes)}. Touch a bar.",
            startLabel = watTime(first),
            endLabel = watTimeAfter(first, (series.size - 1) * s.intervalMinutes),
            description = "Average answer time over the day, slowest ${millis(series.max().toDouble())}.",
        )
    }
    Column {
        s.routes.take(10).forEachIndexed { i, r ->
            if (i > 0) RowDivider()
            RouteRow(r)
        }
    }
    if (s.routes.size > 10) Hint("${s.routes.size - 10} quieter routes are not listed.")
}

@Composable
private fun RouteRow(r: RouteTimingDto) {
    val p95 = r.p95Ms?.let { "95% within $it ms" } ?: "95% within 1 s or more"
    ListRow(
        r.route,
        subtitle = "average ${millis(r.avgMs)}, $p95, slowest ${millis(r.maxMs.toDouble())}" + if (r.errors > 0) ", ${r.errors} errors" else "",
        subtitleColor = if (r.errors > 0) App.colors.refused else App.colors.inkSoft,
        trailing = { Mono(r.count.toString(), color = App.colors.ink, size = 14.sp) },
    )
}

@Composable
private fun CountersSection(s: AdminStatsDto) {
    if (s.counters.isEmpty()) {
        Hint("Nothing deleted or refused in the last 14 days.")
        return
    }
    Hint("Last 14 days up to this day.")
    Column {
        s.counters.entries.sortedBy { it.key }.forEachIndexed { i, (name, days) ->
            if (i > 0) RowDivider()
            val onDay = days.firstOrNull { it.day == s.day }?.count ?: 0
            ListRow(
                counterTitle(name),
                subtitle = "$onDay on this day",
                trailing = { Mono(days.sumOf { it.count }.toString(), color = App.colors.ink, size = 14.sp) },
            )
        }
    }
}

private fun watTimeAfter(startIso: String, minutes: Int): String =
    watTime(java.time.OffsetDateTime.parse(startIso).plusMinutes(minutes.toLong()).toString())

/**
 * Bars you can touch: tap or drag along them and the line above tells that bar's numbers.
 * [extraColor] is the part of each bar that [Column.extra] adds on top.
 */
@Composable
fun BarChart(
    columns: List<Column>,
    label: (Column) -> String,
    idle: String,
    startLabel: String,
    endLabel: String,
    description: String,
    modifier: Modifier = Modifier,
    extraColor: Color = App.colors.inkSoft,
) {
    val c = App.colors
    var picked by remember(columns) { mutableStateOf<Int?>(null) }
    val top = (columns.maxOfOrNull { it.value + it.extra } ?: 0f).coerceAtLeast(1f)
    fun at(x: Float, width: Int) = (x / width * columns.size).toInt().coerceIn(0, columns.lastIndex)
    Column(modifier.semantics { contentDescription = description }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            picked?.let { label(columns[it]) } ?: idle,
            style = MaterialTheme.typography.bodySmall,
            color = App.colors.ink,
            minLines = 2,
            maxLines = 2,
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(120.dp)
                .pointerInput(columns) { detectTapGestures { picked = at(it.x, size.width) } }
                .pointerInput(columns) { detectHorizontalDragGestures { change, _ -> picked = at(change.position.x, size.width) } },
        ) {
            val slot = size.width / columns.size
            val gap = if (slot > 6f) 2f else if (slot > 3f) 1f else 0f
            val stub = 2.dp.toPx()
            columns.forEachIndexed { i, col ->
                val x = i * slot + gap / 2
                val w = (slot - gap).coerceAtLeast(1f)
                val main = if (col.value > 0f) (size.height * col.value / top).coerceAtLeast(stub) else 0f
                val extra = if (col.extra > 0f) (size.height * col.extra / top).coerceAtLeast(stub) else 0f
                drawRect(if (i == picked) c.ink else c.signal, Offset(x, size.height - main), Size(w, main))
                if (extra > 0f) drawRect(if (i == picked) c.ink else extraColor, Offset(x, size.height - main - extra), Size(w, extra))
            }
            drawLine(c.hairline, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Mono(startLabel, size = 12.sp)
            Mono(endLabel, size = 12.sp)
        }
    }
}
