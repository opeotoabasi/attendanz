package dev.attendanz.core

import java.security.MessageDigest
import java.util.UUID

/** What the student is asked to do in a selfie, so an old picture does not pass (ADR 0020). */
enum class Gesture(val wire: String, val instruction: String) {
    TWO_FINGERS("two_fingers", "Hold up two fingers"),
    THUMBS_UP("thumbs_up", "Give a thumbs up"),
    OPEN_PALM("open_palm", "Show your open palm"),
    TOUCH_EAR("touch_ear", "Touch your ear"),
    TOUCH_NOSE("touch_nose", "Touch your nose"),
    ;

    companion object {
        fun fromWire(wire: String?): Gesture? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * When a check-in needs a selfie and which gesture it asks for (docs/token-spec.md, section
 * 8). Worked out on the phone so it works with no internet; the server works out the same.
 */
object Selfies {
    private const val TUTORIAL_SAMPLE_ONE_IN = 5

    private fun number(text: String): Long {
        val hash = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return hash.take(4).fold(0L) { n, b -> (n shl 8) or (b.toLong() and 0xFF) }
    }

    private fun key(kind: String, shortId: ShortId, userId: UUID) =
        "attendanz-$kind|${shortId.hex}|${userId.toString().lowercase()}"

    fun tutorialSampled(shortId: ShortId, userId: UUID): Boolean =
        number(key("sample", shortId, userId)) % TUTORIAL_SAMPLE_ONE_IN == 0L

    fun gestureFor(shortId: ShortId, userId: UUID): Gesture =
        Gesture.entries[(number(key("gesture", shortId, userId)) % Gesture.entries.size).toInt()]

    /**
     * [tier] is null when the phone does not know it (offline): then only the phone's own
     * state asks for a selfie, and the server sends a Test without one to review.
     */
    fun needed(tier: String?, shortId: ShortId, userId: UUID, newPhone: Boolean, noFingerprintKey: Boolean): Boolean =
        newPhone ||
            (tier != "open" && (noFingerprintKey || tier == "test" || (tier == "tutorial" && tutorialSampled(shortId, userId))))
}
