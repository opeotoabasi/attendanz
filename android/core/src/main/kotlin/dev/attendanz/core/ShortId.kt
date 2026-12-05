package dev.attendanz.core

/** A session's 32-bit short id, carried in the advert; the API writes it as 8 hex chars. */
@JvmInline
value class ShortId(val value: Long) {
    init {
        require(value in 0..0xFFFF_FFFFL) { "short id must fit in 32 bits" }
    }

    val hex: String get() = "%08x".format(value)

    override fun toString(): String = hex

    companion object {
        private val HEX = Regex("^[0-9a-f]{8}$")

        fun parse(hex: String): ShortId {
            require(HEX.matches(hex)) { "short id must be 8 lowercase hex characters" }
            return ShortId(hex.toLong(16))
        }
    }
}
