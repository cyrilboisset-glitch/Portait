package app.postfocus.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.delay

/**
 * Écoute les résultats de l'aperçu (via l'interop Camera2) pour savoir où est réellement l'objectif :
 * `LENS_STATE` (en mouvement / immobile) et `LENS_FOCUS_DISTANCE` (dioptries). Indispensable pour ne
 * déclencher que lorsque l'objectif a fini de se déplacer.
 */
class FocusMonitor : CameraCaptureSession.CaptureCallback() {
    @Volatile var lensState: Int? = null
        private set
    @Volatile var focusDiopters: Float? = null
        private set
    private val results = AtomicInteger(0)

    /** Nombre de résultats d'image reçus depuis le début. */
    val resultCount: Int get() = results.get()

    override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
        lensState = result.get(CaptureResult.LENS_STATE)
        focusDiopters = result.get(CaptureResult.LENS_FOCUS_DISTANCE)
        results.incrementAndGet()
    }

    /** Résultat de l'attente : l'objectif a-t-il été vu immobile à la bonne distance ? */
    data class Settle(val reached: Boolean, val reportedDiopters: Float?)

    /**
     * Attend que l'objectif soit immobile et proche de [target] (tolérance max(0,08 ; 6 %) dioptries).
     * Quelques appareils ne publient pas ces clés ou les publient dans une autre échelle : dans ce cas
     * l'attente s'arrête au délai [timeoutMs] et on se contente d'un délai fixe (`reached` = false).
     */
    suspend fun awaitSettled(target: Float, timeoutMs: Long = 900, minFreshResults: Int = 3): Settle {
        val baseline = resultCount
        val start = System.nanoTime()
        val tolerance = maxOf(0.08f, 0.06f * abs(target))
        while ((System.nanoTime() - start) / 1_000_000 < timeoutMs) {
            val fresh = resultCount - baseline
            val state = lensState
            val focus = focusDiopters
            val stationary = state == null || state == CaptureResult.LENS_STATE_STATIONARY
            if (fresh >= minFreshResults && stationary && focus != null && abs(focus - target) <= tolerance) {
                delay(60) // laisse l'image se stabiliser
                return Settle(true, focusDiopters)
            }
            delay(25)
        }
        delay(150)
        return Settle(false, focusDiopters)
    }
}
