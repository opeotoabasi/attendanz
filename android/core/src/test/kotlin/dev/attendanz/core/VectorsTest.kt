package dev.attendanz.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.UUID

/**
 * The shared test vectors (docs/test-vectors/checkin-v3.json) must match this code, exactly
 * as they match the backend. A single byte of difference makes every check-in fail.
 */
class VectorsTest {
    private val v: JsonObject = run {
        val dir = System.getProperty("attendanz.vectors") ?: error("attendanz.vectors not set")
        Json.parseToJsonElement(File(dir, "checkin-v3.json").readText()).jsonObject
    }
    private val json = Json { ignoreUnknownKeys = false }

    private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun str(o: JsonObject, k: String) = o.getValue(k).jsonPrimitive.content

    @Test
    fun tokens() {
        val secret = hex(str(v, "session_secret_hex"))
        val sid = UUID.fromString(str(v, "session_id"))
        assertEquals(Token.WINDOW_SECONDS, v.getValue("window_seconds").jsonPrimitive.long)
        for (t in v.getValue("tokens").jsonArray.map { it.jsonObject }) {
            val window = t.getValue("window").jsonPrimitive.long
            assertEquals(window, Token.windowAt(t.getValue("unix_time").jsonPrimitive.long * 1000))
            assertArrayEquals(hex(str(t, "token_hex")), Token.derive(secret, sid, window))
            assertArrayEquals(hex(str(t, "audio_token_hex")), Token.derive(secret, sid, window, Signal.AUDIO))
            assertArrayEquals(hex(str(t, "qr_token_hex")), Token.derive(secret, sid, window, Signal.QR))
        }
    }

    @Test
    fun advert() {
        val a = v.getValue("advert").jsonObject
        val window = a.getValue("window").jsonPrimitive.long
        val token = Token.derive(hex(str(v, "session_secret_hex")), UUID.fromString(str(v, "session_id")), window)
        val advert = Advert.forWindow(ShortId.parse(str(a, "short_id_hex")), window, token)
        assertArrayEquals(hex(str(a, "payload_hex")), advert.encode())
        assertEquals(Advert.VERSION, a.getValue("version").jsonPrimitive.int)
        assertEquals(Advert.MANUFACTURER_ID, a.getValue("manufacturer_id").jsonPrimitive.int)
        val decoded = Advert.decode(hex(str(a, "payload_hex")))!!
        assertEquals(a.getValue("window_low").jsonPrimitive.int, decoded.windowLow)
        assertEquals(ShortId.parse(str(a, "short_id_hex")), decoded.shortId)
        assertArrayEquals(token, decoded.token)
    }

    @Test
    fun soundFrame() {
        val f = v.getValue("sound_frame").jsonObject
        val window = f.getValue("window").jsonPrimitive.long
        val token = Token.derive(
            hex(str(v, "session_secret_hex")), UUID.fromString(str(v, "session_id")), window, Signal.AUDIO,
        )
        assertArrayEquals(hex(str(f, "audio_token_hex")), token)
        val frame = SoundFrame.forWindow(ShortId.parse(str(f, "short_id_hex")), window, token)
        assertArrayEquals(hex(str(f, "frame_hex")), frame.encode())
        assertEquals(f.getValue("window_low").jsonPrimitive.int, frame.windowLow)
        val decoded = SoundFrame.decode(hex(str(f, "frame_hex")))!!
        assertEquals(frame.shortId, decoded.shortId)
        assertArrayEquals(token, decoded.token)
    }

    @Test
    fun qrText() {
        val q = v.getValue("qr").jsonObject
        val window = q.getValue("window").jsonPrimitive.long
        val token = Token.derive(
            hex(str(v, "session_secret_hex")), UUID.fromString(str(v, "session_id")), window, Signal.QR,
        )
        assertArrayEquals(hex(str(q, "qr_token_hex")), token)
        val shortId = ShortId.parse(str(v.getValue("advert").jsonObject, "short_id_hex"))
        assertEquals(str(q, "text"), QrContent(shortId, window, token).text())
        val parsed = QrContent.parse(str(q, "text"))!!
        assertEquals(window, parsed.window)
        assertArrayEquals(token, parsed.token)
    }

