package app.postfocus.core.camera

import kotlin.math.abs
import kotlin.math.hypot

enum class LensRole(val label: String) {
    ULTRA_GRAND_ANGLE("Ultra grand-angle"),
    PRINCIPAL("Principal"),
    TELE("Téléobjectif"),
}

/**
 * Un objectif possible, décrit à partir des CameraCharacteristics.
 * @param cameraId identifiant Camera2 de la caméra à ouvrir (logique ou autonome)
 * @param physicalId identifiant physique si l'objectif est un sous-objectif d'une caméra logique
 * @param equivMm focale équivalente 24×36 mm
 * @param rootZoomMin/rootZoomMax plage de zoom de la caméra à ouvrir ([cameraId])
 * @param rootEquivMm focale équivalente de la caméra à ouvrir à zoom ×1
 */
data class LensCandidate(
    val cameraId: String,
    val physicalId: String?,
    val equivMm: Float,
    val rootEquivMm: Float,
    val rootZoomMin: Float = 1f,
    val rootZoomMax: Float = 1f,
)

/** Objectif retenu : à ouvrir via [cameraId], avec le zoom [zoomRatio] pour atteindre le bon sous-objectif. */
data class LensChoice(
    val role: LensRole,
    val cameraId: String,
    val physicalId: String?,
    val zoomRatio: Float,
    val equivMm: Float,
)

object LensSelector {
    /** Diagonale d'un capteur plein format 24×36 mm. */
    const val FULL_FRAME_DIAGONAL_MM = 43.2666f

    fun equivalentFocalMm(focalMm: Float, sensorWidthMm: Float, sensorHeightMm: Float): Float =
        focalMm * FULL_FRAME_DIAGONAL_MM / hypot(sensorWidthMm, sensorHeightMm)

    /** < 19 mm : ultra grand-angle ; < 38 mm : principal ; sinon téléobjectif. */
    fun roleFor(equivMm: Float): LensRole = when {
        equivMm < 19f -> LensRole.ULTRA_GRAND_ANGLE
        equivMm < 38f -> LensRole.PRINCIPAL
        else -> LensRole.TELE
    }

    /**
     * Choisit au plus un objectif par rôle. Préférence : une caméra autonome (pas de zoom à
     * appliquer, mise au point manuelle propre à cet objectif) avant un sous-objectif atteint par
     * zoom sur une caméra logique. Les sous-objectifs hors de la plage de zoom sont écartés.
     */
    fun select(candidates: List<LensCandidate>): List<LensChoice> {
        val choices = candidates.mapNotNull { c ->
            val zoom = if (c.physicalId == null) 1f else c.equivMm / c.rootEquivMm
            val inRange = c.physicalId == null ||
                (zoom >= c.rootZoomMin * 0.97f && zoom <= c.rootZoomMax * 1.03f)
            if (!inRange) return@mapNotNull null
            // Un sous-objectif quasi identique à la caméra logique elle-même n'apporte rien.
            if (c.physicalId != null && abs(zoom - 1f) < 0.12f) return@mapNotNull null
            LensChoice(roleFor(c.equivMm), c.cameraId, c.physicalId, zoom, c.equivMm)
        }
        return LensRole.entries.mapNotNull { role ->
            choices.filter { it.role == role }
                .sortedWith(compareBy<LensChoice> { it.physicalId != null }.thenBy { it.cameraId.toIntOrNull() ?: Int.MAX_VALUE })
                .firstOrNull()
        }
    }
}
