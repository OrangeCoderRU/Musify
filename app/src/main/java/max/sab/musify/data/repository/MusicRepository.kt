package max.sab.musify.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import max.sab.musify.data.api.MusicApi
import max.sab.musify.data.api.ServerUrls
import max.sab.musify.data.api.bodyOrThrow
import max.sab.musify.data.db.CoverDao
import max.sab.musify.data.db.SettingsStore
import max.sab.musify.data.db.TrackDao
import max.sab.musify.data.db.toggleLikedId
import max.sab.musify.data.model.Album
import max.sab.musify.data.model.Artist
import max.sab.musify.data.model.LoginRequest
import max.sab.musify.data.model.Track
import max.sab.musify.data.model.toTrack
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MusicRepository @Inject constructor(
    private val dao: TrackDao,
    private val coverDao: CoverDao,
    private val coverRepository: CoverRepository,
    private val api: MusicApi,
    val settings: SettingsStore
) {
    private val likedIdsOverride = MutableStateFlow<Set<String>?>(null)
    private val likedIds = combine(settings.likedTrackIds, likedIdsOverride) { stored, override ->
        override ?: stored
    }
    private val likeMutex = Mutex()

    val tracks: Flow<List<Track>> = dao.observeTracks().withMetadata()
    val likedTracks: Flow<List<Track>> = combine(dao.observeTracks().withMetadata(), likedIds, ::selectLikedTracks)
    val isLoggedIn: Flow<Boolean> = settings.isLoggedIn
    val wifiOnly: Flow<Boolean> = settings.wifiOnly
    val storageLimitGb: Flow<Int> = settings.storageLimitGb
    val lastSyncTime: Flow<Long?> = settings.lastSyncTime
    val serverUrl: Flow<String> = settings.serverUrl

    val albums: Flow<List<Album>> = tracks.map { list ->
        list.groupBy { (it.albumArtist?.takeIf(String::isNotBlank) ?: it.artist) to it.album }
            .map { (key, albumTracks) ->
                Album(
                    id = albumId(key.first, key.second),
                    title = key.second,
                    artist = key.first,
                    coverId = albumTracks.firstNotNullOfOrNull { it.coverId },
                    trackCount = albumTracks.size,
                    downloadedTrackCount = albumTracks.count { it.isDownloaded },
                    localCoverPath = albumTracks.firstNotNullOfOrNull { it.localCoverPath }
                )
            }
            .sortedWith(compareBy(Album::artist, Album::title))
    }

    val artists: Flow<List<Artist>> = tracks.map { list ->
        list.groupBy { it.albumArtist?.takeIf(String::isNotBlank) ?: it.artist }
            .map { (name, artistTracks) ->
                Artist(
                    name = name,
                    albumCount = artistTracks.map { it.album }.distinct().size,
                    trackCount = artistTracks.size
                )
            }
            .sortedBy { it.name }
    }

    val recentTracks: Flow<List<Track>> = combine(tracks, settings.recentTrackIds) { all, ids ->
        val byId = all.associateBy { it.id }
        ids.mapNotNull(byId::get)
    }

    fun search(query: String): Flow<List<Track>> = dao.searchTracks(query.trim()).withMetadata()

    suspend fun toggleLikedTrack(id: String) = likeMutex.withLock {
        val current = likedIdsOverride.value ?: settings.likedTrackIds.first()
        likedIdsOverride.value = toggleLikedId(current, id)
        try {
            settings.toggleLikedTrack(id)
        } catch (error: Throwable) {
            likedIdsOverride.value = current
            throw error
        }
    }

    private fun Flow<List<Track>>.withMetadata(): Flow<List<Track>> =
        combine(this, likedIds, coverDao.observeCovers()) { tracks, likedIds, covers ->
            val localPaths = covers.associate { it.id to it.localPath }
            tracks.map { track ->
                track.also {
                    it.isLiked = track.id in likedIds
                    it.localCoverPath = track.coverId?.let(localPaths::get)
                }
            }
        }

    suspend fun login(serverUrl: String, username: String, password: String): Result<Unit> = runCatching {
        val normalized = ServerUrls.normalize(serverUrl)
        require(username.isNotBlank()) { "Введите имя пользователя" }
        require(password.isNotEmpty()) { "Введите пароль" }
        settings.setServerUrl(normalized)
        val tokens = api.login(LoginRequest(username, password)).bodyOrThrow()
        settings.saveTokens(tokens.accessToken, tokens.refreshToken)
    }

    suspend fun logout() {
        runCatching { api.logout() }
        settings.clearAuth()
    }

    suspend fun refreshCatalog(): Result<Unit> = runCatching {
        val manifest = api.getManifest().bodyOrThrow()
        val local = dao.getAllTracks().associateBy { it.id }
        dao.replaceAll(manifest.tracks.map { remote ->
            val old = local[remote.id]?.takeIf {
                it.sha256 == remote.sha256 && it.path == remote.path &&
                    it.localPath?.let(::File)?.exists() == true
            }
            remote.toTrack(manifest.generation, old)
        })
        coverRepository.syncCovers(manifest.tracks.filter { local[it.id]?.isDownloaded == true })
        coverRepository.prune(manifest.tracks.mapNotNull { it.coverId }.toSet())
    }

    suspend fun setWifiOnly(value: Boolean) = settings.setWifiOnly(value)
    suspend fun setStorageLimitGb(value: Int) = settings.setStorageLimitGb(value)
    suspend fun recordListen(id: String) = settings.addRecentTrack(id)

    fun coverUrl(coverId: String?): String? {
        if (coverId.isNullOrBlank()) return null
        return PLACEHOLDER_URL.newBuilder()
            .addPathSegments("v1/covers")
            .addPathSegment(coverId)
            .build()
            .toString()
    }

    fun mediaUrl(trackId: String): String = PLACEHOLDER_URL.newBuilder()
        .addPathSegments("v1/media")
        .addPathSegment(trackId)
        .build()
        .toString()

    private companion object {
        val PLACEHOLDER_URL = "https://musify.invalid/".toHttpUrl()
    }

    private fun albumId(artist: String, album: String) = "$artist\u0000$album"
}

internal fun selectLikedTracks(tracks: List<Track>, likedIds: Set<String>): List<Track> =
    tracks.filter { it.id in likedIds }.onEach { it.isLiked = true }
