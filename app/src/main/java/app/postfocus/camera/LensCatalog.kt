package app.postfocus.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import app.postfocus.core.camera.LensCandidate
import app.postfocus.core.camera.LensChoice
import app.postfocus.core.camera.LensSelector

/**
 * Détermine, à partir des CameraCharacteristics, quels objectifs arrière sont utilisables
 * (ultra grand-angle, principal, téléobjectif) et comment les ouvrir :
 *  - soit comme caméra autonome (identifiant Camera2 propre) ;
 *  - soit comme sous-objectif d'une caméra logique, atteint en réglant le zoom (ex. ×0,6 → ultra grand-angle).
 * La logique de choix est dans :core (LensSelector, testée sur JVM).
 */
class LensCatalog(private val context: Context) {

    fun load(): List<LensChoice> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val candidates = mutableListOf<LensCandidate>()
        for (id in manager.cameraIdList) {
            val c = runCatching { manager.getCameraCharacteristics(id) }.getOrNull() ?: continue
            if (c.get(CameraCharacteristics.LENS_FACING) != CameraCharacteristics.LENS_FACING_BACK) continue
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
            // On écarte les caméras qui ne sont pas de « vraies » caméras photo (profondeur, monochrome seul…).
            if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE !in caps) continue
            val rootEquiv = equivalentFocal(c) ?: continue
            val zoom = zoomRange(c)
            candidates += LensCandidate(id, null, rootEquiv, rootEquiv, zoom.first, zoom.second)
            for (pid in c.physicalCameraIds) {
                val pc = runCatching { manager.getCameraCharacteristics(pid) }.getOrNull() ?: continue
                val eq = equivalentFocal(pc) ?: continue
                candidates += LensCandidate(id, pid, eq, rootEquiv, zoom.first, zoom.second)
            }
        }
        return LensSelector.select(candidates)
    }

    /** Distance minimale de mise au point (dioptries) et modes AF disponibles de la caméra [cameraId] (logique ou physique). */
    fun focusInfo(cameraId: String): Pair<Float, List<Int>> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val c = runCatching { manager.getCameraCharacteristics(cameraId) }.getOrNull() ?: return 0f to emptyList()
        return (c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) to
            (c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList().orEmpty())
    }

    private fun equivalentFocal(c: CameraCharacteristics): Float? {
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        if (sensor.width <= 0f || sensor.height <= 0f) return null
        return LensSelector.equivalentFocalMm(focal, sensor.width, sensor.height)
    }

    private fun zoomRange(c: CameraCharacteristics): Pair<Float, Float> {
        // Avant Android 11 (API 30) il n'y a pas de zoom « ratio » : pas d'accès aux sous-objectifs.
        if (Build.VERSION.SDK_INT < 30) return 1f to 1f
        val r = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: return 1f to 1f
        return r.lower to r.upper
    }
}
