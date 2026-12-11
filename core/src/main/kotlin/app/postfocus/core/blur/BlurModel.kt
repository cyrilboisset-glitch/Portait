package app.postfocus.core.blur

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Modèle de flou « à ouverture simulée ».
 *
 * Avec une lentille mince, le diamètre du disque de flou est proportionnel à l'écart de
 * *profondeur inverse* (disparité) entre un point et le plan net, et inversement proportionnel
 * au nombre d'ouverture N. Les cartes du projet étant déjà en disparité relative (1 = proche),
 * le rayon du disque en pixels vaut :
 *
 *     r = max(0, |d − d_focus| − zoneMorte(N)) · (F_MIN / N) · 3 % · grandCôté
 *
 * Le rayon est exprimé en fraction du grand côté de l'image pour que l'aperçu basse
 * résolution et l'export pleine résolution donnent le même rendu.
 */
object BlurModel {
    const val F_MIN = 1.4f
    const val F_MAX = 16f

    /** Rayon maximal (en fraction du grand côté) pour un écart de profondeur de 1 à f/1,4. */
    const val MAX_RADIUS_FRACTION = 0.03f

    /** Ouvertures « classiques » proposées en repères sous le curseur. */
    val STOPS = floatArrayOf(1.4f, 2f, 2.8f, 4f, 5.6f, 8f, 11f, 16f)

    /** Curseur 0..1 → nombre d'ouverture, échelle logarithmique (un cran = un pas de diaphragme). */
    fun apertureFromSlider(t: Float): Float = F_MIN * (F_MAX / F_MIN).pow(t.coerceIn(0f, 1f))

    fun sliderFromAperture(n: Float): Float =
        (ln(n.coerceIn(F_MIN, F_MAX) / F_MIN) / ln(F_MAX / F_MIN))

    /** Texte « f/2.8 » (une décimale seulement si nécessaire, virgule française). */
    fun label(n: Float): String {
        val rounded = Math.round(n * 10f) / 10f
        val text = if (rounded >= 10f || rounded == rounded.toInt().toFloat()) {
            rounded.toInt().toString()
        } else {
            rounded.toString().replace('.', ',')
        }
        return "f/$text"
    }

    /** Intensité du flou 0..1 (1 à f/1,4). */
    fun strength(n: Float): Float = (F_MIN / n.coerceIn(F_MIN, F_MAX)).coerceIn(0f, 1f)

    /** Épaisseur du plan net (en disparité) : plus l'ouverture se ferme, plus la zone nette s'épaissit. */
    fun deadZone(n: Float): Float = 0.03f * sqrt(n.coerceIn(F_MIN, F_MAX) / F_MIN)

    /** Rayon de flou, en pixels, pour un écart de profondeur de 1 (avant zone morte). */
    fun blurScalePx(n: Float, longSidePx: Int): Float = strength(n) * MAX_RADIUS_FRACTION * longSidePx

    fun maxRadiusPx(longSidePx: Int): Float = MAX_RADIUS_FRACTION * longSidePx

    /** Rayon du disque de confusion (pixels) d'un point de profondeur [depth]. */
    fun cocRadiusPx(depth: Float, focusDepth: Float, n: Float, longSidePx: Int): Float {
        val gap = max(abs(depth - focusDepth) - deadZone(n), 0f)
        return min(maxRadiusPx(longSidePx), gap * blurScalePx(n, longSidePx))
    }
}
