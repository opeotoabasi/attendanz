package dev.attendanz.core

/**
 * Reed-Solomon error correction over GF(256) (field polynomial 0x11D, generator roots
 * alpha^0 .. alpha^(parity-1)), so the sound token survives damaged tones (ADR 0016).
 *
 * A codeword is the data followed by [parity] check bytes; up to parity/2 wrong bytes are
 * repaired. Written here, in plain Kotlin, so it can be tested without a phone.
 */
class ReedSolomon(val parity: Int = 8) {
    init {
        require(parity in 2..64 && parity % 2 == 0) { "parity must be even, 2..64" }
    }

    private val generator: IntArray = run {
        var g = intArrayOf(1) // highest degree first
        for (i in 0 until parity) g = polyMul(g, intArrayOf(1, EXP[i]))
        g
    }

    fun encode(data: ByteArray): ByteArray {
        require(data.isNotEmpty() && data.size + parity <= 255) { "data must be 1..${255 - parity} bytes" }
        val work = IntArray(data.size + parity)
        for (i in data.indices) work[i] = data[i].toInt() and 0xFF
        for (i in data.indices) {
            val coef = work[i]
            if (coef != 0) for (j in 1..parity) work[i + j] = work[i + j] xor mul(generator[j], coef)
        }
        val out = ByteArray(data.size + parity)
        for (i in data.indices) out[i] = data[i]
        for (j in 0 until parity) out[data.size + j] = work[data.size + j].toByte()
        return out
    }

    /** The repaired data bytes, or null if the codeword is too damaged to repair. */
    fun decode(codeword: ByteArray): ByteArray? {
        val n = codeword.size
        require(n > parity && n <= 255) { "codeword must be ${parity + 1}..255 bytes" }
        val c = IntArray(n) { codeword[it].toInt() and 0xFF }
        val s = IntArray(parity) { j ->
            var acc = 0
            for (x in c) acc = mul(acc, EXP[j]) xor x
            acc
        }
        if (s.all { it == 0 }) return codeword.copyOf(n - parity)

        // Berlekamp-Massey: the error locator polynomial, lowest degree first.
        var loc = intArrayOf(1)
        var prev = intArrayOf(1)
        var l = 0
        var shift = 1
        var prevDisc = 1
        for (i in 0 until parity) {
            var d = s[i]
            for (k in 1..l) if (k < loc.size) d = d xor mul(loc[k], s[i - k])
            if (d == 0) {
                shift++
            } else if (2 * l <= i) {
                val old = loc
                loc = polyAddLow(loc, polyScaleShiftLow(prev, div(d, prevDisc), shift))
                l = i + 1 - l
                prev = old
                prevDisc = d
                shift = 1
            } else {
                loc = polyAddLow(loc, polyScaleShiftLow(prev, div(d, prevDisc), shift))
                shift++
            }
        }
        val errors = loc.size - 1 - loc.reversed().takeWhile { it == 0 }.size
        if (l > parity / 2 || errors != l) return null

        // Chien search: positions p (power of alpha) where the locator vanishes at alpha^-p.
        val positions = ArrayList<Int>()
        for (p in 0 until n) {
            var acc = 0
            val inv = EXP[(255 - p) % 255]
            var pow = 1
            for (coef in loc) {
                acc = acc xor mul(coef, pow)
                pow = mul(pow, inv)
            }
            if (acc == 0) positions += p
        }
        if (positions.size != l) return null

        // Forney: the error values. omega = S(x) * loc(x) mod x^parity.
        val omega = IntArray(parity)
        for (i in 0 until parity) {
            var acc = 0
            for (k in 0..minOf(i, loc.size - 1)) acc = acc xor mul(loc[k], s[i - k])
            omega[i] = acc
        }
        for (p in positions) {
            val xInv = EXP[(255 - p) % 255]
            var num = 0
            var pow = 1
            for (coef in omega) {
                num = num xor mul(coef, pow)
                pow = mul(pow, xInv)
            }
            var den = 0 // formal derivative: only odd-degree terms survive in GF(2^8)
            for (k in 1 until loc.size step 2) den = den xor mul(loc[k], expPow(xInv, k - 1))
            if (den == 0) return null
            val magnitude = mul(EXP[p], div(num, den))
            c[n - 1 - p] = c[n - 1 - p] xor magnitude
        }
        // A correct repair leaves every syndrome zero; anything else was a mis-repair.
        for (j in 0 until parity) {
            var acc = 0
            for (x in c) acc = mul(acc, EXP[j]) xor x
            if (acc != 0) return null
        }
        return ByteArray(n - parity) { c[it].toByte() }
    }

    private fun expPow(x: Int, e: Int): Int {
        var r = 1
        repeat(e) { r = mul(r, x) }
        return r
    }

    private fun polyMul(a: IntArray, b: IntArray): IntArray {
        val out = IntArray(a.size + b.size - 1)
        for (i in a.indices) for (j in b.indices) out[i + j] = out[i + j] xor mul(a[i], b[j])
        return out
    }

    /** Lowest-degree-first polynomials: a + b. */
    private fun polyAddLow(a: IntArray, b: IntArray): IntArray {
        val out = IntArray(maxOf(a.size, b.size))
        for (i in a.indices) out[i] = a[i]
        for (i in b.indices) out[i] = out[i] xor b[i]
        return out
    }

    /** Lowest-degree-first: scale * x^shift * p. */
    private fun polyScaleShiftLow(p: IntArray, scale: Int, shift: Int): IntArray {
        val out = IntArray(p.size + shift)
        for (i in p.indices) out[i + shift] = mul(p[i], scale)
        return out
    }

    private companion object {
        val EXP = IntArray(512)
        val LOG = IntArray(256)

        init {
            var x = 1
            for (i in 0 until 255) {
                EXP[i] = x
                LOG[x] = i
                x = x shl 1
                if (x and 0x100 != 0) x = x xor 0x11D
            }
            for (i in 255 until 512) EXP[i] = EXP[i - 255]
        }

        fun mul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

        fun div(a: Int, b: Int): Int {
            require(b != 0) { "division by zero in GF(256)" }
            return if (a == 0) 0 else EXP[LOG[a] + 255 - LOG[b]]
        }
    }
}
