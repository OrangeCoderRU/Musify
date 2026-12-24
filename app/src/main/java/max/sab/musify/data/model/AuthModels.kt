package max.sab.musify.data.model

data class LoginRequest(val username: String, val password: String)
data class RefreshRequest(val refreshToken: String)

data class LoginResponse(
    val accessToken: String,
    val refreshToken: String,
    val expiresIn: Long
)

data class TracksResponse(
    val tracks: List<ManifestTrack>,
    val nextCursor: String?
)
