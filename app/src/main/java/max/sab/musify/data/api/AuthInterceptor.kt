package max.sab.musify.data.api

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import max.sab.musify.data.db.SettingsStore
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject

class AuthInterceptor @Inject constructor(
    private val settings: SettingsStore
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val path = request.url.encodedPath
        if (path.endsWith("/v1/auth/login") || path.endsWith("/v1/auth/refresh")) {
            return chain.proceed(request)
        }
        val token = runBlocking { settings.accessToken.first() }
        val authenticated = if (token.isNullOrBlank()) request else request.newBuilder()
            .header("Authorization", "Bearer $token")
            .build()
        return chain.proceed(authenticated)
    }
}
