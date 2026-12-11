package app.postfocus.core.depth

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Convention de tout le projet : une carte de profondeur est un tableau de flottants dans [0, 1]
 * où **1 = proche** et **0 = loin** (même sens qu'une disparité / profondeur inverse).
 */
class DepthMap(val width: Int, val height: Int, val data: FloatArray) {
    init { require(data.size == width * height) { "carte de profondeur incohérente" } }
}

object DepthMath {

    /**
     * Profondeur « mesurée » autour d'un point touché : médiane sur un petit carré.
     * @param cx,cy position normalisée (0..1) dans l'image
     * @param radiusFraction demi-côté du carré, en fraction du grand côté de la carte
     */
    fun medianInRegion(depth: DepthMap, cx: Float, cy: Float, radiusFraction: Float = 0.02f): Float {
        val r = max(1, (radiusFraction * max(depth.width, depth.height)).roundToInt())
        val px = (cx * (depth.width - 1)).roundToInt().coerceIn(0, depth.width - 1)
        val py = (cy * (depth.height - 1)).roundToInt().coerceIn(0, depth.height - 1)
        val x0 = max(0, px - r)
        val x1 = min(depth.width - 1, px + r)
        val y0 = max(0, py - r)
        val y1 = min(depth.height - 1, py + r)
        val values = FloatArray((x1 - x0 + 1) * (y1 - y0 + 1))
        var k = 0
        for (y in y0..y1) for (x in x0..x1) values[k++] = depth.data[y * depth.width + x]
        values.sort()
        return values[values.size / 2]
    }

    /**
     * Normalise une sortie de réseau (échelle arbitraire) vers [0, 1] en ignorant les valeurs
     * extrêmes (percentiles bas/haut) pour qu'un pixel aberrant ne compresse pas toute la carte.
     */
    fun percentileNormalize(values: FloatArray, low: Float = 0.02f, high: Float = 0.98f): FloatArray {
        if (values.isEmpty()) return values
        val sorted = values.copyOf().also { it.sort() }
        val lo = sorted[((sorted.size - 1) * low).toInt()]
        val hi = sorted[((sorted.size - 1) * high).toInt()]
        val span = hi - lo
        if (span < 1e-12f) return FloatArray(values.size) { 0.5f }
        return FloatArray(values.size) { ((values[it] - lo) / span).coerceIn(0f, 1f) }
    }

    /** Rééchantillonnage bilinéaire (alignement des centres de pixels). */
    fun resizeBilinear(src: FloatArray, sw: Int, sh: Int, dw: Int, dh: Int): FloatArray {
        require(src.size == sw * sh)
        if (sw == dw && sh == dh) return src.copyOf()
        val out = FloatArray(dw * dh)
        val sx = sw.toFloat() / dw
        val sy = sh.toFloat() / dh
        for (y in 0 until dh) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (sh - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, sh - 1)
            val ty = fy - y0
            for (x in 0 until dw) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (sw - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, sw - 1)
                val tx = fx - x0
                val top = src[y0 * sw + x0] * (1 - tx) + src[y0 * sw + x1] * tx
                val bot = src[y1 * sw + x0] * (1 - tx) + src[y1 * sw + x1] * tx
                out[y * dw + x] = top * (1 - ty) + bot * ty
            }
        }
        return out
    }

    /** Dimensions de travail : grand côté ≤ [maxSide], proportions conservées. */
    fun fitWithin(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        val longSide = max(width, height)
        if (longSide <= maxSide) return width to height
        val f = maxSide.toFloat() / longSide
        return max(1, (width * f).roundToInt()) to max(1, (height * f).roundToInt())
    }

    /**
     * Profondeur de repli quand le modèle n'est pas disponible : le bas de l'image est proche,
     * le haut est loin (hypothèse « paysage / sol »). Mieux que rien, et clairement signalé.
     */
    fun groundRamp(width: Int, height: Int): DepthMap {
        val data = FloatArray(width * height)
        for (y in 0 until height) {
            val v = if (height > 1) y / (height - 1f) else 0.5f
            for (x in 0 until width) data[y * width + x] = v
        }
        return DepthMap(width, height, data)
    }

    /**
     * Rayon du filtre guidé et régularisation, proportionnels à la taille de travail.
     * Retourne (rayon en pixels, eps).
     */
    fun guidedParams(width: Int, height: Int): Pair<Int, Float> {
        val r = max(4, max(width, height) / 160)
        return r to 1e-3f
    }

    /** Luminance (Rec. 709) 0..1 à partir de pixels ARGB_8888 (entiers Android). */
    fun luminanceFromArgb(pixels: IntArray): FloatArray = FloatArray(pixels.size) {
        val p = pixels[it]
        val r = (p shr 16 and 0xFF) / 255f
        val g = (p shr 8 and 0xFF) / 255f
        val b = (p and 0xFF) / 255f
        0.2126f * r + 0.7152f * g + 0.0722f * b
    }
}
