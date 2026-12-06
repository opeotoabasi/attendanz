package dev.attendanz.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SignalsTest {
    private val secret = ByteArray(32) { it.toByte() }
    private val sid = UUID.fromString("0b6f2a1e-3c4d-4e5f-8a9b-0c1d2e3f4a5b")
    private val short = ShortId(0x1A2B3C4DL)

    @Test
    fun eachSignalHasItsOwnToken() {
        val ble = Token.derive(secret, sid, 100)
        val audio = Token.derive(secret, sid, 100, Signal.AUDIO)
        val qr = Token.derive(secret, sid, 100, Signal.QR)
        assertEquals(listOf(10, 6, 10), listOf(ble.size, audio.size, qr.size))
        assertTrue(!audio.contentEquals(ble.copyOf(6)))
        assertTrue(!qr.contentEquals(ble))
    }

    @Test
    fun soundFrameRoundTripsAndRefusesOtherData() {
        val f = SoundFrame.forWindow(short, 117_650_161L, ByteArray(6) { (it + 1).toByte() })
        val bytes = f.encode()
        assertEquals(SoundFrame.BYTES, bytes.size)
        val back = SoundFrame.decode(bytes)!!
        assertEquals(short, back.shortId)
        assertEquals(13_041, back.windowLow)
        assertArrayEquals(f.token, back.token)
        assertNull(SoundFrame.decode(bytes.copyOf(12)))
        assertNull(SoundFrame.decode(bytes.also { it[0] = 2 }))
        assertNull(SoundFrame.decode(null))
    }

    @Test
    fun soundWindowIsRecoveredFromTheClockLikeAnAdvert() {
        val clock = ServerClock(wallClock = { 117_650_160L * 15_000 + 4_000 })
        val frame = SoundFrame.forWindow(short, 117_650_161L, ByteArray(6))
        assertEquals(117_650_161L, HeardSignal.fromSound(frame, clock).window)
    }

    @Test
    fun qrTextIsStrict() {
        val qr = QrContent(short, 117_650_160L, ByteArray(10) { it.toByte() })
        assertNotNull(QrContent.parse(qr.text()))
        for (bad in listOf(
            "",
            "https://example.com",
            "ATZ2:1a2b3c4d:1:AAAAAAAAAAAAAA",
            "ATZ1:1A2B3C4D:1:AAAAAAAAAAAAAA", // upper case
            "ATZ1:1a2b3c4d:1:AAAAAAAAAAAAA", // short token
            "ATZ1:1a2b3c4d:1:AAAAAAAAAAAAAA ", // trailing space
            "ATZ1:1a2b3c4d:-1:AAAAAAAAAAAAAA",
            "ATZ1:1a2b3c4d:1:AAAAAAAAAAAAAA\nx",
        )) {
            assertNull(bad, QrContent.parse(bad))
        }
    }

    @Test
    fun checkinMessageHasOneProofLinePerSignalInOrder() {
        val fields = CheckinFields(
            shortId = short,
            proofs = listOf(
                Proof(Signal.QR, 7, ByteArray(10)),
                Proof(Signal.AUDIO, 8, ByteArray(6)),
                Proof(Signal.BLE, 7, ByteArray(10)),
            ),
            deviceId = UUID.fromString("9c8b7a6f-5e4d-4c3b-9a29-18f7e6d5c4b3"),
            clientTimestampMillis = 5,
            gps = null,
            queued = false,
            nonce = ByteArray(16),
        )
        val lines = fields.canonicalMessage().toString(Charsets.UTF_8).lines()
        assertEquals("attendanz-checkin-v3", lines[0])
        assertEquals(
            listOf("proof=audio,8,AAAAAAAA", "proof=ble,7,AAAAAAAAAAAAAA==", "proof=qr,7,AAAAAAAAAAAAAA=="),
            lines.filter { it.startsWith("proof=") },
        )
    }

    @Test
    fun badProofsAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { Proof(Signal.AUDIO, 1, ByteArray(10)) }
        assertThrows(IllegalArgumentException::class.java) { Proof(Signal.BLE, -1, ByteArray(10)) }
        val dup = listOf(Proof(Signal.BLE, 1, ByteArray(10)), Proof(Signal.BLE, 2, ByteArray(10)))
        assertThrows(IllegalArgumentException::class.java) {
            CheckinFields(short, dup, UUID.randomUUID(), 1, null, false, ByteArray(16))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CheckinFields(short, emptyList(), UUID.randomUUID(), 1, null, false, ByteArray(16))
        }
    }

    @Test
    fun broadcastScheduleMakesAllThreeSignals() {
        val clock = ServerClock(wallClock = { 117_650_160L * 15_000 })
        val frame = BroadcastSchedule(sid, short, secret, clock).current()
        assertArrayEquals(Token.derive(secret, sid, frame.window), frame.advert.token)
        assertArrayEquals(Token.derive(secret, sid, frame.window, Signal.AUDIO), frame.sound.token)
        assertArrayEquals(Token.derive(secret, sid, frame.window, Signal.QR), frame.qr.token)
        assertEquals(frame.window, frame.qr.window)
    }
}
