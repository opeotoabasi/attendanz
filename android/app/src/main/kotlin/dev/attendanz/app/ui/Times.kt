package dev.attendanz.app.ui

import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Lecture times are Nigerian time, whatever the phone's own time zone (ADR 0014). */
val LAGOS: ZoneId = ZoneId.of("Africa/Lagos")

private val hhmm = DateTimeFormatter.ofPattern("HH:mm")
private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)

fun todayInLagos(): LocalDate = LocalDate.now(LAGOS)

/** "2026-12-03T09:00:00Z" -> "10:00" (Lagos). */
fun clockTime(iso: String): String = OffsetDateTime.parse(iso).atZoneSameInstant(LAGOS).format(hhmm)

/** "2026-12-03T09:00:00Z" -> "Thu 3 Dec 10:00" (Lagos). */
fun dateTimeLabel(iso: String): String =
    OffsetDateTime.parse(iso).atZoneSameInstant(LAGOS).let { "${it.format(dayFormat)} ${it.format(hhmm)}" }

/** The date in Lagos, "2026-12-03", for a file name. */
fun lagosDate(iso: String): String = OffsetDateTime.parse(iso).atZoneSameInstant(LAGOS).toLocalDate().toString()

/** A moment as Lagos time: "10:04". */
fun millisClock(millis: Long): String = clockTime(java.time.Instant.ofEpochMilli(millis).toString())

/** A countdown: "04:12", or "1:04:12" past the hour. Rounded up, so it shows 00:00 only at the end. */
fun clockLeft(millis: Long): String {
    val s = (millis.coerceAtLeast(0) + 999) / 1000
    val ms = "%02d:%02d".format(java.util.Locale.ROOT, s / 60 % 60, s % 60)
    return if (s >= 3600) "${s / 3600}:$ms" else ms
}

/** "8 min", "1 h 20 min", "23 h 41 min": how long is left, never below zero. */
fun timeLeft(millis: Long): String {
    val minutes = (millis.coerceAtLeast(0) + 59_999) / 60_000
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h" + (minutes % 60).let { if (it == 0L) "" else " $it min" }
}

fun epochMillis(iso: String): Long = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

/** "2026-12-03" -> "Thu 3 Dec". */
fun dayLabel(isoDate: String): String = LocalDate.parse(isoDate).format(dayFormat)

fun weekdayName(isoWeekday: Int): String =
    java.time.DayOfWeek.of(isoWeekday).getDisplayName(TextStyle.SHORT, Locale.UK)

/** "10:00:00" -> "10:00". */
fun shortTime(serverTime: String): String = serverTime.take(5)

/** Accepts "9:5", "9:05", "09:05", "0905", "9" -> "09:05" / "09:00"; null if not a time. */
fun parseClockTime(text: String): String? {
    val t = text.trim()
    val (h, m) = when {
        ":" in t -> t.split(":").takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: return null
        t.length in 3..4 && t.all(Char::isDigit) -> t.dropLast(2) to t.takeLast(2)
        t.length in 1..2 && t.all(Char::isDigit) -> t to "0"
        else -> return null
    }
    val hour = h.toIntOrNull() ?: return null
    val minute = m.toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return LocalTime.of(hour, minute).format(hhmm)
}
