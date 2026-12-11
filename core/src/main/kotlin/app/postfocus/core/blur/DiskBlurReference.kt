package app.postfocus.core.blur

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Réglages de rendu communs au shader GPU et à cette référence CPU. */
data class BlurParams(
    /** Profondeur du plan net (0..1, 1 = proche). */
    val focusDepth: Float,
    /** Nombre d'ouverture simulé (1,4 … 16). */
    val fNumber: Float,
    /** Poids supplémentaire des hautes lumières (bokeh plus « boules lumineuses »). */
    val highlightBoost: Float = 2f,
)

/**
 * Implémentation CPU de référence du flou disque. Elle suit EXACTEMENT l'algorithme du shader
 * (`blur.frag`) : c'est elle qui est testée sur JVM, le shader n'étant qu'une transcription GPU.
 *
 * Principe « gather » anti-halo : chaque pixel p de rayon de flou r_p moyenne des échantillons
 * pris dans un disque de rayon r_p, mais un échantillon q ne compte que s'il « couvre » p,
 * c.-à-d. si son propre rayon de flou r_q atteint p. Un sujet net (r_q ≈ 0) ne déborde donc
 * jamais sur le fond flou : pas de liseré clair/sombre autour du sujet.
 */
object DiskBlurReference {
    const val GOLDEN_ANGLE = 2.39996323f
    const val SHARP_THRESHOLD_PX = 0.6f
    const val GAMMA = 2.2f

    /** Bruit « interleaved gradient noise » (Jimenez) : transforme le crénelage en grain fin. */
    fun interleavedGradientNoise(x: Float, y: Float): Float {
        val t = 0.06711056f * x + 0.00583715f * y
        val a = 52.9829189f * (t - Math.floor(t.toDouble()).toFloat())
        return a - Math.floor(a.toDouble()).toFloat()
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * @param rgb pixels sRGB 0..1 entrelacés (r,g,b), taille 3·w·h
     * @param depth carte w·h (1 = proche)
     * @return pixels sRGB 0..1 entrelacés
     */
    fun render(
        rgb: FloatArray, depth: FloatArray, w: Int, h: Int,
        params: BlurParams, samples: Int = 48, jitter: Boolean = true,
    ): FloatArray {
        require(rgb.size == 3 * w * h && depth.size == w * h)
        val longSide = max(w, h)
        val out = rgb.copyOf()
        val rad = FloatArray(w * h) {
            BlurModel.cocRadiusPx(depth[it], params.focusDepth, params.fNumber, longSide)
        }
        val invGamma = 1f / GAMMA
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val r0 = rad[i]
            if (r0 < SHARP_THRESHOLD_PX) continue
            val rot = if (jitter) interleavedGradientNoise(x + 0.5f, y + 0.5f) * 6.2831853f else 0f
            var accR = 0f; var accG = 0f; var accB = 0f; var wsum = 0f
            for (s in 0 until samples) {
                val rr: Float
                val ox: Float
                val oy: Float
                if (s == 0) { rr = 0f; ox = 0f; oy = 0f } else {
                    val fi = s + 0.5f
                    rr = sqrt(fi / samples)
                    val th = fi * GOLDEN_ANGLE + rot
                    ox = rr * cos(th) * r0
                    oy = rr * sin(th) * r0
                }
                val sx = (x + ox).roundToInt().coerceIn(0, w - 1)
                val sy = (y + oy).roundToInt().coerceIn(0, h - 1)
                val j = sy * w + sx
                val dist = rr * r0
                val rq = rad[j]
                val cover = (rq * 1.15f + 1f - dist).coerceIn(0f, 1f)
                if (cover <= 0f) continue
                val cr = rgb[3 * j].coerceIn(0f, 1f).pow(GAMMA)
                val cg = rgb[3 * j + 1].coerceIn(0f, 1f).pow(GAMMA)
                val cb = rgb[3 * j + 2].coerceIn(0f, 1f).pow(GAMMA)
                val lum = 0.2126f * cr + 0.7152f * cg + 0.0722f * cb
                val wgt = cover * (1f + params.highlightBoost * smoothstep(0.6f, 1f, lum))
                accR += cr * wgt; accG += cg * wgt; accB += cb * wgt; wsum += wgt
            }
            if (wsum > 0f) {
                out[3 * i] = (accR / wsum).pow(invGamma)
                out[3 * i + 1] = (accG / wsum).pow(invGamma)
                out[3 * i + 2] = (accB / wsum).pow(invGamma)
            }
        }
        return out
    }

    /** Nombre d'échantillons conseillé : plus de précision pour l'export que pour l'aperçu. */
    fun defaultSamples(preview: Boolean): Int = if (preview) 40 else 96
}
