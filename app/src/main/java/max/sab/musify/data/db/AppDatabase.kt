package max.sab.musify.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import max.sab.musify.data.model.CoverEntity
import max.sab.musify.data.model.Track

@Database(entities = [Track::class, CoverEntity::class], version = 2, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun coverDao(): CoverDao
}
