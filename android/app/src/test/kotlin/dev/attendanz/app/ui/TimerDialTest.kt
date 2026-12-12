package dev.attendanz.app.ui

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerDialTest {
    private val c = Offset(100f, 100f)

    @Test
    fun aTouchReadsLikeAClockFace() {
        assertEquals(0f, minutesAt(Offset(100f, 0f), c), 0.01f)
        assertEquals(15f, minutesAt(Offset(200f, 100f), c), 0.01f)
        assertEquals(30f, minutesAt(Offset(100f, 200f), c), 0.01f)
        assertEquals(45f, minutesAt(Offset(0f, 100f), c), 0.01f)
    }

    @Test
    fun turningPastTheTopStopsInsteadOfJumping() {
        assertEquals(12f, turned(10f, 10f, 12f), 0.01f)
        assertEquals(60f, turned(59f, 59f, 2f), 0.01f) // over the top: held at the hour
        assertEquals(1f, turned(2f, 2f, 58f), 0.01f) // back over the top: held at a minute
        assertEquals(55f, turned(58f, 3f, 0f), 0.01f)
    }

    @Test
    fun theOpeningTicksEachStudentAfterTheBeamPassesAndAllByTheEnd() {
        for (i in 0..5) {
            assertEquals(0f, foundAt(0f, i), 0f)
            assertEquals(1f, foundAt(1f, i), 0f)
            if (i > 0) assertTrue(foundAt(0.5f, i) <= foundAt(0.5f, i - 1))
        }
    }
}
