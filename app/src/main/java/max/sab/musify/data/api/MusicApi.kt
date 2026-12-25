package max.sab.musify.data.api

import max.sab.musify.data.model.LoginRequest
import max.sab.musify.data.model.LoginResponse
import max.sab.musify.data.model.RefreshRequest
import max.sab.musify.data.model.SyncManifest
import max.sab.musify.data.model.TracksResponse
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.HEAD
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

interface MusicApi {
    @POST("v1/auth/login")
    suspend fun login(@Body request: LoginRequest): Response<LoginResponse>

    @POST("v1/auth/refresh")
    suspend fun refresh(@Body request: RefreshRequest): Response<LoginResponse>

    @POST("v1/auth/logout")
    suspend fun logout(): Response<Unit>

    @GET("v1/library/tracks")
    suspend fun getTracks(
        @Query("query") query: String? = null,
        @Query("cursor") cursor: String? = null
    ): Response<TracksResponse>

    @GET("v1/sync/manifest")
    suspend fun getManifest(): Response<SyncManifest>

    @POST("v1/sync/rescan")
    suspend fun rescan(): Response<Unit>

    @GET("v1/covers/{coverId}")
    suspend fun getCover(@Path("coverId") coverId: String): Response<ResponseBody>

    @GET("v1/media/{trackId}")
    @Streaming
    suspend fun getMedia(
        @Path("trackId") trackId: String,
        @Query("sha256") expectedHash: String? = null,
        @Header("Range") range: String? = null
    ): Response<ResponseBody>
}
