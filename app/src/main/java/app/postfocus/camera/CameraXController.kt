package app.postfocus.camera

import android.content.Context
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import app.postfocus.core.camera.LensChoice
import com.google.common.util.concurrent.ListenableFuture
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** Attend le résultat d'un ListenableFuture (CameraX) sans bibliothèque supplémentaire. */
suspend fun <T> ListenableFuture<T>.awaitResult(context: Context): T = suspendCancellableCoroutine { cont ->
    addListener(
        {
            try {
                cont.resume(get())
            } catch (e: Exception) {
                cont.resumeWithException(e.cause ?: e)
            }
        },
        context.mainExecutor,
    )
    cont.invokeOnCancellation { cancel(false) }
}

/**
 * Pilote CameraX : liaison aperçu + capture à un objectif choisi, mise au point au toucher,
 * déclenchement. Les accès Camera2 (identifiants, caractéristiques) passent par l'« interop ».
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraXController(private val context: Context) {
    private var provider: ProcessCameraProvider? = null
    var camera: Camera? = null
        private set
    var imageCapture: ImageCapture? = null
        private set
    /** La caméra liée sait enregistrer DNG + JPEG (mis à jour à chaque liaison). */
    var rawSupported: Boolean = false
        private set

    /** Le mode DNG + JPEG est réellement actif sur la liaison courante. */
    var rawActive: Boolean = false
        private set
    private var orientationListener: OrientationEventListener? = null

    /** Résolution visée pour la photo : ~12 Mpx (4000×3000), un bon compromis netteté / poids / vitesse. */
    private fun photoResolution() = ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .setResolutionStrategy(
            ResolutionStrategy(Size(4000, 3000), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER),
        )
        .build()

    /**
     * (Re)lie l'aperçu et la capture à l'objectif [lens] (ou à la caméra arrière par défaut si null).
     * @return un message d'avertissement non bloquant (ex. zoom limité), ou null
     */
    suspend fun bind(
        owner: LifecycleOwner,
        previewView: PreviewView,
        lens: LensChoice?,
        /** Reçoit le résultat de chaque image d'aperçu (état de l'objectif, distance de mise au point…). */
        previewCallback: CameraCaptureSession.CaptureCallback? = null,
        /** Capture rapide sans cycle 3A (nécessaire en macro : la mise au point est pilotée à la main). */
        minimizeLatency: Boolean = false,
        /** Demande l'enregistrement DNG + JPEG (si l'appareil le permet, voir [rawSupported]). */
        rawJpeg: Boolean = false,
    ): String? {
        val p = provider ?: ProcessCameraProvider.getInstance(context).awaitResult(context).also { provider = it }
        p.unbindAll()

        val previewBuilder = Preview.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build(),
            )
        // Interop Camera2 : on branche un « CaptureCallback » sur la session pour lire les résultats d'image.
        if (previewCallback != null) Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(previewCallback)
        val preview = previewBuilder.build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val capture = ImageCapture.Builder()
            .setCaptureMode(
                if (minimizeLatency) ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY else ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
            )
            .setResolutionSelector(photoResolution())
            .also { if (rawJpeg) rawActive = RawCapture.configure(it) else rawActive = false }
            .build()

        val selector = if (lens == null) CameraSelector.DEFAULT_BACK_CAMERA else selectorFor(lens.cameraId)
        val cam = p.bindToLifecycle(owner, selector, preview, capture)
        camera = cam
        imageCapture = capture
        rawSupported = RawCapture.isSupported(cam.cameraInfo)

        var warning: String? = null
        if (lens != null && lens.zoomRatio != 1f) {
            val zs = cam.cameraInfo.zoomState.value
            val target = if (zs != null) lens.zoomRatio.coerceIn(zs.minZoomRatio, zs.maxZoomRatio) else lens.zoomRatio
            if (zs != null && kotlin.math.abs(target - lens.zoomRatio) > 0.05f) {
                warning = "Zoom limité à ×${"%.1f".format(java.util.Locale.FRANCE, target)} sur cet appareil."
            }
            runCatching { cam.cameraControl.setZoomRatio(target).awaitResult(context) }
        }
        return warning
    }

    /** Lit une caractéristique Camera2 de la caméra actuellement liée (null si inconnue). */
    fun <T> characteristic(key: CameraCharacteristics.Key<T>): T? {
        val cam = camera ?: return null
        return try {
            Camera2CameraInfo.from(cam.cameraInfo).getCameraCharacteristic(key)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Passe en mise au point manuelle à [diopters] (0 = infini). Si [lockExposure], fige aussi
     * l'exposition et la balance des blancs pour que toutes les images de la rafale soient comparables.
     */
    suspend fun setManualFocus(diopters: Float, lockExposure: Boolean) {
        val cam = camera ?: error("Caméra non liée.")
        val builder = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            .setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
        if (lockExposure) {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
        }
        Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(builder.build()).awaitResult(context)
    }

    /** Annule les réglages Camera2 manuels : retour à l'autofocus et à l'exposition automatique de CameraX. */
    suspend fun clearManualOptions() {
        val cam = camera ?: return
        runCatching { Camera2CameraControl.from(cam.cameraControl).clearCaptureRequestOptions().awaitResult(context) }
    }

    /** Capture vers un fichier (cache) et attend la fin de l'écriture. */
    suspend fun takePhotoToFile(file: File) = suspendCancellableCoroutine<Unit> { cont ->
        val capture = imageCapture
        if (capture == null) {
            cont.resumeWithException(IllegalStateException("La caméra n'est pas prête."))
            return@suspendCancellableCoroutine
        }
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            context.mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    cont.resume(Unit)
                }

                override fun onError(exception: ImageCaptureException) {
                    cont.resumeWithException(exception)
                }
            },
        )
    }

    private fun selectorFor(cameraId: String): CameraSelector = CameraSelector.Builder()
        .addCameraFilter { infos -> infos.filter { Camera2CameraInfo.from(it).cameraId == cameraId } }
        .build()

    fun unbind() {
        provider?.unbindAll()
        camera = null
        imageCapture = null
    }

    /** Mise au point + exposition au point touché (coordonnées dans la vue d'aperçu). */
    fun focusAt(previewView: PreviewView, x: Float, y: Float, onResult: (Boolean) -> Unit) {
        val cam = camera ?: return
        val point = previewView.meteringPointFactory.createPoint(x, y)
        val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
            .setAutoCancelDuration(5, TimeUnit.SECONDS)
            .build()
        if (!cam.cameraInfo.isFocusMeteringSupported(action)) {
            onResult(false)
            return
        }
        val future = cam.cameraControl.startFocusAndMetering(action)
        future.addListener(
            { onResult(runCatching { future.get().isFocusSuccessful }.getOrDefault(false)) },
            context.mainExecutor,
        )
    }

    /** Déclenche la capture et l'enregistre selon [options] (MediaStore). */
    fun takePhoto(
        options: ImageCapture.OutputFileOptions,
        onSaved: (android.net.Uri) -> Unit,
        onError: (String) -> Unit,
    ) {
        val capture = imageCapture ?: return onError("La caméra n'est pas prête.")
        capture.takePicture(
            options,
            context.mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    val uri = outputFileResults.savedUri
                    if (uri != null) onSaved(uri) else onError("Photo enregistrée, mais son emplacement est inconnu.")
                }

                override fun onError(exception: ImageCaptureException) {
                    onError("Échec de la capture : ${exception.message}")
                }
            },
        )
    }

    /** Capture DNG + JPEG : [dng] et [jpeg] sont les deux destinations MediaStore. */
    fun takeRawJpeg(
        dng: ImageCapture.OutputFileOptions,
        jpeg: ImageCapture.OutputFileOptions,
        onSaved: () -> Unit,
        onError: (String) -> Unit,
    ) {
        val capture = imageCapture ?: return onError("La caméra n'est pas prête.")
        if (!rawActive || !RawCapture.take(capture, dng, jpeg, context.mainExecutor, onSaved, onError)) {
            onError("Capture DNG indisponible avec cette version de CameraX : désactivez l'option DNG.")
        }
    }

    /**
     * L'interface est verrouillée en portrait : on suit l'orientation réelle du téléphone
     * pour que la photo soit enregistrée dans le bon sens (paysage compris).
     */
    fun startOrientationTracking() {
        if (orientationListener != null) return
        orientationListener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                imageCapture?.targetRotation = when {
                    orientation >= 315 || orientation < 45 -> Surface.ROTATION_0
                    orientation < 135 -> Surface.ROTATION_270
                    orientation < 225 -> Surface.ROTATION_180
                    else -> Surface.ROTATION_90
                }
            }
        }.also { if (it.canDetectOrientation()) it.enable() }
    }

    fun stopOrientationTracking() {
        orientationListener?.disable()
        orientationListener = null
    }
}
