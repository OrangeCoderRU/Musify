package max.sab.musify.data.api

class ApiException(val statusCode: Int, message: String) : Exception(message)

fun <T> retrofit2.Response<T>.bodyOrThrow(): T {
    if (!isSuccessful) throw ApiException(code(), errorMessage(code()))
    return body() ?: throw ApiException(code(), "Сервер вернул пустой ответ")
}

fun errorMessage(code: Int): String = when (code) {
    401 -> "Сессия истекла. Войдите снова"
    403 -> "Доступ запрещён"
    409, 412 -> "Коллекция изменилась. Повторите синхронизацию"
    in 500..599 -> "Сервер недоступен (HTTP $code)"
    else -> "Ошибка сервера (HTTP $code)"
}
