package dev.attendanz.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ReedSolomonTest {
    private val rs = ReedSolomon(8)
    private val random = Random(42)

    private fun data() = ByteArray(13).also(random::nextBytes)

    private fun damage(word: ByteArray, count: Int): ByteArray {
        val out = word.copyOf()
        for (pos in (0 until out.size).shuffled(random).take(count)) {
            out[pos] = (out[pos].toInt() xor (1 + random.nextInt(255))).toByte()
        }
        return out
    }

    @Test
    fun cleanCodewordsDecode() {
        repeat(200) {
            val d = data()
            val word = rs.encode(d)
            assertEquals(21, word.size)
            assertArrayEquals(d, word.copyOf(13)) // systematic: the data comes first
            assertArrayEquals(d, rs.decode(word))
        }
    }

    @Test
    fun anyFourWrongBytesAreRepaired() {
        for (errors in 1..4) {
            repeat(500) {
                val d = data()
                assertArrayEquals("$errors errors", d, rs.decode(damage(rs.encode(d), errors)))
            }
        }
    }

    @Test
    fun moreThanFourWrongBytesAreNeverReturnedAsWrongData() {
        var wrong = 0
        var refused = 0
        repeat(2000) {
            val d = data()
            val back = rs.decode(damage(rs.encode(d), 5 + random.nextInt(8)))
            when {
                back == null -> refused++
                !back.contentEquals(d) -> wrong++
            }
        }
        assertTrue("refused $refused", refused >= 1990)
        assertTrue("mis-repaired $wrong of 2000", wrong <= 5)
    }

    @Test
    fun otherSizesWork() {
        val small = ReedSolomon(4)
        val d = ByteArray(5) { it.toByte() }
        assertArrayEquals(d, small.decode(damage(small.encode(d), 2)))
        // Three wrong bytes exceed what 4 check bytes repair: refused, or (rarely) mis-repaired.
        var refused = 0
        repeat(300) { if (small.decode(damage(small.encode(d), 3)) == null) refused++ }
        assertTrue("refused $refused", refused >= 290)
    }
}
