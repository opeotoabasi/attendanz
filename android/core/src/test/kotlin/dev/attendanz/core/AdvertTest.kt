package dev.attendanz.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdvertTest {
    private val token = ByteArray(10) { it.toByte() }

    @Test
    fun roundTrip() {
        val a = Advert.forWindow(ShortId(0xDEADBEEFL), 70_000, token)
        val bytes = a.encode()
        assertEquals(17, bytes.size)
        val d = Advert.decode(bytes)!!
        assertEquals(ShortId(0xDEADBEEFL), d.shortId)
        assertEquals(70_000 - 65_536, d.windowLow)
        assertArrayEquals(token, d.token)
    }

    @Test
    fun ignoresOtherPayloads() {
        assertNull(Advert.decode(null))
        assertNull(Advert.decode(ByteArray(17)))
        assertNull(Advert.decode(byteArrayOf(1) + ByteArray(14)))
        assertNull(Advert.decode(byteArrayOf(2) + ByteArray(15)))
        assertNull(Advert.decode(byteArrayOf(2) + ByteArray(17)))
    }

    @Test
    fun recoveryWithinHalfRange() {
        val trueWindow = 117_650_160L
        for (offset in listOf(-32_767L, -1_000L, -1L, 0L, 1L, 1_000L, 32_767L)) {
            assertEquals(trueWindow, Advert.recoverWindow((trueWindow % 65_536).toInt(), trueWindow + offset))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun shortIdOutOfRange() {
        ShortId(1L shl 32)
    }

    @Test
    fun shortIdHex() {
        assertEquals("0a2b3c4d", ShortId(0x0A2B3C4DL).hex)
        assertEquals(ShortId(0x0A2B3C4DL), ShortId.parse("0a2b3c4d"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun shortIdMustBeLowercase() {
        ShortId.parse("0A2B3C4D")
    }
}