    @Test
    fun windowRecovery() {
        for (c in v.getValue("window_recovery").jsonArray.map { it.jsonObject }) {
            assertEquals(
                c.toString(),
                c.getValue("window").jsonPrimitive.long,
                Advert.recoverWindow(c.getValue("window_low").jsonPrimitive.int, c.getValue("estimate").jsonPrimitive.long),
            )
        }
    }

    @Test
    fun checkinCanonicalMessageAndSignature() {
        val c = v.getValue("checkin").jsonObject
        val payload = json.decodeFromString(CheckinPayload.serializer(), c.getValue("json").toString())
        val message = payload.fields().canonicalMessage()
        assertEquals(str(c, "canonical_message"), message.toString(Charsets.UTF_8))

        // Re-encoding gives the same JSON the backend generated.
        val reencoded = payload.fields().toPayload(payload.signatureBytes())
        assertEquals(payload, reencoded)

        val key = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(str(c, "public_key_spki_b64"))))
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(key)
        verifier.update(message)
        assertTrue("vector signature must verify", verifier.verify(payload.signatureBytes()))
    }

    @Test
    fun selfie() {
        val s = v.getValue("selfie").jsonObject
        val c = v.getValue("checkin").jsonObject
        val photo = Base64.getDecoder().decode(str(s, "jpeg_b64"))
        val plain = json.decodeFromJsonElement(CheckinPayload.serializer(), c.getValue("json"))
        val withPhoto = plain.copy(selfie = str(s, "jpeg_b64")).fields()
        assertEquals(str(s, "canonical_message"), String(withPhoto.canonicalMessage(), Charsets.UTF_8))
        val sent = withPhoto.toPayload(byteArrayOf(1))
        assertArrayEquals(photo, Base64.getDecoder().decode(sent.selfie))

        assertEquals(
            s.getValue("gestures").jsonArray.map { it.jsonPrimitive.content },
            Gesture.entries.map { it.wire },
        )
        for (choice in s.getValue("choices").jsonArray.map { it.jsonObject }) {
            val shortId = ShortId.parse(str(choice, "short_id_hex"))
            val user = UUID.fromString(str(choice, "user_id"))
            assertEquals(str(choice, "gesture"), Selfies.gestureFor(shortId, user).wire)
            assertEquals(str(choice, "tutorial_sampled").toBoolean(), Selfies.tutorialSampled(shortId, user))
        }
    }

    @Test
    fun whenASelfieIsNeeded() {
        val choices = v.getValue("selfie").jsonObject.getValue("choices").jsonArray.map { it.jsonObject }
        val sampled = choices.first { str(it, "tutorial_sampled").toBoolean() }
        val spared = choices.first { !str(it, "tutorial_sampled").toBoolean() }
        fun needed(c: JsonObject, tier: String?, newPhone: Boolean = false, noKey: Boolean = false) = Selfies.needed(
            tier, ShortId.parse(str(c, "short_id_hex")), UUID.fromString(str(c, "user_id")), newPhone, noKey,
        )
        // An Open class asks only a new phone for a selfie (ADR 0024).
        assertFalse(needed(spared, "open", noKey = true))
        assertTrue(needed(spared, "open", newPhone = true))
        assertTrue(needed(spared, "test"))
        assertTrue(needed(sampled, "tutorial"))
        assertTrue(!needed(spared, "tutorial"))
        assertTrue(!needed(sampled, "lecture"))
        assertTrue(!needed(sampled, null))
        assertTrue(needed(spared, "lecture", newPhone = true))
        assertTrue(needed(spared, null, noKey = true))
    }
}
