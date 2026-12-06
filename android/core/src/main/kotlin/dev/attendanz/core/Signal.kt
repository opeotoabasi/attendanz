package dev.attendanz.core

/**
 * The room signals that carry a token (docs/token-spec.md, section 2). Each has its own token,
 * so hearing one gives nothing towards another. GPS is not a room signal: it is an optional
 * sanity check sent beside the proofs.
 */
enum class Signal(val wire: String, val tokenBytes: Int, internal val label: ByteArray) {
    AUDIO("audio", 6, "audio".toByteArray(Charsets.US_ASCII)),
    BLE("ble", 10, ByteArray(0)),
    QR("qr", 10, "qr".toByteArray(Charsets.US_ASCII)),
    ;

    companion object {
        fun fromWire(name: String): Signal =
            entries.firstOrNull { it.wire == name } ?: throw IllegalArgumentException("unknown signal $name")
    }
}
