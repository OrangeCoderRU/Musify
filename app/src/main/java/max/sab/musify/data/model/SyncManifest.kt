package max.sab.musify.data.model

data class SyncManifest(
    val generation: Int,
    val createdAt: String,
    val tracks: List<ManifestTrack>,
    val manifestSha256: String
)

data class ManifestTrack(
    val id: String,
    val path: String,
    val size: Long,
    val modifiedAt: String,
    val sha256: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String?,
    val trackNumber: Int,
    val discNumber: Int,
    val durationMs: Long,
    val coverId: String?,
    val format: String
)

fun ManifestTrack.toTrack(
    generation: Int,
    downloaded: Track? = null
) = Track(
    id = id,
    path = path,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    trackNumber = trackNumber,
    discNumber = discNumber,
    durationMs = durationMs,
    size = size,
    sha256 = sha256,
    coverId = coverId,
    format = format,
    isDownloaded = downloaded?.isDownloaded == true,
    localPath = downloaded?.localPath,
    generation = generation
)
