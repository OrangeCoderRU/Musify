package max.sab.musify.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import max.sab.musify.data.repository.MusicRepository
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: MusicRepository
) : ViewModel() {
    val serverUrl = repository.serverUrl.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val wifiOnly = repository.wifiOnly.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val storageLimitGb = repository.storageLimitGb.stateIn(viewModelScope, SharingStarted.Eagerly, 32)
    val lastSyncTime = repository.lastSyncTime.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setWifiOnly(value: Boolean) = viewModelScope.launch { repository.setWifiOnly(value) }
    fun setStorageLimit(value: Int) = viewModelScope.launch { repository.setStorageLimitGb(value) }
    fun logout() = viewModelScope.launch { repository.logout() }
}
