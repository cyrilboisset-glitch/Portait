package app.postfocus.ui.diag

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.postfocus.core.diag.CameraReport
import app.postfocus.core.diag.DeviceInfo
import app.postfocus.core.diag.DiagFormatter
import app.postfocus.diag.CameraDiagnosticsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DiagnosticViewModel(private val repository: CameraDiagnosticsRepository) : ViewModel() {

    sealed interface State {
        data object Loading : State
        data class Ready(val device: DeviceInfo, val cameras: List<CameraReport>, val text: String) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = _state

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _state.value = State.Loading
            _state.value = withContext(Dispatchers.Default) {
                try {
                    val device = repository.deviceInfo()
                    val cameras = repository.readAll()
                    State.Ready(device, cameras, DiagFormatter.format(device, cameras))
                } catch (e: Exception) {
                    State.Failed(e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }
}
