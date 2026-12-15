package app.lanotify.adv.icons

/**
 * Pure pixel-art downsampling for LaMetric's 8x8 icon area.
 *
 * Takes an opaque ARGB bitmap's pixels and box-averages them down to
 * [target]x[target], then boosts saturation and contrast slightly so the
 * tiny icon reads well on the LED matrix.
 */
object PixArt {

    const val TARGET = 8
    const val SATURATION = 1.35f
    const val CONTRAST = 1.18f

    /**
     * @param argb opaque pixels (alpha ignored; composite onto a background first)
     * @param width source width, [height] source height
     * @return `target * target` ARGB opaque pixels (alpha 0xFF)
     */
    fun downsample(argb: IntArray, width: Int, height: Int, target: Int = TARGET): IntArray {
        require(width > 0 && height > 0) { "source bitmap must not be empty" }
        require(target > 0) { "target must be positive" }
        val out = IntArray(target * target)
        for (oy in 0 until target) {
            val y0 = oy * height / target
            val y1 = ((oy + 1) * height / target).coerceAtLeast(y0 + 1).coerceAtMost(height)
            for (ox in 0 until target) {
                val x0 = ox * width / target
                val x1 = ((ox + 1) * width / target).coerceAtLeast(x0 + 1).coerceAtMost(width)
                var rSum = 0; var gSum = 0; var bSum = 0; var count = 0
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        val p = argb[y * width + x]
                        rSum += (p shr 16) and 0xFF
                        gSum += (p shr 8) and 0xFF
                        bSum += p and 0xFF
                        count++
                    }
                }
                if (count == 0) {
                    out[oy * target + ox] = 0xFF000000.toInt()
                    continue
                }
                val r = rSum.toFloat() / count
                val g = gSum.toFloat() / count
                val b = bSum.toFloat() / count
                out[oy * target + ox] = boost(r, g, b)
            }
        }
        return out
    }

    /** Saturation + contrast boost around mid-grey. */
    private fun boost(rIn: Float, gIn: Float, bIn: Float): Int {
        val luma = 0.2126f * rIn + 0.7152f * gIn + 0.0722f * bIn
        var r = luma + (rIn - luma) * SATURATION
        var g = luma + (gIn - luma) * SATURATION
        var b = luma + (bIn - luma) * SATURATION
        r = 128f + (r - 128f) * CONTRAST
        g = 128f + (g - 128f) * CONTRAST
        b = 128f + (b - 128f) * CONTRAST
        val ri = r.coerceAtLeast(0f).coerceAtMost(255f).toInt()
        val gi = g.coerceAtLeast(0f).coerceAtMost(255f).toInt()
        val bi = b.coerceAtLeast(0f).coerceAtMost(255f).toInt()
        return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}
