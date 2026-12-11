package app.postfocus.macro

import app.postfocus.camera.CameraXController
import app.postfocus.camera.FocusMonitor
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Une image de la rafale : distance demandée, distance réellement rapportée par l'objectif, fichier JPEG. */
data class MacroFrame(
    val index: Int,
    val requestedDiopters: Float,
    val reportedDiopters: Float?,
    val settled: Boolean,
    val file: File,
)

/**
 * Rafale de mise au point : une image par distance de la liste [targets] (dioptries, de la plus proche
 * à l'infini), exposition et balance des blancs verrouillées, mise au point manuelle via Camera2 interop.
 */
object MacroBurst {

    suspend fun run(
        controller: CameraXController,
        monitor: FocusMonitor,
        targets: FloatArray,
        outDir: File,
        onProgress: (index: Int, diopters: Float) -> Unit,
    ): List<MacroFrame> {
        outDir.mkdirs()
        val frames = mutableListOf<MacroFrame>()
        try {
            for ((i, target) in targets.withIndex()) {
                currentCoroutineContext().ensureActive()
                onProgress(i, target)
                // La première commande verrouille aussi l'exposition (l'aperçu a eu le temps de converger).
                controller.setManualFocus(target, lockExposure = true)
                val settle = monitor.awaitSettled(target, timeoutMs = if (i == 0) 1800 else 900)
                val file = File(outDir, "frame_%02d.jpg".format(i))
                controller.takePhotoToFile(file)
                frames += MacroFrame(i, target, settle.reportedDiopters, settle.reached, file)
            }
        } finally {
            // Quoi qu'il arrive (annulation, erreur) : on rend la main à l'autofocus.
            withContext(NonCancellable) { controller.clearManualOptions() }
        }
        return frames
    }

    /** Résumé lisible : combien d'images ont été prises avec un objectif confirmé immobile à la bonne distance. */
    fun report(frames: List<MacroFrame>): String {
        val confirmed = frames.count { it.settled }
        val maxErr = frames.mapNotNull { f -> f.reportedDiopters?.let { abs(it - f.requestedDiopters) } }.maxOrNull()
        return buildString {
            append("$confirmed/${frames.size} images avec mise au point confirmée par l'objectif")
            if (maxErr != null) append(" (écart max. %.2f dioptrie)".format(java.util.Locale.FRANCE, maxErr))
        }
    }
}
