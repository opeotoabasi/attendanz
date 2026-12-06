package dev.attendanz.app.qr

import dev.attendanz.core.QrContent
import dev.attendanz.core.ShortId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The QR code drawn on the rep's phone must be readable by the student's scanner. */
class QrTest {
    private val content = QrContent(ShortId(0x1A2B3C4DL), 117_650_160L, ByteArray(10) { (it * 7).toByte() })

    /** What a camera would give: bright where the code is white, [scale] pixels per module, plus a margin. */
    private fun frame(text: String, scale: Int = 6, margin: Int = 40): Triple<ByteArray, Int, Int> {
        val m = Qr.matrix(text)
        val w = m.width * scale + 2 * margin
        val h = m.height * scale + 2 * margin
        val luma = ByteArray(w * h) { 0xF0.toByte() }
        for (y in 0 until m.height) for (x in 0 until m.width) {
            if (m[x, y]) {
                for (dy in 0 until scale) for (dx in 0 until scale) {
                    luma[(margin + y * scale + dy) * w + margin + x * scale + dx] = 0x10
                }
            }
        }
        return Triple(luma, w, h)
    }

    @Test
    fun theLiveCodeIsSmallEnoughToScanAcrossARoom() {
        val modules = Qr.matrix(content.text()).width
        assertTrue("version 3 or smaller is 29 modules, plus the quiet zone: $modules", modules <= 29 + 4)
    }

    @Test
    fun aDrawnCodeIsReadBackExactly() {
        val (luma, w, h) = frame(content.text())
        val text = Qr.read(luma, w, h)
        assertEquals(content.text(), text)
        val parsed = QrContent.parse(text!!)
        assertNotNull(parsed)
        assertEquals(content.window, parsed!!.window)
    }

    @Test
    fun theReaderHandlesARowStrideWiderThanTheImage() {
        val (luma, w, h) = frame(content.text())
        val stride = w + 24 // cameras pad their rows
        val padded = ByteArray(stride * h)
        for (y in 0 until h) System.arraycopy(luma, y * w, padded, y * stride, w)
        assertEquals(content.text(), Qr.read(padded, w, h, stride))
    }

    @Test
    fun smallAndDistantCodesAreStillRead() {
        val (luma, w, h) = frame(content.text(), scale = 3, margin = 60)
        assertEquals(content.text(), Qr.read(luma, w, h))
    }

    @Test
    fun anEmptyOrUnrelatedFrameGivesNothing() {
        assertNull(Qr.read(ByteArray(320 * 240) { 0x80.toByte() }, 320, 240))
        val noise = java.util.Random(3).let { r -> ByteArray(320 * 240) { r.nextInt(256).toByte() } }
        assertNull(Qr.read(noise, 320, 240))
    }

    @Test
    fun anotherQrCodeIsReadButIsNotAnAttendanzCode() {
        val (luma, w, h) = frame("https://example.com/win-a-prize")
        val text = Qr.read(luma, w, h)
        assertEquals("https://example.com/win-a-prize", text)
        assertNull(QrContent.parse(text!!)) // ignored by the check-in
    }
}
