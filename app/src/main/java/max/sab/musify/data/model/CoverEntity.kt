package max.sab.musify.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "covers")
data class CoverEntity(
    @PrimaryKey val id: String,
    val localPath: String,
    val sha256: String,
    val size: Long
)
