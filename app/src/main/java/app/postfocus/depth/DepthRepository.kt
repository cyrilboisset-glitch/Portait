package app.postfocus.depth

import android.graphics.Bitmap
import android.net.Uri
import app.postfocus.core.depth.DepthMap
import app.postfocus.core.depth.DepthMath
import app.postfocus.core.depth.GuidedFilter
import app.postfocus.core.store.DepthSource
import app.postfocus.core.store.PhotoMeta
import app.postfocus.data.DepthStore
import app.postfocus.data.ImageLoader
import app.postfocus.data.PhotoRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Photo + sa carte de profondeur + ses réglages. */
class DepthResult(val meta: PhotoMeta, val depth: DepthMap)

/**
 * Calcule, affine et stocke les cartes de profondeur.
 *
 * Chaîne : photo (≤ 1536 px) → réseau (≈ 518 px) → normalisation par percentiles → rééchantillonnage
 * → **filtre guidé par la luminance de la photo** (les transitions suivent les vrais contours) → fichier 16 bits.
 */
class DepthRepository(
    private val store: DepthStore,
    private val estimator: DepthEstimator,
    private val images: ImageLoader,
    private val photos: PhotoRepository,
    private val appScope: CoroutineScope,
) {
    companion object {
        /** Résolution de la carte stockée : bon compromis précision des contours / mémoire. */
        const val WORK_SIDE = 1536
    }

    sealed interface Status {
        data object Idle : Status
        data class Working(val photoName: String, val stage: String) : Status
        data class Done(val photoName: String) : Status
        data object ModelMissing : Status
        data class Failed(val message: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    /** Un seul calcul à la fois (le réseau et le filtre sont gourmands en mémoire). */
    private val mutex = Mutex()

    fun isModelAvailable() = estimator.isModelAvailable()

    fun keyFor(uri: Uri): String = PhotoMeta.keyFor(photos.displayName(uri) ?: (uri.lastPathSegment ?: "photo"))

    /** Lance le calcul en arrière-plan (utilisé juste après une capture). */
    fun enqueue(uri: Uri) {
        appScope.launch {
            try {
                ensure(uri, allowFallback = false)
            } catch (e: ModelMissingException) {
                _status.value = Status.ModelMissing
            } catch (e: Exception) {
                _status.value = Status.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /**
     * Retourne la carte existante, ou la calcule.
     * @param force recalculer même si une carte existe
     * @param allowFallback si le modèle est absent, utiliser une rampe « sol » plutôt qu'échouer
     * @throws ModelMissingException si le modèle est absent et que le repli n'est pas autorisé
     */
    suspend fun ensure(
        uri: Uri,
        force: Boolean = false,
        allowFallback: Boolean = false,
        onStage: (String) -> Unit = {},
    ): DepthResult = mutex.withLock {
        withContext(Dispatchers.Default) {
            val name = photos.displayName(uri) ?: (uri.lastPathSegment ?: "photo")
            val key = PhotoMeta.keyFor(name)
            fun stage(s: String) { _status.value = Status.Working(name, s); onStage(s) }

            if (!force) {
                val meta = store.loadMeta(key)
                val depth = store.loadDepth(key)
                if (meta != null && depth != null) {
                    _status.value = Status.Done(name)
                    return@withContext DepthResult(meta, depth)
                }
            }

            stage("Lecture de la photo…")
            val (fullW, fullH) = images.orientedSize(uri)
            val work = images.decode(uri, maxSide = WORK_SIDE)
            val w = work.width
            val h = work.height

            val source: String
            var depthValues: FloatArray
            if (estimator.isModelAvailable()) {
                stage("Estimation de la profondeur…")
                val (inW, inH) = estimator.inputSizeFor(w, h)
                val input = if (inW == w && inH == h) work else Bitmap.createScaledBitmap(work, inW, inH, true)
                val raw = estimator.estimate(input)
                if (input !== work) input.recycle()
                val normalized = DepthMath.percentileNormalize(raw.values)
                depthValues = DepthMath.resizeBilinear(normalized, raw.width, raw.height, w, h)
                source = DepthSource.MODEL
            } else if (allowFallback) {
                depthValues = DepthMath.groundRamp(w, h).data
                source = DepthSource.FALLBACK_RAMP
            } else {
                _status.value = Status.ModelMissing
                throw ModelMissingException()
            }

            stage("Affinage des contours…")
            val pixels = IntArray(w * h)
            work.getPixels(pixels, 0, w, 0, 0, w, h)
            work.recycle()
            val guide = DepthMath.luminanceFromArgb(pixels)
            val (radius, eps) = DepthMath.guidedParams(w, h)
            val refined = GuidedFilter.filter(guide, depthValues, w, h, radius, eps)
            for (i in refined.indices) refined[i] = refined[i].coerceIn(0f, 1f)
            val depth = DepthMap(w, h, refined)

            stage("Enregistrement…")
            val previous = store.loadMeta(key)
            val meta = PhotoMeta(
                photoName = name,
                photoUri = uri.toString(),
                imageWidth = fullW,
                imageHeight = fullH,
                depthWidth = w,
                depthHeight = h,
                depthSource = source,
                focusX = previous?.focusX ?: 0.5f,
                focusY = previous?.focusY ?: 0.5f,
                focusDepth = DepthMath.medianInRegion(depth, previous?.focusX ?: 0.5f, previous?.focusY ?: 0.5f),
                fNumber = previous?.fNumber ?: 2.8f,
                createdAtMs = previous?.createdAtMs ?: System.currentTimeMillis(),
            )
            store.save(meta, depth)
            _status.value = Status.Done(name)
            DepthResult(meta, depth)
        }
    }
}
