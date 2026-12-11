package app.postfocus.core.macro

/**
 * Planification de la rafale de mise au point.
 *
 * Camera2 exprime la distance de mise au point en **dioptries** (1/m) : 0 = infini,
 * `LENS_INFO_MINIMUM_FOCUS_DISTANCE` = distance minimale (ex. 10 = 10 cm). Comme la profondeur
 * de champ est quasi linéaire en dioptries, on répartit les images régulièrement en dioptries.
 */
object FocusSweep {
    const val MIN_FRAMES = 8
    const val MAX_FRAMES = 30

    /**
     * @param nearDiopters début du balayage (le plus proche), ≤ distance minimale de l'objectif
     * @param farDiopters fin du balayage (0 = infini)
     * @return [count] valeurs décroissantes de [nearDiopters] à [farDiopters] inclus
     */
    fun schedule(nearDiopters: Float, farDiopters: Float = 0f, count: Int): FloatArray {
        val n = count.coerceIn(MIN_FRAMES, MAX_FRAMES)
        val near = maxOf(nearDiopters, farDiopters)
        val far = minOf(nearDiopters, farDiopters).coerceAtLeast(0f)
        return FloatArray(n) { i -> near + (far - near) * i / (n - 1f) }
    }

    /** Distance en cm pour l'affichage (0 dioptrie = infini → +∞). */
    fun diopterToCm(d: Float): Float = if (d <= 1e-3f) Float.POSITIVE_INFINITY else 100f / d

    fun cmLabel(d: Float): String {
        val cm = diopterToCm(d)
        return if (cm.isInfinite()) "∞" else if (cm >= 100f) "%.1f m".format(java.util.Locale.FRANCE, cm / 100f)
        else "%.1f cm".format(java.util.Locale.FRANCE, cm)
    }
}
