package max.sab.musify.data.api

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ServerUrls {
    fun normalize(value: String): String {
        val url = value.trim().trimEnd('/').toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Введите корректный адрес сервера")
        require(url.scheme == "https" || (url.scheme == "http" && isLocalHost(url.host))) {
            "HTTP разрешён только для локального NAS; для внешнего адреса используйте HTTPS"
        }
        require(url.host.isNotBlank() && url.query == null && url.fragment == null) {
            "Адрес сервера не должен содержать запрос или фрагмент"
        }
        require(url.username.isEmpty() && url.password.isEmpty()) {
            "Не указывайте логин и пароль в адресе сервера"
        }
        require(url.encodedPath == "/" || url.encodedPath.isEmpty()) {
            "Укажите адрес сервера без пути"
        }
        return url.toString().trimEnd('/')
    }

    private fun isLocalHost(host: String): Boolean {
        val normalized = host.removeSurrounding("[", "]").lowercase()
        if (normalized == "localhost" || normalized == "::1" || normalized.startsWith("fc") ||
            normalized.startsWith("fd") || normalized.startsWith("fe80:")
        ) return true
        val parts = normalized.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4 || parts.any { it !in 0..255 }) return false
        return parts[0] == 10 || parts[0] == 127 ||
            (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 172 && parts[1] in 16..31)
    }
}
