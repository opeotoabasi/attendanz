package dev.attendanz.core

import org.junit.Assert.assertEquals
import org.junit.Test

class MatricPasteTest {
    private val students = listOf(
        MatricEntry("a", "EEG/2025/001"),
        MatricEntry("b", "EEG/2025/047"),
        MatricEntry("c", "EEG/2025/048"),
        MatricEntry("d", "EEG/2025/100"),
        MatricEntry("e", null),
    )

    @Test
    fun wholeNumbersMatchInAnyCaseAndWithAnySeparator() {
        val m = MatricPaste.match("eeg/2025/047, EEG-2025-048 eeg_2025_001 EEG2025100", students)
        assertEquals(listOf("b", "c", "a", "d"), m.ids)
        assertEquals(emptyList<String>(), m.unmatched)
    }

    @Test
    fun theLastPartAloneMatchesWithOrWithoutZeros() {
        val m = MatricPaste.match("047\n48\n1\n100", students)
        assertEquals(listOf("b", "c", "a", "d"), m.ids)
    }

    @Test
    fun separatorsAreAnythingWhitespaceCommaOrSemicolon() {
        val m = MatricPaste.match("047,048;001\n\n  100  ", students)
        assertEquals(setOf("a", "b", "c", "d"), m.ids.toSet())
    }

    @Test
    fun whoIsNotOnTheCourseIsListedAsUnmatched() {
        val m = MatricPaste.match("047 EEG/2024/047 999 hello", students)
        assertEquals(listOf("b"), m.ids)
        assertEquals(listOf("EEG/2024/047", "999", "hello"), m.unmatched)
    }

    @Test
    fun aRepeatedNumberCountsOnce() {
        val m = MatricPaste.match("047 47 EEG/2025/047", students)
        assertEquals(listOf("b"), m.ids)
        assertEquals(emptyList<String>(), m.unmatched)
    }

    @Test
    fun twoStudentsWithTheSameLastPartAreNotGuessed() {
        val mixed = students + MatricEntry("f", "EEG/2024/047")
        val m = MatricPaste.match("047 EEG/2024/047", mixed)
        assertEquals(listOf("f"), m.ids)
        assertEquals(listOf("047"), m.unmatched)
    }

    @Test
    fun listNumbersAreSkipped() {
        val m = MatricPaste.match("1. EEG/2025/047\n2) EEG/2025/048\n3. 001", students)
        assertEquals(listOf("b", "c", "a"), m.ids)
        assertEquals(emptyList<String>(), m.unmatched)
    }

    @Test
    fun trailingPunctuationIsIgnoredAndNobodyWithoutAMatricIsMatched() {
        val m = MatricPaste.match("(047), \"048\". ", students)
        assertEquals(listOf("b", "c"), m.ids)
        assertEquals(emptyList<MatricEntry>(), MatricPaste.match("", students).ids.map { MatricEntry(it, null) })
    }
}
