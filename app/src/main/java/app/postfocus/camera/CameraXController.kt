package app.postfocus.camera

import android.content.Context
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.camera2.interop.Camera2CameraInfo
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
    suspend fun bind(owner: LifecycleOwner, previewView: PreviewView, lens: LensChoice?): String? {
        val p = provider ?: ProcessCameraProvider.getInstance(context).awaitResult(context).also { provider = it }
        p.unbindAll()

        val preview = Preview.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build(),
            )
            .build()
            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(photoResolution())
            .build()

        val selector = if (lens == null) CameraSelector.DEFAULT_BACK_CAMERA else selectorFor(lens.cameraId)
        val cam = p.bindToLifecycle(owner, selector, preview, capture)
        camera = cam
        imageCapture = capture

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
