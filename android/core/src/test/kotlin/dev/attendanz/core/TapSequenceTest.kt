package dev.attendanz.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapSequenceTest {
    @Test
    fun fiveQuickTapsOpenIt() {
        val taps = TapSequence()
        assertFalse(taps.tap(0))
        assertFalse(taps.tap(300))
        assertFalse(taps.tap(600))
        assertFalse(taps.tap(900))
        assertTrue(taps.tap(1_200))
    }

    @Test
    fun fourTapsDoNot() {
        val taps = TapSequence()
        repeat(4) { assertFalse(taps.tap(it * 200L)) }
    }

    @Test
    fun aSlowTapStartsTheCountAgain() {
        val taps = TapSequence()
        repeat(4) { assertFalse(taps.tap(it * 200L)) }
        assertFalse(taps.tap(600 + 1_501)) // too slow: this is tap one of a new count
        repeat(3) { assertFalse(taps.tap(2_300L + it * 200)) }
        assertTrue(taps.tap(2_900))
    }

    @Test
    fun aTapExactlyAtTheGapStillCounts() {
        val taps = TapSequence()
        var now = 0L
        repeat(4) {
            assertFalse(taps.tap(now))
            now += 1_500
        }
        assertTrue(taps.tap(now))
    }

    @Test
    fun itResetsAfterOpeningSoTheNextFiveAreNeeded() {
        val taps = TapSequence()
        repeat(4) { taps.tap(it * 100L) }
        assertTrue(taps.tap(400))
        repeat(4) { assertFalse(taps.tap(500 + it * 100L)) }
        assertTrue(taps.tap(900))
    }
}
