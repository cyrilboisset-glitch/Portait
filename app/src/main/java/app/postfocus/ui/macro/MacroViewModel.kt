package app.postfocus.ui.macro

import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postfocus.camera.CameraXController
import app.postfocus.camera.FocusMonitor
import app.postfocus.camera.LensCatalog
import app.postfocus.core.camera.LensChoice
import app.postfocus.core.depth.DepthMap
import app.postfocus.core.depth.DepthMath
import app.postfocus.core.macro.FocusSweep
import app.postfocus.core.store.DepthSource
import app.postfocus.core.store.PhotoMeta
import app.postfocus.data.DepthStore
import app.postfocus.data.PhotoRepository
import app.postfocus.macro.MacroBurst
import app.postfocus.macro.MacroProcessor
import app.postfocus.macro.MacroResult
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Un objectif utilisable en macro : distance minimale de mise au point connue et mise au point manuelle possible. */
data class MacroLens(val lens: LensChoice, val minDiopters: Float)

class MacroViewModel(
    private val lensCatalog: LensCatalog,
    private val photos: PhotoRepository,
    private val depthStore: DepthStore,
    private val processor: MacroProcessor,
    private val cacheDir: File,
) : ViewModel() {

    sealed interface Phase {
        data object Setup : Phase
        data class Capturing(val index: Int, val total: Int, val diopters: Float) : Phase
        data class Processing(val stage: String, val progress: Float) : Phase
        data object Result : Phase
    }

    data class Ui(
        val loaded: Boolean = false,
        /** Objectifs sur lesquels la mise au point manuelle est possible. */
        val lenses: List<MacroLens> = emptyList(),
        /** Objectifs écartés (mise au point fixe ou manuelle indisponible), pour l'explication à l'écran. */
        val rejected: List<LensChoice> = emptyList(),
        val selected: MacroLens? = null,
        val frameCount: Int = 15,
        /** Plage de balayage en dioptries : [far, near]. */
        val farDiopters: Float = 0f,
        val nearDiopters: Float = 0f,
        val highDefinition: Boolean = false,
        val phase: Phase = Phase.Setup,
        val message: String? = null,
        val result: MacroResult? = null,
        val previewBitmap: Bitmap? = null,
        val depthBitmap: Bitmap? = null,
        val showDepth: Boolean = false,
        val savedUri: Uri? = null,
        val saving: Boolean = false,
    )

    private val _state = MutableStateFlow(Ui())
    val state: StateFlow<Ui> = _state
    private var job: Job? = null

    init {
        cacheDir.deleteRecursively() // images d'une rafale précédente interrompue
        viewModelScope.launch {
            val all = withContext(Dispatchers.Default) { runCatching { lensCatalog.load() }.getOrDefault(emptyList()) }
            val usable = mutableListOf<MacroLens>()
            val rejected = mutableListOf<LensChoice>()
            for (lens in all) {
                // Un sous-objectif d'une caméra logique (ex. ultra grand-angle) se juge sur ses propres
                // caractéristiques : la caméra logique peut annoncer une mise au point que ce sous-objectif n'a pas.
                val (minD, modes) = lensCatalog.focusInfo(lens.physicalId ?: lens.cameraId)
                // Mise au point manuelle possible = objectif à focale variable ET mode AF « désactivé » proposé.
                if (minD > 0f && CaptureRequest.CONTROL_AF_MODE_OFF in modes) usable += MacroLens(lens, minD) else rejected += lens
            }
            // Par défaut : l'objectif qui focalise le plus près (souvent l'ultra grand-angle sur téléphone).
            val default = usable.maxByOrNull { it.minDiopters }
            _state.update { it.copy(loaded = true, lenses = usable, rejected = rejected).withLens(default) }
        }
    }

    private fun Ui.withLens(lens: MacroLens?) =
        copy(selected = lens, nearDiopters = lens?.minDiopters ?: 0f, farDiopters = 0f)

    fun selectLens(lens: MacroLens) = _state.update { it.withLens(lens) }
    fun setFrameCount(n: Int) = _state.update { it.copy(frameCount = n.coerceIn(FocusSweep.MIN_FRAMES, FocusSweep.MAX_FRAMES)) }
    fun setRange(far: Float, near: Float) = _state.update { it.copy(farDiopters = far, nearDiopters = near) }
    fun setHighDefinition(v: Boolean) = _state.update { it.copy(highDefinition = v) }
    fun toggleDepth() = _state.update { it.copy(showDepth = !it.showDepth) }
    fun dismissMessage() = _state.update { it.copy(message = null) }
    fun onCameraError(msg: String) = _state.update { it.copy(message = msg) }

    /** Retour à la prise de vue (abandonne le résultat non enregistré). */
    fun discard() {
        job?.cancel()
        _state.update { it.copy(phase = Phase.Setup, result = null, previewBitmap = null, depthBitmap = null, savedUri = null, showDepth = false) }
    }

    /** Annule la rafale ou le traitement en cours. */
    fun cancel() {
        job?.cancel()
        _state.update { it.copy(phase = Phase.Setup, message = "Annulé.") }
    }

    /** Lance la rafale de mise au point puis le traitement. */
    fun start(controller: CameraXController, monitor: FocusMonitor) {
        val ui = _state.value
        if (job?.isActive == true || ui.selected == null) return
        val targets = FocusSweep.schedule(ui.nearDiopters, ui.farDiopters, ui.frameCount)
        val dir = File(cacheDir, System.currentTimeMillis().toString())
        job = viewModelScope.launch {
            try {
                _state.update { it.copy(phase = Phase.Capturing(0, targets.size, targets[0]), message = null) }
                val frames = MacroBurst.run(controller, monitor, targets, dir) { i, d ->
                    _state.update { it.copy(phase = Phase.Capturing(i, targets.size, d)) }
                }
                val summary = MacroBurst.report(frames)
                val result = withContext(Dispatchers.Default) {
                    processor.process(
                        frames, targets,
                        if (ui.highDefinition) MacroProcessor.FUSION_PIXELS_HIGH else MacroProcessor.FUSION_PIXELS_STANDARD,
                    ) { stage, p -> _state.update { s -> s.copy(phase = Phase.Processing(stage, p)) } }
                }
                val (preview, depthBmp) = withContext(Dispatchers.Default) { previews(result) }
                val notes = buildList {
                    add(summary)
                    if (result.alignmentFailures > 0) add("${result.alignmentFailures} alignement(s) impossible(s) (trépied conseillé)")
                    add("profondeur fiable sur ${(result.reliableShare * 100).toInt()} % de l'image")
                }.joinToString(" · ")
                _state.update {
                    it.copy(phase = Phase.Result, result = result, previewBitmap = preview, depthBitmap = depthBmp, message = notes, savedUri = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                fail("Mémoire insuffisante : réduisez le nombre d'images ou désactivez la haute définition.")
            } catch (e: Exception) {
                fail("Échec : ${e.message ?: e.javaClass.simpleName}")
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) { dir.deleteRecursively() }
            }
        }
    }

    private fun fail(msg: String) = _state.update { it.copy(phase = Phase.Setup, message = msg) }

    /** Enregistre l'image empilée dans la galerie + sa vraie carte de profondeur (pour le flou réglable). */
    fun save(onSaved: (Uri) -> Unit) {
        val ui = _state.value
        val result = ui.result ?: return
        ui.savedUri?.let { onSaved(it); return }
        if (ui.saving) return
        _state.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    val base = photos.timestampName("_macro")
                    val uri = photos.saveJpeg(result.fused, base)
                    val name = photos.displayName(uri) ?: "$base.jpg"
                    val focusDepth = DepthMath.medianInRegion(result.depth, 0.5f, 0.5f)
                    depthStore.save(
                        PhotoMeta(
                            photoName = name,
                            photoUri = uri.toString(),
                            imageWidth = result.fused.width,
                            imageHeight = result.fused.height,
                            depthWidth = result.depth.width,
                            depthHeight = result.depth.height,
                            depthSource = DepthSource.FOCUS_STACK,
                            focusDepth = focusDepth,
                            createdAtMs = System.currentTimeMillis(),
                        ),
                        result.depth,
                    )
                    uri
                }
                _state.update { it.copy(saving = false, savedUri = uri, message = "Enregistré dans Pictures/${PhotoRepository.ALBUM}") }
                onSaved(uri)
            } catch (e: Exception) {
                _state.update { it.copy(saving = false, message = "Enregistrement impossible : ${e.message ?: e.javaClass.simpleName}") }
            }
        }
    }

    /** Aperçu réduit de l'image empilée et représentation en gris de la profondeur (blanc = proche). */
    private fun previews(r: MacroResult): Pair<Bitmap, Bitmap> {
        val (w, h) = DepthMath.fitWithin(r.fused.width, r.fused.height, 1600)
        val preview = Bitmap.createScaledBitmap(r.fused, w, h, true)
        val d: DepthMap = r.depth
        val pixels = IntArray(d.data.size) {
            val g = (d.data[it].coerceIn(0f, 1f) * 255f).toInt()
            Color.rgb(g, g, g)
        }
        val depth = Bitmap.createBitmap(pixels, d.width, d.height, Bitmap.Config.ARGB_8888)
        return preview to depth
    }

    override fun onCleared() {
        job?.cancel()
        cacheDir.deleteRecursively()
    }

    val hasNoMacroLens: Boolean get() = _state.value.loaded && _state.value.lenses.isEmpty()
}
