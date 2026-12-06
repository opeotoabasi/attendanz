package dev.attendanz.core

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull

class LectureWindowTest {
    private val start = 10 * 3_600_000L
    private val end = 12 * 3_600_000L
    private val quarter = 15 * 60_000L

    @Test
    fun opensFifteenMinutesBeforeAndClosesAtTheEnd() {
        assertNotNull(LectureWindow.problem(start - quarter - 1, start, end))
        assertNull(LectureWindow.problem(start - quarter, start, end))
        assertNull(LectureWindow.problem(start + 1, start, end))
        assertNull(LectureWindow.problem(end, start, end))
        assertNotNull(LectureWindow.problem(end + 1, start, end))
    }

    @Test
    fun saysWhy() {
        assertEquals(
            "Too early: you can start 15 minutes before the lecture.",
            LectureWindow.problem(start - 2 * quarter, start, end),
        )
        assertEquals("That lecture is over.", LectureWindow.problem(end + quarter, start, end))
    }
}
