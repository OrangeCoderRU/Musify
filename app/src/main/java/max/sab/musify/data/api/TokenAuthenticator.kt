package max.sab.musify.data.api

import dagger.Lazy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import max.sab.musify.data.db.SettingsStore
import max.sab.musify.data.model.RefreshRequest
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import javax.inject.Inject

class TokenAuthenticator @Inject constructor(
    private val settings: SettingsStore,
    private val api: Lazy<MusicApi>
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        val path = response.request.url.encodedPath
        if (path.endsWith("/v1/auth/refresh") || path.endsWith("/v1/auth/login")) return null
        if (responseCount(response) >= 2) return null
        val oldHeader = response.request.header("Authorization") ?: return null

        return synchronized(this) {
            runBlocking {
                val currentToken = settings.accessToken.first()
                if (!currentToken.isNullOrBlank() && oldHeader != "Bearer $currentToken") {
                    return@runBlocking response.request.withToken(currentToken)
                }
                val refreshToken = settings.refreshToken.first()
                if (refreshToken.isNullOrBlank()) {
                    settings.clearAuth()
                    return@runBlocking null
                }
                val refreshed = runCatching { api.get().refresh(RefreshRequest(refreshToken)) }.getOrNull()
                val body = refreshed?.takeIf { it.isSuccessful }?.body()
                if (body == null) {
                    settings.clearAuth()
                    null
                } else {
                    settings.saveTokens(body.accessToken, body.refreshToken)
                    response.request.withToken(body.accessToken)
                }
            }
        }
    }

    private fun Request.withToken(token: String): Request = newBuilder()
        .header("Authorization", "Bearer $token")
        .build()

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}
