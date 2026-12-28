package io.github.rwx.stylepack

import kotlin.math.roundToInt

/**
 * Mask-based team-color tint for the realistic style pack.
 *
 * The base image is kept intact; only pixels covered by the team mask are recolored towards the
 * team color while preserving the base luminance (so bright emitters stay bright).
 * Keep the formula in sync with tools/art-pipeline/imgproc.py::tint_arrays (used for previews).
 */
object StylePackTint {
    fun tintArgb(base: Int, maskAlpha: Int, teamArgb: Int): Int {
        val m = (maskAlpha and 0xFF) / 255f
        if (m <= 0f) return base
        val a = (base ushr 24) and 0xFF
        val r = (base ushr 16) and 0xFF
        val g = (base ushr 8) and 0xFF
        val b = base and 0xFF
        val tr0 = (teamArgb ushr 16) and 0xFF
        val tg0 = (teamArgb ushr 8) and 0xFF
        val tb0 = teamArgb and 0xFF
        val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        val k = 0.55f + 1.05f * lum
        val tr = (tr0 * k).coerceIn(0f, 255f)
        val tg = (tg0 * k).coerceIn(0f, 255f)
        val tb = (tb0 * k).coerceIn(0f, 255f)
        val nr = (r * (1f - m) + tr * m).roundToInt().coerceIn(0, 255)
        val ng = (g * (1f - m) + tg * m).roundToInt().coerceIn(0, 255)
        val nb = (b * (1f - m) + tb * m).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    fun tintPixels(basePixels: IntArray, maskPixels: IntArray, teamArgb: Int): IntArray {
        val out = IntArray(basePixels.size)
        for (i in basePixels.indices) {
            val maskAlpha = if (i < maskPixels.size) (maskPixels[i] ushr 24) and 0xFF else 0
            out[i] = tintArgb(basePixels[i], maskAlpha, teamArgb)
        }
        return out
    }
}
