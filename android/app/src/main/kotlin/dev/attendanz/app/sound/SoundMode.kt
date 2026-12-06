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

/** The tiers a session can be started with (ADR 0015). */
enum class Tier(val wire: String, val label: String, val help: String) {
    LECTURE("lecture", "Lecture", "Bluetooth, sound or QR."),
    TUTORIAL("tutorial", "Tutorial", "Same as a lecture for now."),
    TEST("test", "Test", "Needs Bluetooth and sound; sound is always on."),
    ;

    companion object {
        fun fromWire(wire: String?): Tier = entries.firstOrNull { it.wire == wire } ?: LECTURE
    }
}

/** A Test needs sound whatever was chosen: switching it off would fail every student. */
fun effectiveSound(tier: Tier, chosen: SoundMode): SoundMode =
    if (tier == Tier.TEST && chosen == SoundMode.OFF) SoundMode.NEAR_ULTRASOUND else chosen
