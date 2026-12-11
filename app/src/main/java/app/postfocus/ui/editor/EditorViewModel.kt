package app.postfocus.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postfocus.core.blur.BlurModel
import app.postfocus.core.blur.BlurParams
import app.postfocus.core.blur.DiskBlurReference
import app.postfocus.core.depth.DepthMap
import app.postfocus.core.depth.DepthMath
import app.postfocus.core.store.DepthSource
import app.postfocus.core.store.PhotoMeta
import app.postfocus.data.DepthStore
import app.postfocus.data.ImageLoader
import app.postfocus.data.PhotoRepository
import app.postfocus.depth.DepthRepository
import app.postfocus.depth.ModelMissingException
import app.postfocus.render.GlBlurRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorViewModel(
    private val uri: Uri,
    private val depthRepo: DepthRepository,
    private val store: DepthStore,
    private val images: ImageLoader,
    private val photos: PhotoRepository,
    private val newRenderer: () -> GlBlurRenderer,
) : ViewModel() {

    companion object {
        /** Grand côté de l'aperçu : assez léger pour suivre le curseur en temps réel. */
        const val PREVIEW_SIDE = 1280

        /** Plafond de l'export (mémoire) : 12 Mpx (4000×3000) passent intégralement. */
        const val EXPORT_MAX_PIXELS = 16_000_000L
    }

    sealed interface Phase {
        data class Loading(val stage: String) : Phase
        data object ModelMissing : Phase
        data class Error(val message: String) : Phase
        data object Ready : Phase
    }

    data class UiState(
        val phase: Phase = Phase.Loading("Préparation…"),
        val photoName: String = "",
        val original: Bitmap? = null,
        val preview: Bitmap? = null,
        val showOriginal: Boolean = false,
        val showDepth: Boolean = false,
        val fNumber: Float = 2.8f,
        val focusX: Float = 0.5f,
        val focusY: Float = 0.5f,
        val depthSource: String = DepthSource.MODEL,
        val exporting: Boolean = false,
        val note: String? = null,
        val exportedUri: Uri? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private var renderer: GlBlurRenderer? = null
    private var depth: DepthMap? = null
    private var meta: PhotoMeta? = null
    private var focusDepth = 0.5f
    private var persistJob: Job? = null
    private var released = false

    /** Demandes de rendu : on ne garde que la dernière (le curseur peut aller plus vite que le GPU). */
    private val renderRequests = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        viewModelScope.launch { renderRequests.collectLatest { renderPreview() } }
        load(force = false, allowFallback = false)
    }

    /** Charge (ou calcule) la profondeur, prépare le GPU et l'aperçu. */
    fun load(force: Boolean, allowFallback: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(phase = Phase.Loading("Lecture de la photo…"), note = null) }
            try {
                val result = depthRepo.ensure(uri, force, allowFallback) { stage ->
                    _state.update { s -> s.copy(phase = Phase.Loading(stage)) }
                }
                prepare(result.meta, result.depth)
            } catch (e: ModelMissingException) {
                _state.update { it.copy(phase = Phase.ModelMissing) }
            } catch (e: Exception) {
                _state.update { it.copy(phase = Phase.Error(e.message ?: e.javaClass.simpleName)) }
            }
        }
    }

    private suspend fun prepare(m: PhotoMeta, d: DepthMap) {
        _state.update { it.copy(phase = Phase.Loading("Préparation du rendu GPU…")) }
        val original = withContext(Dispatchers.Default) { images.decode(uri, maxSide = PREVIEW_SIDE) }
        val gl = renderer ?: newRenderer().also { it.init(); renderer = it }
        gl.setImage(original)
        gl.setDepth(d)
        meta = m
        depth = d
        focusDepth = m.focusDepth
        _state.update {
            it.copy(
                phase = Phase.Ready,
                photoName = m.photoName,
                original = original,
                fNumber = m.fNumber,
                focusX = m.focusX,
                focusY = m.focusY,
                depthSource = m.depthSource,
            )
        }
        renderRequests.emit(Unit)
    }

    private suspend fun renderPreview() {
        val gl = renderer ?: return
        val s = _state.value
        if (s.phase != Phase.Ready || released) return
        try {
            val bmp = gl.render(BlurParams(focusDepth, s.fNumber), samples = DiskBlurReference.defaultSamples(preview = true), showDepth = s.showDepth)
            _state.update { it.copy(preview = bmp) }
        } catch (e: Exception) {
            _state.update { it.copy(phase = Phase.Error("Rendu GPU impossible : ${e.message}")) }
        }
    }

    fun setAperture(n: Float) {
        _state.update { it.copy(fNumber = n) }
        renderRequests.tryEmit(Unit)
        persistSoon()
    }

    /** Toucher l'image : le point net devient la médiane de la profondeur sur une petite zone autour du toucher. */
    fun setFocusPoint(x: Float, y: Float) {
        val d = depth ?: return
        focusDepth = DepthMath.medianInRegion(d, x, y)
        _state.update { it.copy(focusX = x, focusY = y) }
        renderRequests.tryEmit(Unit)
        persistSoon()
    }

    fun setShowOriginal(v: Boolean) = _state.update { it.copy(showOriginal = v) }

    fun setShowDepth(v: Boolean) {
        _state.update { it.copy(showDepth = v) }
        renderRequests.tryEmit(Unit)
    }

    /** Si le modèle a produit une carte inversée (fond net, sujet flou), on la retourne et on la mémorise. */
    fun invertDepth() {
        val d = depth ?: return
        val m = meta ?: return
        viewModelScope.launch {
            val inverted = DepthMap(d.width, d.height, FloatArray(d.data.size) { 1f - d.data[it] })
            depth = inverted
            val s = _state.value
            focusDepth = DepthMath.medianInRegion(inverted, s.focusX, s.focusY)
            renderer?.setDepth(inverted)
            withContext(Dispatchers.IO) { store.save(m.copy(focusDepth = focusDepth), inverted) }
            renderRequests.emit(Unit)
        }
    }

    fun recompute() = load(force = true, allowFallback = _state.value.depthSource == DepthSource.FALLBACK_RAMP)

    fun useFallback() = load(force = false, allowFallback = true)

    private fun persistSoon() {
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(400)
            val m = meta ?: return@launch
            val s = _state.value
            val updated = m.copy(focusX = s.focusX, focusY = s.focusY, focusDepth = focusDepth, fNumber = s.fNumber)
            meta = updated
            withContext(Dispatchers.IO) { store.saveMeta(updated) }
        }
    }

    /** Export pleine résolution : nouveau fichier dans la galerie, l'original reste intact. */
    fun export() {
        val d = depth ?: return
        val m = meta ?: return
        if (_state.value.exporting) return
        val params = BlurParams(focusDepth, _state.value.fNumber)
        viewModelScope.launch {
            _state.update { it.copy(exporting = true, note = "Rendu en pleine résolution…", exportedUri = null) }
            try {
                val (savedUri, w, h, reduced) = withContext(Dispatchers.Default) {
                    newRenderer().use { gl ->
                        gl.init()
                        val maxTex = gl.maxTextureSize()
                        var full = images.decode(uri, maxPixels = EXPORT_MAX_PIXELS)
                        var reducedSize = false
                        if (maxOf(full.width, full.height) > maxTex) {
                            full.recycle()
                            full = images.decode(uri, maxSide = maxTex, maxPixels = EXPORT_MAX_PIXELS)
                            reducedSize = true
                        }
                        val (origW, origH) = m.imageWidth to m.imageHeight
                        if (full.width < origW || full.height < origH) reducedSize = true
                        gl.setImage(full)
                        gl.setDepth(d)
                        val out = gl.render(params, samples = DiskBlurReference.defaultSamples(preview = false))
                        val w = out.width
                        val h = out.height
                        full.recycle()
                        val base = m.photoName.substringBeforeLast('.')
                        val label = BlurModel.label(params.fNumber).removePrefix("f/").replace(',', '-')
                        val saved = photos.saveJpeg(out, "${base}_flou_f$label")
                        out.recycle()
                        ExportResult(saved, w, h, reducedSize)
                    }
                }
                _state.update {
                    it.copy(
                        exporting = false,
                        exportedUri = savedUri,
                        note = "Enregistrée dans Pictures/${PhotoRepository.ALBUM} (${w}×$h)" +
                            if (reduced) " — taille réduite pour tenir en mémoire." else ".",
                    )
                }
            } catch (e: OutOfMemoryError) {
                _state.update { it.copy(exporting = false, note = "Mémoire insuffisante pour l'export en pleine résolution.") }
            } catch (e: Exception) {
                _state.update { it.copy(exporting = false, note = "Échec de l'export : ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    private data class ExportResult(val uri: Uri, val width: Int, val height: Int, val reduced: Boolean)

    /** Libère le contexte GPU (appelé quand l'écran est quitté). */
    fun release() {
        released = true
        renderer?.close()
        renderer = null
    }

    override fun onCleared() {
        release()
    }

    private inline fun <R> GlBlurRenderer.use(block: (GlBlurRenderer) -> R): R =
        try { block(this) } finally { close() }
}
