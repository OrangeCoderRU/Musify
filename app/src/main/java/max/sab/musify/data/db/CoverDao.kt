package max.sab.musify.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import max.sab.musify.data.model.CoverEntity

@Dao
interface CoverDao {
    @Query("SELECT * FROM covers")
    fun observeCovers(): Flow<List<CoverEntity>>

    @Query("SELECT * FROM covers")
    suspend fun getCovers(): List<CoverEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(cover: CoverEntity)

    @Query("DELETE FROM covers WHERE id = :id")
    suspend fun delete(id: String)
}
