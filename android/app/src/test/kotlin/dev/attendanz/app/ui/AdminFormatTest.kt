package dev.attendanz.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdminFormatTest {
    @Test
    fun serverTimesShowInNigerianTime() {
        assertEquals("10:30", watTime("2026-12-03T09:30:00Z"))
        assertEquals("00:05", watTime("2026-12-02T23:05:00+00:00"))
        assertEquals("not a time", watTime("not a time"))
    }

    @Test
    fun theNigerianDayCanDifferFromTheUtcDay() {
        assertEquals("2026-12-03", watDay("2026-12-02T23:30:00Z"))
        assertEquals("2026-12-02", watDay("2026-12-02T22:59:00Z"))
    }

    @Test
    fun steppingBackGoesToAnEarlierDay() {
        assertEquals("2026-12-02", steppedDay("2026-12-03", today = "2026-12-03", by = -1))
        assertEquals("2026-12-01", steppedDay("2026-12-02", today = "2026-12-03", by = -1))
    }

    @Test
    fun steppingOntoOrPastTodayGoesBackToTheLiveDay() {
        assertNull(steppedDay("2026-12-02", today = "2026-12-03", by = 1))
        assertNull(steppedDay("2026-12-03", today = "2026-12-03", by = 1))
        assertEquals("2026-12-02", steppedDay("2026-12-01", today = "2026-12-03", by = 1))
    }

    @Test
    fun timesAndTotalsReadWell() {
        assertEquals("42 ms", millis(41.6))
        assertEquals("999 ms", millis(999.0))
        assertEquals("1.2 s", millis(1234.0))
        assertEquals("12", statValue(12.0))
        assertEquals("3.5", statValue(3.5))
        assertEquals("0", statValue(0.0))
    }

    @Test
    fun countersAreNamedInWords() {
        assertEquals("Selfies deleted after review", counterTitle("selfie_deleted_reviewed"))
        assertEquals("Selfies deleted after 7 days", counterTitle("selfie_deleted_expired"))
        assertEquals("Check-ins refused: bad signature", counterTitle("checkin_rejected_bad_signature"))
        assertEquals("something new", counterTitle("something_new"))
    }

    @Test
    fun fewBucketsStayAsTheyAre() {
        val c = columns(listOf(1f, 2f, 3f), listOf(0f, 1f, 0f), maxColumns = 96)
        assertEquals(3, c.size)
        assertEquals(listOf(0 to 0, 1 to 1, 2 to 2), c.map { it.from to it.to })
        assertEquals(1f, c[1].extra, 0f)
    }

    @Test
    fun manyBucketsAreGroupedAndCountsAddUp() {
        val values = List(1440) { 1f }
        val c = columns(values, List(1440) { 0.5f }, maxColumns = 96)
        assertEquals(96, c.size)
        assertEquals(1440f, c.sumOf { it.value.toDouble() }.toFloat(), 0f)
        assertEquals(720f, c.sumOf { it.extra.toDouble() }.toFloat(), 0f)
        assertEquals(0, c.first().from)
        assertEquals(1439, c.last().to)
        assertEquals(15, c.first().to - c.first().from + 1)
    }

    @Test
    fun timesKeepTheirWorstWhenGrouped() {
        val c = columns(listOf(10f, 90f, 30f, 20f), maxColumns = 2, sum = false)
        assertEquals(listOf(90f, 30f), c.map { it.value })
    }

    @Test
    fun noBucketsMakeNoColumns() {
        assertEquals(emptyList<Column>(), columns(emptyList()))
    }

    @Test
    fun quietBucketsAreFilledWithZeroInTimeOrder() {
        val (first, series) = denseByTime(
            starts = listOf("2026-12-03T09:00:00Z", "2026-12-03T09:30:00Z", "2026-12-03T10:30:00Z"),
            values = listOf(40.0, 60.0, 80.0),
            minutes = 30,
        )!!
        assertEquals("2026-12-03T09:00:00Z", first)
        assertEquals(listOf(40f, 60f, 0f, 80f), series)
    }

    @Test
    fun noTimingsMakeNoSeries() {
        assertNull(denseByTime(emptyList(), emptyList(), 30))
    }
}
