package max.sab.musify.ui.viewmodel

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import max.sab.musify.data.model.Track
import max.sab.musify.data.repository.MusicRepository
import max.sab.musify.service.PlaybackGuard
import max.sab.musify.service.PlaybackService
import java.io.File
import javax.inject.Inject

data class PlayerUiState(
    val queue: List<Track> = emptyList(),
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val bitrate: Int? = null,
    val shuffle: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val isConnected: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class PlayerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: MusicRepository,
    private val playbackGuard: PlaybackGuard
) : ViewModel() {
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var catalog: List<Track> = emptyList()
    private var lastRecordedId: String? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh(player)

        override fun onPlayerError(error: PlaybackException) {
            _state.update { it.copy(isPlaying = false, error = "Не удалось воспроизвести трек: ${error.errorCodeName}") }
        }
    }

    init {
        connect()
        viewModelScope.launch {
            repository.tracks.collect { tracks ->
                catalog = tracks
                controller?.let { current ->
                    if (current.mediaItemCount > 0 && _state.value.queue.isEmpty()) restoreQueue(current)
                    refresh(current)
                }
            }
        }
        viewModelScope.launch {
            while (true) {
                controller?.let { player ->
                    _state.update {
                        it.copy(
                            positionMs = player.currentPosition.coerceAtLeast(0),
                            durationMs = player.duration.takeIf { duration -> duration != C.TIME_UNSET }
                                ?.coerceAtLeast(0) ?: it.currentTrack?.durationMs ?: 0
                        )
                    }
                }
                delay(500)
            }
        }
    }

    private fun connect() {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener({
            controller = runCatching { future.get() }.getOrNull()?.also { player ->
                player.addListener(listener)
                restoreQueue(player)
                refresh(player)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun play(track: Track, tracks: List<Track>) {
        val player = controller ?: return
        val index = tracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        _state.update { it.copy(queue = tracks, currentTrack = track, error = null) }
        player.setMediaItems(tracks.map(::mediaItem), index, 0)
        player.prepare()
        player.play()
        refresh(player)
    }

    fun togglePlayPause() {
        controller?.let { if (it.isPlaying) it.pause() else if (it.mediaItemCount > 0) it.play() }
    }

    fun toggleLikedTrack() {
        val id = _state.value.currentTrack?.id ?: return
        viewModelScope.launch { repository.toggleLikedTrack(id) }
    }

    fun next() {
        controller?.seekToNextMediaItem()
    }

    fun previous() {
        controller?.let { if (it.currentPosition > 3_000) it.seekTo(0) else it.seekToPreviousMediaItem() }
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
    }

    fun playAt(index: Int) {
        controller?.seekToDefaultPosition(index)
        controller?.play()
    }

    fun toggleShuffle() {
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    fun toggleRepeat() {
        controller?.let {
            it.repeatMode = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
        }
    }

    fun stop() {
        controller?.stop()
        controller?.clearMediaItems()
        playbackGuard.updateActiveTrack(null)
        _state.value = PlayerUiState(isConnected = controller != null)
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun mediaItem(track: Track): MediaItem {
        val localFile = track.localPath?.let(::File)?.takeIf { track.isDownloaded && it.isFile }
        val artwork = track.localCoverPath?.let(::File)?.takeIf(File::isFile)?.let(Uri::fromFile)
            ?: repository.coverUrl(track.coverId)?.let(Uri::parse)
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setArtworkUri(artwork)
            .build()
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(localFile?.let(Uri::fromFile) ?: Uri.parse(repository.mediaUrl(track.id)))
            .setMediaMetadata(metadata)
            .build()
    }

    private fun restoreQueue(player: Player) {
        val ids = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
        val tracks = ids.mapNotNull { id -> catalog.firstOrNull { it.id == id } }
        if (tracks.size == ids.size) _state.update { it.copy(queue = tracks) }
    }

    private fun refresh(player: Player) {
        val id = player.currentMediaItem?.mediaId
        val track = catalog.firstOrNull { it.id == id }
            ?: _state.value.queue.firstOrNull { it.id == id }
        _state.update {
            it.copy(
                currentTrack = track,
                isPlaying = player.isPlaying,
                durationMs = player.duration.takeIf { duration -> duration != C.TIME_UNSET }
                    ?.coerceAtLeast(0) ?: track?.durationMs ?: 0,
                bitrate = currentAudioBitrate(player, track),
                shuffle = player.shuffleModeEnabled,
                repeatMode = player.repeatMode,
                isConnected = true
            )
        }
        val localPath = track?.localPath?.takeIf { track.isDownloaded && File(it).isFile }
        playbackGuard.updateActiveTrack(localPath)
        if (track != null && track.id != lastRecordedId) {
            lastRecordedId = track.id
            viewModelScope.launch { repository.recordListen(track.id) }
        }
    }

    override fun onCleared() {
        controller?.removeListener(listener)
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        controller = null
        super.onCleared()
    }
}
