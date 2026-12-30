package dev.attendanz.app.ui

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToLong

// Plain helpers for the stats screen (ADR 0035): Nigerian time, wording and chart columns.

private val WAT: ZoneOffset = ZoneOffset.ofHours(1)
private val HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/** "10:30" in Nigerian time, from a server time such as 2026-12-03T09:30:00Z. */
fun watTime(iso: String): String = runCatching {
    OffsetDateTime.parse(iso).withOffsetSameInstant(WAT).format(HOUR_MINUTE)
}.getOrDefault(iso)

/** The Nigerian calendar day (yyyy-MM-dd) of a server time. */
fun watDay(iso: String): String = runCatching {
    OffsetDateTime.parse(iso).withOffsetSameInstant(WAT).toLocalDate().toString()
}.getOrDefault(iso.take(10))

/**
 * The day shown after stepping [by] days from [shown]. Null means "today": stepping onto or
 * past [today] goes back to the live day, which the server fills in itself.
 */
fun steppedDay(shown: String, today: String, by: Int): String? {
    val next = runCatching { LocalDate.parse(shown).plusDays(by.toLong()) }.getOrNull() ?: return null
    val now = runCatching { LocalDate.parse(today) }.getOrNull() ?: return null
    return if (next >= now) null else next.toString()
}

/** "42 ms", "1.2 s". */
fun millis(ms: Double): String = if (ms < 1000) "${ms.roundToLong()} ms" else String.format(Locale.ENGLISH, "%.1f s", ms / 1000)

/** A total: 12, or 3.5 when it is not whole. */
fun statValue(v: Double): String = if (v == Math.rint(v)) v.toLong().toString() else String.format(Locale.ENGLISH, "%.1f", v)

/** What the server calls a counter, in words. */
fun counterTitle(name: String): String = when {
    name == "selfie_deleted_reviewed" -> "Selfies deleted after review"
    name == "selfie_deleted_expired" -> "Selfies deleted after 7 days"
    name == "checkin_metadata_cleared" -> "Check-in details cleared"
    name == "join_request_deleted" -> "Unapproved sign-ups deleted"
    name == "demo_class_deleted" -> "Demo classes deleted"
    name.startsWith("checkin_rejected_") -> "Check-ins refused: " + name.removePrefix("checkin_rejected_").replace('_', ' ')
    else -> name.replace('_', ' ')
}

/** One bar of a chart: the buckets [from]..[to] (inclusive) added or maxed together. */
data class Column(val from: Int, val to: Int, val value: Float, val extra: Float)

/**
 * At most [maxColumns] columns from [values] (and [extras], drawn as part of the bar), with
 * neighbours grouped. Counts are added up ([sum]); times keep their worst ([sum] = false).
 */
fun columns(values: List<Float>, extras: List<Float> = emptyList(), maxColumns: Int = 96, sum: Boolean = true): List<Column> {
    if (values.isEmpty()) return emptyList()
    val size = ceil(values.size / maxColumns.toDouble()).toInt().coerceAtLeast(1)
    return values.indices.chunked(size).map { group ->
        val v = group.map { values[it] }
        val x = group.map { extras.getOrElse(it) { 0f } }
        Column(group.first(), group.last(), if (sum) v.sum() else v.max(), if (sum) x.sum() else x.max())
    }
}

/**
 * Timings arrive only for buckets that had traffic. This lines them up by time, with zero for
 * the quiet ones, from the first to the last, [minutes] apart.
 */
fun denseByTime(starts: List<String>, values: List<Double>, minutes: Int): Pair<String, List<Float>>? {
    if (starts.isEmpty() || minutes < 1) return null
    val at = starts.map { Instant.from(OffsetDateTime.parse(it)).epochSecond / 60 }
    val first = at.min()
    val out = FloatArray(((at.max() - first) / minutes).toInt() + 1)
    at.forEachIndexed { i, minute -> out[((minute - first) / minutes).toInt()] = values[i].toFloat() }
    return starts[at.indexOf(first)] to out.toList()
}
