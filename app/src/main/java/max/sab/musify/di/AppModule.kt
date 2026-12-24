package max.sab.musify.di

import android.content.Context
import androidx.room.Room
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

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase = Room.databaseBuilder(
        context,
        AppDatabase::class.java,
        "musify.db"
    ).build()

    @Provides
    fun trackDao(database: AppDatabase): TrackDao = database.trackDao()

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
