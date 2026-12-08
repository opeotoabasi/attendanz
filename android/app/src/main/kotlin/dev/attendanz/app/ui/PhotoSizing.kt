package dev.attendanz.app.ui

/** The longest side of a photo sent to the server. */
const val PHOTO_MAX_SIDE = 640

/** Smaller than the server's limit of 200,000 bytes, with room to spare. */
const val PHOTO_MAX_BYTES = 150_000

/** [width] x [height] scaled down (never up) so the longest side is at most [maxSide]. */
fun fittedSize(width: Int, height: Int, maxSide: Int = PHOTO_MAX_SIDE): Pair<Int, Int> {
    val longest = maxOf(width, height)
    if (longest <= maxSide) return width to height
    return maxOf(1, width * maxSide / longest) to maxOf(1, height * maxSide / longest)
}
