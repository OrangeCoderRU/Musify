package max.sab.musify.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.google.gson.Gson
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import max.sab.musify.data.db.SettingsStore
import max.sab.musify.data.model.AlbumKey
import max.sab.musify.data.model.SyncPlan
import max.sab.musify.data.model.SyncScope
import max.sab.musify.data.repository.MusicRepository
import max.sab.musify.data.repository.SyncRepository
import max.sab.musify.sync.SyncWorker
import javax.inject.Inject

@HiltViewModel
class SyncViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: SyncRepository,
    private val settings: SettingsStore,
    musicRepository: MusicRepository
) : ViewModel() {
    private val gson = Gson()
    val state = repository.state
    val lastSyncTime = musicRepository.lastSyncTime
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val _scope = MutableStateFlow(SyncScope())
    val scope = _scope.asStateFlow()
    private val _plan = MutableStateFlow<SyncPlan?>(null)
    val plan = _plan.asStateFlow()
    private val _isPreparing = MutableStateFlow(false)
    val isPreparing = _isPreparing.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    val workInfo = WorkManager.getInstance(context)
        .getWorkInfosForUniqueWorkLiveData(SyncWorker.WORK_NAME)

    init {
        viewModelScope.launch {
            settings.syncScopeJson.collect { saved ->
                if (saved != null) {
                    runCatching { gson.fromJson(saved, SyncScope::class.java) }.getOrNull()?.let { _scope.value = it }
                }
            }
        }
    }

    fun setFullCollection(full: Boolean) = updateScope(
        if (full) SyncScope() else _scope.value.copy(fullCollection = false)
    )

    fun toggleAlbum(key: AlbumKey) = updateScope(_scope.value.let { current ->
        current.copy(
            fullCollection = false,
            albums = if (key in current.albums) current.albums - key else current.albums + key
        )
    })

    fun toggleDirectory(path: String) = updateScope(_scope.value.let { current ->
        current.copy(
            fullCollection = false,
            directories = if (path in current.directories) current.directories - path else current.directories + path
        )
    })

    fun prepare() = prepareScope(_scope.value)

    fun prepareAlbum(artist: String, title: String) {
        val albumScope = SyncScope(fullCollection = false, albums = setOf(AlbumKey(artist, title)))
        updateScope(albumScope)
        prepareScope(albumScope)
    }

    private fun prepareScope(scope: SyncScope) {
        if (_isPreparing.value) return
        if (!scope.fullCollection && !scope.hasSelection) {
            _error.value = "Выберите хотя бы один альбом или директорию"
            return
        }
        viewModelScope.launch {
            _isPreparing.value = true
            _error.value = null
            repository.preparePlan(scope).fold(
                onSuccess = { _plan.value = it },
                onFailure = { _error.value = it.message ?: "Не удалось получить манифест" }
            )
            _isPreparing.value = false
        }
    }

    fun confirm(context: Context) {
        val current = _plan.value ?: return
        SyncWorker.enqueue(context, current, confirmed = true)
        _plan.value = null
    }

    fun dismissPlan() {
        _plan.value = null
    }

    fun dismissError() {
        _error.value = null
    }

    private fun updateScope(value: SyncScope) {
        _scope.value = value
        viewModelScope.launch { settings.setSyncScopeJson(gson.toJson(value)) }
    }
}
