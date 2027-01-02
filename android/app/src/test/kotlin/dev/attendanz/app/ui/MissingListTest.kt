package dev.attendanz.app.ui

import dev.attendanz.app.net.RegisterRowDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MissingListTest {
    private fun row(matric: String?, name: String?, email: String) =
        RegisterRowDto(userId = "u", matricNo = matric, name = name, email = email, state = "absent")

    @Test
    fun theMessageListsMatricNumberAndNameForWhatsApp() {
        val text = missingMessage(
            "EEE101: Circuits",
            "Thu 10 Dec 10:00",
            listOf(row("EEG/2025/002", "Eze Obi", "e@x.ng"), row("EEG/2025/067", null, "t.ade.eeg2025067@student.oauife.edu.ng")),
            total = 58,
        )
        assertEquals(
            "*EEE101: Circuits*\nThu 10 Dec 10:00\n\n" +
                "Not checked in yet (2 of 58):\n" +
                "1. EEG/2025/002 Eze Obi\n" +
                "2. EEG/2025/067 t.ade.eeg2025067\n\n" +
                "Please open Attendanz and check in.",
            text,
        )
    }

    @Test
    fun emailAddressesNeverGoIntoTheMessage() {
        val text = missingMessage("C", "now", listOf(row("EEG/2025/002", "Eze", "secret@student.oauife.edu.ng")), 3)
        assertFalse("@" in text)
    }

    @Test
    fun whenEveryoneIsInTheMessageSaysSo() {
        assertEquals("*C*\nnow\n\nEveryone has checked in (3 of 3). Thank you!", missingMessage("C", "now", emptyList(), 3))
    }

    @Test
    fun aStudentWithNoMatricNumberIsStillListed() {
        assertEquals(
            true,
            "1. Ada" in missingMessage("C", "now", listOf(row(null, "Ada", "a@x.ng")), 1),
        )
    }

    @Test
    fun searchFindsByNameOrMatricIgnoringCase() {
        val rows = listOf(row("EEG/2025/002", "Eze Obi", "e@x.ng"), row("EEG/2025/067", "Tolu Ade", "t@x.ng"))
        assertEquals(rows, matching(rows, "  "))
        assertEquals(listOf(rows[1]), matching(rows, "tolu"))
        assertEquals(listOf(rows[0]), matching(rows, "2025/002"))
        assertEquals(emptyList<RegisterRowDto>(), matching(rows, "nobody"))
    }

    @Test
    fun iphoneAndNoReasonReadPlainly() {
        assertEquals("Marked by Ada: iPhone user", markWords("Ada", "iphone"))
        assertEquals("Marked by Ada", markWords("Ada", "no_reason"))
        assertEquals("Marked by hand", markWords(null, "no_reason"))
        assertEquals(MarkReason.IPHONE, MarkReason.entries.first())
        assertEquals(MarkReason.NO_REASON, MarkReason.entries.last())
    }
}
