package max.sab.musify.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import max.sab.musify.data.model.Track

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY artist, album, discNumber, trackNumber, title")
    fun observeTracks(): Flow<List<Track>>

    @Query("SELECT * FROM tracks ORDER BY generation DESC, artist, album, discNumber, trackNumber")
    suspend fun getAllTracks(): List<Track>

    @Query("SELECT * FROM tracks WHERE isDownloaded = 1")
    suspend fun getDownloadedTracks(): List<Track>

    @Query("SELECT * FROM tracks WHERE id = :id LIMIT 1")
    suspend fun getTrack(id: String): Track?

    @Query("SELECT * FROM tracks WHERE title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%' ORDER BY artist, album, discNumber, trackNumber")
    fun searchTracks(query: String): Flow<List<Track>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(track: Track)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(tracks: List<Track>)

    @Query("DELETE FROM tracks WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM tracks")
    suspend fun deleteAll()

    @Transaction
    suspend fun replaceAll(tracks: List<Track>) {
        deleteAll()
        upsertAll(tracks)
    }
}
