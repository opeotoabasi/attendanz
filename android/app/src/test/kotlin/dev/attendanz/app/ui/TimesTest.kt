package dev.attendanz.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimesTest {
    @Test
    fun acceptsTheWaysPeopleTypeTimes() {
        assertEquals("09:05", parseClockTime("9:05"))
        assertEquals("09:05", parseClockTime("09:05"))
        assertEquals("09:05", parseClockTime("9:5"))
        assertEquals("09:05", parseClockTime("0905"))
        assertEquals("09:05", parseClockTime("905"))
        assertEquals("09:00", parseClockTime("9"))
        assertEquals("14:30", parseClockTime(" 14:30 "))
        assertEquals("00:00", parseClockTime("0:00"))
        assertEquals("23:59", parseClockTime("23:59"))
    }

    @Test
    fun countsDownInWholeSeconds() {
        assertEquals("05:00", clockLeft(300_000))
        assertEquals("04:12", clockLeft(251_001)) // rounded up: 00:00 is only the end
        assertEquals("00:01", clockLeft(1))
        assertEquals("00:00", clockLeft(0))
        assertEquals("00:00", clockLeft(-5_000))
        assertEquals("1:04:12", clockLeft(3_852_000))
    }

    @Test
    fun refusesWhatIsNotATime() {
        for (bad in listOf("", " ", "24:00", "9:60", "abc", "9:xx", ":30", "9:05:00", "12345", "-1", "9.30")) {
            assertNull(bad, parseClockTime(bad))
        }
    }

    @Test
    fun showsServerTimesInLagos() {
        assertEquals("10:00", clockTime("2026-12-03T09:00:00Z"))
        assertEquals("10:00", clockTime("2026-12-03T10:00:00+01:00"))
        assertEquals("Thu 3 Dec", dayLabel("2026-12-03"))
        assertEquals("Mon", weekdayName(1))
        assertEquals("10:00", shortTime("10:00:00"))
    }
}
