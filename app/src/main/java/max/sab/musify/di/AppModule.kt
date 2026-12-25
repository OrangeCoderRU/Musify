package max.sab.musify.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import max.sab.musify.data.api.AuthInterceptor
import max.sab.musify.data.api.DynamicBaseUrlInterceptor
import max.sab.musify.data.api.MusicApi
import max.sab.musify.data.api.TokenAuthenticator
import max.sab.musify.data.db.AppDatabase
import max.sab.musify.data.db.TrackDao
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL(
            "CREATE TABLE IF NOT EXISTS `covers` (" +
                "`id` TEXT NOT NULL, `localPath` TEXT NOT NULL, `sha256` TEXT NOT NULL, " +
                "`size` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
    }
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase = Room.databaseBuilder(
        context,
        AppDatabase::class.java,
        "musify.db"
    ).addMigrations(MIGRATION_1_2).build()

    @Provides
    fun trackDao(database: AppDatabase): TrackDao = database.trackDao()

    @Provides
    fun coverDao(database: AppDatabase) = database.coverDao()

    @Provides
    @Singleton
    fun okHttpClient(
        dynamicBaseUrl: DynamicBaseUrlInterceptor,
        auth: AuthInterceptor,
        authenticator: TokenAuthenticator
    ): OkHttpClient {
        val logging = HttpLoggingInterceptor().apply { level = HttpLoggingInterceptor.Level.BASIC }
        return OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .addInterceptor(dynamicBaseUrl)
            .addInterceptor(auth)
            .addInterceptor(logging)
            .authenticator(authenticator)
            .build()
    }

    @Provides
    @Singleton
    fun musicApi(client: OkHttpClient): MusicApi = Retrofit.Builder()
        .baseUrl("https://musify.invalid/")
        .client(client)
        .addConverterFactory(GsonConverterFactory.create())
        .build()
        .create(MusicApi::class.java)
}
