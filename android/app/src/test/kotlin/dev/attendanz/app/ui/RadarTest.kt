package dev.attendanz.app.ui

import androidx.compose.ui.geometry.Offset
import dev.attendanz.app.net.ArrivalDto
import dev.attendanz.app.net.MyCourseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarTest {
    private fun arrival(id: String) = ArrivalDto(checkinId = id, name = "Ada Obi", receivedAt = "2026-12-12T09:00:00Z", state = "present")

    @Test
    fun anArrivalIsShownOnceHoweverOftenTheServerListsIt() {
        val first = unseen(listOf(arrival("b"), arrival("a")), emptyList())
        assertEquals(listOf("b", "a"), first.map { it.checkinId })
        assertEquals(listOf("c"), unseen(listOf(arrival("c"), arrival("b"), arrival("a")), first).map { it.checkinId })
    }

    @Test
    fun theCircleCarriesTheFirstName() {
        assertEquals("Ada", firstName("  Ada   Obi "))
        assertEquals("Ọlámidé", firstName("Ọlámidé Adéyẹmí"))
        assertEquals("?", firstName(null))
        assertEquals("?", firstName("  "))
        assertEquals("AO", initials("Ada Obi Eze"))
    }

    @Test
    fun spotsStayOnTheRadarAndDoNotMove() {
        for (i in 0 until 300) {
            val spot = spotFor("checkin-$i")
            assertEquals(spot, spotFor("checkin-$i"))
            assertTrue(spot.reach in 0.5f..0.85f)
            assertTrue(spot.angle in 0f..360f)
            assertTrue(spot.offset(100f).getDistance() < 86f)
        }
        // Spread round the dial, not bunched on one side.
        assertTrue((0 until 300).groupBy { (spotFor("checkin-$it").angle / 45).toInt() }.size == 8)
    }

    @Test
    fun aFlightStartsOnTheRadarAndEndsOnTheNumber() {
        val a = Offset(200f, 600f)
        val b = Offset(60f, 120f)
        assertEquals(a, curve(a, b, 0f))
        assertEquals(b, curve(a, b, 1f))
    }

    @Test
    fun wordsForReceiptsTimesAndPercentages() {
        assertEquals("ATZ-5360-919B", receiptNumber("5360919b-aaaa-4bbb-8ccc-0123456789ab"))
        assertEquals("23 h 41 min", timeLeft((23 * 60 + 41) * 60_000L))
        assertEquals("8 min", timeLeft(7 * 60_000L + 1))
        assertEquals("1 h", timeLeft(60 * 60_000L))
        assertEquals("0 min", timeLeft(-5))
        assertNull(MyCourseDto("c", "EEE101", "", held = 0, present = 0, toReview = 0).percent)
        assertEquals(67, MyCourseDto("c", "EEE101", "", held = 3, present = 2, toReview = 1).percent)
    }

    @Test
    fun everyoneHasThreeTabs() {
        assertEquals(listOf(Tab.TODAY, Tab.CLASS, Tab.ME), tabsFor(runs = true))
        assertEquals(listOf(Tab.TODAY, Tab.HISTORY, Tab.ME), tabsFor(runs = false))
    }

    @Test
    fun theIslandsHighlightStretchesOnTheWayAndIsWholeOnArrival() {
        assertEquals(0f to 1f, dropAt(0f))
        assertEquals(2f to 3f, dropAt(2f))
        val (start, end) = dropAt(0.5f)
        assertEquals(0.25f, start, 0.001f)
        assertEquals(1.75f, end, 0.001f)
    }
}
