package dev.attendanz.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class ClockAndBroadcastTest {
    private var wall = 1_764_752_400_000L
    private val clock = ServerClock { wall }
    private val sid = UUID.fromString("0b6f2a1e-3c4d-4e5f-8a9b-0c1d2e3f4a5b")
    private val secret = ByteArray(32) { 7 }

    @Test
    fun observeUsesRequestMidpoint() {
        // Server said 10:00:00.000 for a request sent at wall 0 and answered at wall 200.
        clock.observe(serverMillis = 1_000_000, sentAtMillis = 0, receivedAtMillis = 200)
        assertEquals(1_000_000L - 100, clock.offsetMillis)
    }

    @Test
    fun dateHeaderPrecisionIsCentred() {
        clock.observe(serverMillis = 5_000, sentAtMillis = 5_000, receivedAtMillis = 5_000, precisionMillis = 1000)
        assertEquals(500L, clock.offsetMillis)
    }

    @Test
    fun broadcastFollowsServerTimeNotThePhoneClock() {
        // The phone's clock is 40 s slow; the server time puts us in a later window.
        clock.restore(40_000)
        val schedule = BroadcastSchedule(sid, ShortId(0x1A2B3C4DL), secret, clock)
        val frame = schedule.current()
        val expectedWindow = Token.windowAt(wall + 40_000)
        assertEquals(expectedWindow, frame.window)
        assertArrayEquals(
            Advert.forWindow(ShortId(0x1A2B3C4DL), expectedWindow, Token.derive(secret, sid, expectedWindow)).encode(),
            frame.payload,
        )
        assertEquals(Token.windowStartMillis(expectedWindow + 1), frame.validUntilMillis)
    }

    @Test
    fun nextFrameDelay() {
        wall = 15_000L * 1000 + 4_000 // 4 s into a window
        val schedule = BroadcastSchedule(sid, ShortId(1), secret, clock)
        assertEquals(11_000L, schedule.millisUntilNextFrame())
    }

    @Test
    fun heardAdvertRecoversWindowFromWrongStudentClock() {
        val broadcastWindow = Token.windowAt(wall)
        val payload = Advert.forWindow(ShortId(9), broadcastWindow, ByteArray(10)).encode()
        val studentClock = ServerClock(initialOffsetMillis = -3 * 24 * 3600 * 1000L) { wall } // 3 days slow
        val heard = HeardAdvert.from(payload, rssi = -60, clock = studentClock)!!
        assertEquals(broadcastWindow, heard.window)
    }

    @Test
    fun collectorKeepsNewestPerSessionAndFilters() {
        val c = AdvertCollector(maxAgeMillis = 20_000)
        val a1 = HeardAdvert(ShortId(1), 100, ByteArray(10), rssi = -80, heardAtMillis = 1_000)
        val a2 = HeardAdvert(ShortId(1), 101, ByteArray(10), rssi = -90, heardAtMillis = 16_000)
        val b = HeardAdvert(ShortId(2), 101, ByteArray(10), rssi = -50, heardAtMillis = 16_000)
        listOf(a1, a2, b).forEach(c::add)
        assertEquals(listOf(b, a2), c.inRange(nowMillis = 17_000))
        assertEquals(listOf(a2), c.inRange(nowMillis = 17_000, known = setOf(ShortId(1))))
        assertEquals(emptyList<HeardAdvert>(), c.inRange(nowMillis = 40_000))
    }
}
