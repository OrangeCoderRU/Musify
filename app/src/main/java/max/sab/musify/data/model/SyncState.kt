package max.sab.musify.data.model

data class AlbumKey(val artist: String, val title: String)

data class SyncScope(
    val fullCollection: Boolean = true,
    val albums: Set<AlbumKey> = emptySet(),
    val directories: Set<String> = emptySet()
) {
    val hasSelection: Boolean get() = albums.isNotEmpty() || directories.isNotEmpty()

    fun matches(track: Track): Boolean = matches(track.path, track.albumArtist ?: track.artist, track.album)
    fun matches(track: ManifestTrack): Boolean = matches(track.path, track.albumArtist ?: track.artist, track.album)

    private fun matches(path: String, artist: String, album: String): Boolean {
        if (fullCollection) return true
        if (AlbumKey(artist, album) in albums) return true
        return directories.any { directory -> path.startsWith(directory.trimEnd('/') + "/") }
    }
}

data class RenameOperation(
    val local: Track,
    val remote: ManifestTrack
)

data class SyncPlan(
    val generation: Int,
    val downloads: List<ManifestTrack>,
    val updates: List<ManifestTrack>,
    val deletes: List<Track>,
    val renames: List<RenameOperation>,
    val remoteTracks: List<ManifestTrack>,
    val localTrackCount: Int,
    val obsoletePaths: List<String> = emptyList(),
    val scope: SyncScope = SyncScope()
) {
    val downloadBytes: Long = (downloads + updates).sumOf { it.size }
    val isMassDeletion: Boolean
        get() = localTrackCount > 0 && deletes.size * 5 > localTrackCount
    val hasChanges: Boolean
        get() = downloads.isNotEmpty() || updates.isNotEmpty() || deletes.isNotEmpty() || renames.isNotEmpty()
}

data class SyncResult(
    val downloaded: Int,
    val updated: Int,
    val deleted: Int,
    val renamed: Int,
    val totalTracks: Int
)

data class SyncState(
    val isSyncing: Boolean = false,
    val progress: Float = 0f,
    val currentFile: String? = null,
    val error: String? = null,
    val lastResult: SyncResult? = null
)
