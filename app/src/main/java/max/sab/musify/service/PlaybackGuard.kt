package max.sab.musify.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaybackGuard @Inject constructor() {
    private val _activeLocalPath = MutableStateFlow<String?>(null)
    val activeLocalPath: StateFlow<String?> = _activeLocalPath.asStateFlow()
    private val pendingDeletions = mutableSetOf<String>()

    fun updateActiveTrack(localPath: String?) {
        val normalized = localPath?.let(::File)?.canonicalOrNull()
        synchronized(pendingDeletions) {
            _activeLocalPath.value = normalized
            val ready = pendingDeletions.filter { it != normalized }
            ready.forEach { path ->
                val file = File(path)
                if (!file.exists() || file.delete()) pendingDeletions.remove(path)
            }
        }
    }

    fun deleteWhenNotPlaying(file: File) {
        val path = file.canonicalOrNull() ?: return
        val deleteNow = synchronized(pendingDeletions) {
            if (path == _activeLocalPath.value) {
                pendingDeletions += path
                false
            } else true
        }
        if (deleteNow) file.delete()
    }
}

private fun File.canonicalOrNull(): String? = runCatching { canonicalPath }.getOrNull()
