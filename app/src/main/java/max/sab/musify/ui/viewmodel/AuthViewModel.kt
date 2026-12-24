package max.sab.musify.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import max.sab.musify.data.repository.MusicRepository
import javax.inject.Inject

data class LoginUiState(
    val loading: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class AuthViewModel @Inject constructor(
    private val repository: MusicRepository
) : ViewModel() {
    private val _state = MutableStateFlow(LoginUiState())
    val state = _state.asStateFlow()
    val serverUrl = repository.serverUrl.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    fun login(serverUrl: String, username: String, password: String) {
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.value = LoginUiState(loading = true)
            repository.login(serverUrl, username, password).fold(
                onSuccess = { _state.value = LoginUiState() },
                onFailure = { _state.value = LoginUiState(error = it.message ?: "Не удалось войти") }
            )
        }
    }
}
