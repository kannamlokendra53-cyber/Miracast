package com.miracast.app

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.miracast.app.dlna.DlnaController
import com.miracast.app.dlna.DlnaDiscovery
import com.miracast.app.dlna.MediaServer
import com.miracast.app.dlna.TvDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class UiState(
    val scanning: Boolean = false,
    val devices: List<TvDevice> = emptyList(),
    val selected: TvDevice? = null,
    val mediaName: String? = null,
    val status: String = "Scan for TVs to get started"
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val server = MediaServer(app)
    private var pickedUri: Uri? = null
    private var pickedMime = "video/mp4"

    fun scan() {
        viewModelScope.launch {
            _state.update { it.copy(scanning = true, status = "Looking for TVs...") }
            val found = runCatching { DlnaDiscovery.discover(getApplication()) }
                .getOrDefault(emptyList())
            _state.update {
                it.copy(
                    scanning = false,
                    devices = found,
                    selected = found.firstOrNull { d -> d == it.selected },
                    status = if (found.isEmpty()) {
                        "No TVs found. Check that your phone and TV are on the same Wi-Fi."
                    } else {
                        "Found ${found.size} TV(s). Tap one to select it."
                    }
                )
            }
            Sound.play(if (found.isEmpty()) Sound.Kind.ERROR else Sound.Kind.SUCCESS)
        }
    }

    fun select(device: TvDevice) {
        _state.update { it.copy(selected = device, status = "Selected ${device.name}") }
        Sound.play(Sound.Kind.TAP)
    }

    fun pick(uri: Uri) {
        val resolver = getApplication<Application>().contentResolver
        pickedUri = uri
        pickedMime = resolver.getType(uri) ?: "video/mp4"
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            ?: "Selected media"
        _state.update { it.copy(mediaName = name) }
        Sound.play(Sound.Kind.TAP)
    }

    fun cast() {
        val device = _state.value.selected ?: return
        val uri = pickedUri ?: return
        viewModelScope.launch {
            _state.update { it.copy(status = "Sending to ${device.name}...") }
            runCatching {
                val url = withContext(Dispatchers.IO) { server.start(uri, pickedMime) }
                DlnaController.cast(device, url, pickedMime)
            }.onSuccess {
                _state.update { it.copy(status = "Casting to ${device.name}") }
                Sound.play(Sound.Kind.SUCCESS)
            }.onFailure { e ->
                _state.update { it.copy(status = "Couldn't cast: ${e.message}") }
                Sound.play(Sound.Kind.ERROR)
            }
        }
    }

    fun pause() = control("Paused") { DlnaController.pause(it) }
    fun resume() = control("Playing") { DlnaController.resume(it) }
    fun stop() = control("Stopped") { DlnaController.stop(it) }

    private fun control(done: String, action: suspend (TvDevice) -> Unit) {
        val device = _state.value.selected ?: return
        viewModelScope.launch {
            runCatching { action(device) }
                .onSuccess {
                    _state.update { it.copy(status = done) }
                    Sound.play(Sound.Kind.TAP)
                }
                .onFailure { e ->
                    _state.update { it.copy(status = "Command failed: ${e.message}") }
                    Sound.play(Sound.Kind.ERROR)
                }
        }
    }

    override fun onCleared() {
        server.stop()
    }
}
