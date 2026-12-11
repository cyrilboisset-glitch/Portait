package app.postfocus.core.macro

import app.postfocus.core.depth.GuidedFilter
import kotlin.math.max

/** Résultat d'un « depth from focus » : indice d'image (sous-pixel) et confiance par pixel. */
class FocusDepthResult(val index: FloatArray, val confidence: FloatArray)

/**
 * Profondeur réelle à partir d'une pile de mises au point : pour chaque pixel, l'image où la
 * netteté est maximale donne la distance de mise au point de cet endroit de la scène.
 */
object DepthFromFocus {

    /**
     * @param sharpness une carte de netteté (≥ 0) par image, toutes de taille [pixelCount],
     *                  dans l'ordre du balayage
     * @param minPeak netteté absolue minimale pour qu'un pixel soit jugé fiable
     */
    fun compute(sharpness: List<FloatArray>, pixelCount: Int, minPeak: Float = 1e-3f): FocusDepthResult {
        require(sharpness.size >= 2) { "il faut au moins 2 images" }
        val n = sharpness.size
        val index = FloatArray(pixelCount)
        val conf = FloatArray(pixelCount)
        for (p in 0 until pixelCount) {
            var best = 0
            var bestV = sharpness[0][p]
            var sum = bestV
            for (k in 1 until n) {
                val v = sharpness[k][p]
                sum += v
                if (v > bestV) { bestV = v; best = k }
            }
            // Interpolation parabolique autour du maximum → position sous-image.
            var sub = best.toFloat()
            if (best in 1 until n - 1) {
                val a = sharpness[best - 1][p]
                val c = sharpness[best + 1][p]
                val denom = a - 2f * bestV + c
                if (denom < -1e-12f) sub += (0.5f * (a - c) / denom).coerceIn(-0.5f, 0.5f)
            }
            index[p] = sub
            val mean = sum / n
            // Un pic net par rapport à la moyenne ET une netteté absolue suffisante = pixel fiable.
            val peakiness = ((bestV / (mean + 1e-9f)) - 1.5f) / 2f
            val strength = bestV / (bestV + minPeak)
            conf[p] = peakiness.coerceIn(0f, 1f) * strength
        }
        return FocusDepthResult(index, conf)
    }

    /**
     * Régularise la carte d'indices : les pixels peu fiables sont remplis par leurs voisins fiables,
     * et les contours suivent ceux de l'image ([guide], luminance 0..1).
     */
    fun refine(result: FocusDepthResult, guide: FloatArray, w: Int, h: Int, radius: Int, eps: Float): FloatArray =
        GuidedFilter.filterWeighted(guide, result.index, result.confidence, w, h, radius, eps)

    /** Indice fractionnaire → dioptries, par interpolation linéaire entre les images voisines. */
    fun indexToDiopter(index: Float, diopters: FloatArray): Float {
        val i = index.coerceIn(0f, (diopters.size - 1).toFloat())
        val i0 = i.toInt()
        val i1 = minOf(i0 + 1, diopters.size - 1)
        val t = i - i0
        return diopters[i0] * (1 - t) + diopters[i1] * t
    }

    /** Dioptries → profondeur normalisée du projet (1 = plus proche du balayage, 0 = plus loin). */
    fun diopterToDepth(d: Float, nearDiopters: Float, farDiopters: Float): Float {
        val span = nearDiopters - farDiopters
        return if (span <= 1e-6f) 0.5f else ((d - farDiopters) / span).coerceIn(0f, 1f)
    }

    /** Carte d'indices → carte de profondeur normalisée (1 = proche). */
    fun toDepth(index: FloatArray, diopters: FloatArray): FloatArray {
        val near = diopters.max()
        val far = diopters.min()
        return FloatArray(index.size) { diopterToDepth(indexToDiopter(index[it], diopters), near, far) }
    }

    /**
     * Poids de fusion de l'image [frame] au pixel d'indice fractionnaire [index] : gaussienne
     * centrée sur l'indice, d'écart-type [sigma] images. Somme ≈ 1 sur l'ensemble des images.
     */
    fun fusionWeight(frame: Int, index: Float, sigma: Float): Float {
        val d = (frame - index) / max(sigma, 1e-3f)
        return kotlin.math.exp(-0.5f * d * d)
    }
}
