package dev.attendanz.app.ui

import dev.attendanz.app.net.CourseStudentDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZonedDateTime

class PastClassDraftTest {
    private fun student(id: String, matric: String?, name: String? = null) =
        CourseStudentDto(userId = id, email = "$id@x", matricNo = matric, name = name, source = "class", signedUp = true)

    private fun draft() = PastClassDraft(
        listOf(student("c", "EEG/2025/048"), student("none", null), student("a", "EEG/2025/001"), student("b", "EEG/2025/047")),
    )

    @Test
    fun studentsAreListedByMatricWithThoseWithoutOneLast() {
        assertEquals(listOf("a", "b", "c", "none"), draft().students.map { it.userId })
    }

    @Test
    fun pastedNumbersAreTickedAndTheRestAreListed() {
        val d = draft()
        d.paste = "047 EEG/2025/001 999"
        d.tickPasted()
        assertEquals(setOf("a", "b"), d.ticked)
        assertEquals(listOf("999"), d.unmatched)
        assertEquals("", d.paste)
        d.paste = "48"
        d.tickPasted()
        assertEquals(setOf("a", "b", "c"), d.ticked) // the earlier ticks stay
        assertEquals(emptyList<String>(), d.unmatched)
    }

    @Test
    fun aTickCanBeTakenBack() {
        val d = draft()
        d.toggle("a")
        d.toggle("b")
        d.toggle("a")
        assertEquals(setOf("b"), d.ticked)
    }

    @Test
    fun theServerGetsNigerianTimeWithItsOffset() {
        val d = draft()
        assertNull(d.startsAtIso())
        d.date = "2026-12-16"
        d.time = LocalTime.of(10, 0)
        assertEquals("2026-12-16T10:00:00+01:00", d.startsAtIso())
        d.minutes = 120
        assertEquals(12, d.endsAt()!!.hour)
    }

    @Test
    fun itCanBeSavedOnlyOnceOverAndWithSomeoneTicked() {
        val d = draft()
        d.date = "2026-12-16"
        d.time = LocalTime.of(10, 0)
        val later = ZonedDateTime.of(2026, 12, 16, 12, 0, 0, 0, LAGOS)
        assertFalse(d.ready) // nobody ticked
        d.toggle("a")
        assertTrue(d.isOver(later))
        assertFalse(d.isOver(ZonedDateTime.of(2026, 12, 16, 10, 30, 0, 0, LAGOS))) // still going
        d.date = "2999-01-01"
        assertFalse(d.ready) // not over yet
    }

    @Test
    fun historySaysWhoRecordedItAndWhy() {
        assertEquals("Recorded by Ada · Taken before Attendanz", markWords("Ada", "before_attendanz"))
        assertEquals("Recorded by your class rep · Taken before Attendanz", markWords(null, "before_attendanz"))
        assertEquals("Marked by Ada: Phone dead", markWords("Ada", "phone_dead"))
        assertFalse(MarkReason.entries.any { it.wire == "before_attendanz" }) // never a choice in the dialog
    }
}
