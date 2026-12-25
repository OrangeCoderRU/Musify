package max.sab.musify.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import max.sab.musify.data.repository.MusicRepository
import javax.inject.Inject

@HiltViewModel
class AppViewModel @Inject constructor(
    private val repository: MusicRepository
) : ViewModel() {
    val isLoggedIn = repository.isLoggedIn.map<Boolean, Boolean?> { it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val tracks = repository.tracks.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val likedTracks = repository.likedTracks.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val albums = repository.albums.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val artists = repository.artists.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val recentTracks = repository.recentTracks.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing = _isRefreshing.asStateFlow()
    private val _catalogError = MutableStateFlow<String?>(null)
    val catalogError = _catalogError.asStateFlow()
    private var loadedForSession = false

    init {
        viewModelScope.launch {
            isLoggedIn.collect { loggedIn ->
                if (loggedIn == true && !loadedForSession) {
                    loadedForSession = true
                    refreshCatalog()
                }
                if (loggedIn == false) loadedForSession = false
            }
        }
    }

    fun refreshCatalog() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            repository.refreshCatalog().onFailure {
                _catalogError.value = it.message ?: "Не удалось обновить каталог"
            }
            _isRefreshing.value = false
        }
    }

    fun toggleLikedTrack(id: String) {
        viewModelScope.launch { repository.toggleLikedTrack(id) }
    }

    fun dismissError() {
        _catalogError.value = null
    }
}
