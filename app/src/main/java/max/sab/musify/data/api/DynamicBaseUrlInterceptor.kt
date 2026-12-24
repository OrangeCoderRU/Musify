package max.sab.musify.data.api

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import max.sab.musify.data.db.SettingsStore
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject

class DynamicBaseUrlInterceptor @Inject constructor(
    private val settings: SettingsStore
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != PLACEHOLDER_HOST) return chain.proceed(request)
        val server = runBlocking { settings.serverUrl.first() }
        require(server.isNotBlank()) { "Сервер не настроен" }
        val base = server.toHttpUrl()
        val url = request.url.newBuilder()
            .scheme(base.scheme)
            .host(base.host)
            .port(base.port)
            .build()
        return chain.proceed(request.newBuilder().url(url).build())
    }

    private companion object {
        const val PLACEHOLDER_HOST = "musify.invalid"
    }
}
