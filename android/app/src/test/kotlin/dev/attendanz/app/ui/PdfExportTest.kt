package dev.attendanz.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class PdfExportTest {
    @Test
    fun thisMonthStartsOnTheFirstAndAllHasNoStart() {
        assertEquals("2026-12-01", PdfRange.THIS_MONTH.start(LocalDate.of(2026, 12, 10)))
        assertEquals("2027-01-01", PdfRange.THIS_MONTH.start(LocalDate.of(2027, 1, 31)))
        assertNull(PdfRange.ALL.start(LocalDate.of(2026, 12, 10)))
    }

    @Test
    fun fileNamesAreSafe() {
        assertEquals("CSC401-2026-12-10", fileSafe("CSC401-2026-12-10"))
        assertEquals("EEG-201-test", fileSafe("EEG 201/ test"))
        assertEquals("attendance", fileSafe("///"))
        assertEquals("a-b", fileSafe("../a:b"))
    }
}
