package app.postfocus.ui.capture

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postfocus.camera.LensCatalog
import app.postfocus.core.camera.LensChoice
import app.postfocus.data.PhotoRepository
import app.postfocus.depth.DepthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CaptureViewModel(
    private val photos: PhotoRepository,
    private val lensCatalog: LensCatalog,
    private val depth: DepthRepository,
) : ViewModel() {

    /** État du calcul de profondeur (affiché sous l'aperçu). */
    val depthStatus: StateFlow<DepthRepository.Status> = depth.status


    data class UiState(
        val lensesLoaded: Boolean = false,
        val lenses: List<LensChoice> = emptyList(),
        val selected: LensChoice? = null,
        val capturing: Boolean = false,
        /** L'appareil sait enregistrer DNG + JPEG sur l'objectif courant. */
        val rawSupported: Boolean = false,
        /** L'utilisateur a demandé DNG + JPEG. */
        val rawEnabled: Boolean = false,
        val lastUri: Uri? = null,
        val lastThumb: Bitmap? = null,
        val message: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    init {
        viewModelScope.launch {
            val lenses = withContext(Dispatchers.Default) { runCatching { lensCatalog.load() }.getOrDefault(emptyList()) }
            // Objectif par défaut : le principal s'il existe, sinon le premier de la liste.
            val default = lenses.firstOrNull { it.role == app.postfocus.core.camera.LensRole.PRINCIPAL } ?: lenses.firstOrNull()
            _state.update { it.copy(lensesLoaded = true, lenses = lenses, selected = default) }
        }
    }

    fun selectLens(lens: LensChoice) = _state.update { it.copy(selected = lens) }
    fun newPhotoName(): String = photos.timestampName()
    fun dngOptions(name: String) = photos.dngCaptureOptions(name)

    fun onRawSupport(supported: Boolean) = _state.update {
        // Si l'objectif courant ne sait pas faire de DNG, l'option est désactivée (et le bouton masqué).
        it.copy(rawSupported = supported, rawEnabled = it.rawEnabled && supported)
    }

    fun setRawEnabled(v: Boolean) = _state.update { it.copy(rawEnabled = v && it.rawSupported) }

    /** Fin d'une capture DNG + JPEG : on retrouve le JPEG pour lancer la profondeur et la miniature. */
    fun onRawSaved(baseName: String) {
        val uri = photos.findJpeg(baseName)
        if (uri == null) {
            _state.update { it.copy(capturing = false, message = "DNG + JPEG enregistrés dans Pictures/${PhotoRepository.ALBUM}") }
            return
        }
        onSaved(uri)
        _state.update { it.copy(message = "DNG + JPEG enregistrés dans Pictures/${PhotoRepository.ALBUM}") }
    }
    fun jpegOptions(name: String) = photos.jpegCaptureOptions(name)

    fun onCaptureStarted() = _state.update { it.copy(capturing = true, message = null) }

    fun onSaved(uri: Uri) {
        // La carte de profondeur est calculée en arrière-plan : la prise de vue suivante n'attend pas.
        depth.enqueue(uri)
        _state.update { it.copy(capturing = false, lastUri = uri, message = "Photo enregistrée dans Pictures/${PhotoRepository.ALBUM}") }
        viewModelScope.launch {
            val thumb = withContext(Dispatchers.IO) { photos.loadThumbnail(uri, 256) }
            _state.update { if (it.lastUri == uri) it.copy(lastThumb = thumb) else it }
        }
    }

    fun onError(message: String) = _state.update { it.copy(capturing = false, message = message) }
    fun dismissMessage() = _state.update { it.copy(message = null) }
}
