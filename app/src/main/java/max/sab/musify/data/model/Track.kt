package max.sab.musify.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tracks",
    indices = [Index("artist"), Index("album"), Index("sha256")]
)
data class Track(
    @PrimaryKey val id: String,
    val path: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String?,
    val trackNumber: Int,
    val discNumber: Int,
    val durationMs: Long,
    val size: Long,
    val sha256: String,
    val coverId: String?,
    val format: String,
    val isDownloaded: Boolean = false,
    val localPath: String? = null,
    val generation: Int = 0
)

data class Album(
    val id: String,
    val title: String,
    val artist: String,
    val coverId: String?,
    val trackCount: Int,
    val downloadedTrackCount: Int
)

data class Artist(
    val name: String,
    val albumCount: Int,
    val trackCount: Int
)
