package dev.attendanz.app.sound

import dev.attendanz.core.SoundProfile

/** Whether, and in which band, this phone plays the sound token while it broadcasts (ADR 0016). */
enum class SoundMode(val wire: String, val label: String, val profile: SoundProfile?) {
    OFF("off", "Off", null),
    NEAR_ULTRASOUND("near", "Near-ultrasound (barely audible)", SoundProfile.NEAR_ULTRASOUND),
    AUDIBLE("audible", "Audible chirping", SoundProfile.AUDIBLE),
    ;

    companion object {
        fun fromWire(wire: String?): SoundMode = entries.firstOrNull { it.wire == wire } ?: OFF
    }
}

/**
 * What to tell the rep about the media volume while the sound token plays, or null if it is
 * high enough. Range depends on it more than on anything else the app controls.
 */
fun volumeWarning(volume: Int, maxVolume: Int): String? {
    if (maxVolume <= 0 || volume * 10 >= maxVolume * 9) return null
    val percent = volume * 100 / maxVolume
    return "Media volume is at $percent%. Turn it all the way up, or students further away will not hear the sound."
}

/** The tiers a session can be started with (ADR 0015). */
enum class Tier(val wire: String, val label: String, val help: String) {
    OPEN("open", "Open", "Being nearby is enough: Bluetooth or sound, no fingerprint."),
    LECTURE("lecture", "Lecture", "Bluetooth, sound or QR, with a fingerprint."),
    TUTORIAL("tutorial", "Tutorial", "Like a lecture, and a fifth of students take a selfie."),
    TEST("test", "Test", "Needs Bluetooth, sound and a selfie from everyone; sound is always on."),
    ;

    companion object {
        /** What a rep can pick. Tutorial is no longer offered; old sessions still show it. */
        val offered = listOf(OPEN, LECTURE, TEST)

        fun fromWire(wire: String?): Tier = entries.firstOrNull { it.wire == wire } ?: LECTURE
    }
}

/** A Test needs sound whatever was chosen: switching it off would fail every student. */
fun effectiveSound(tier: Tier, chosen: SoundMode): SoundMode =
    if (tier == Tier.TEST && chosen == SoundMode.OFF) SoundMode.NEAR_ULTRASOUND else chosen
