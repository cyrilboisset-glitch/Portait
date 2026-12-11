package app.postfocus.core.depth

import kotlin.math.max
import kotlin.math.roundToInt

/** Pré-traitement pour Depth Anything V2 : entrée [1,3,H,W] normalisée ImageNet, H et W multiples de 14. */
object ModelPreprocess {
    private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    const val PATCH = 14
    const val DEFAULT_LONG_SIDE = 518

    /** Taille d'entrée : proportions conservées, grand côté ≈ [longSide], multiples de [PATCH]. */
    fun inputSize(imageWidth: Int, imageHeight: Int, longSide: Int = DEFAULT_LONG_SIDE): Pair<Int, Int> {
        val scale = longSide.toFloat() / max(imageWidth, imageHeight)
        fun snap(v: Float) = max(PATCH, ((v / PATCH).roundToInt()) * PATCH)
        return snap(imageWidth * scale) to snap(imageHeight * scale)
    }

    /** Pixels ARGB (entiers Android) → tenseur CHW normalisé, dans un tableau plat de 3·w·h. */
    fun toChw(argb: IntArray, w: Int, h: Int): FloatArray {
        require(argb.size == w * h)
        val n = w * h
        val out = FloatArray(3 * n)
        for (i in 0 until n) {
            val p = argb[i]
            out[i] = ((p shr 16 and 0xFF) / 255f - MEAN[0]) / STD[0]
            out[n + i] = ((p shr 8 and 0xFF) / 255f - MEAN[1]) / STD[1]
            out[2 * n + i] = ((p and 0xFF) / 255f - MEAN[2]) / STD[2]
        }
        return out
    }
}
