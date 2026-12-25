package max.sab.musify.data.repository

import android.content.Context
import android.system.Os
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import max.sab.musify.data.api.ApiException
import max.sab.musify.data.api.MusicApi
import max.sab.musify.data.api.bodyOrThrow
import max.sab.musify.data.api.errorMessage
import max.sab.musify.data.db.CoverDao
import max.sab.musify.data.model.CoverEntity
import max.sab.musify.data.model.ManifestTrack
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CoverRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: MusicApi,
    private val dao: CoverDao
) {
    private val coversDir: File
        get() = File(context.filesDir, "covers")

    suspend fun syncCovers(tracks: List<ManifestTrack>) = withContext(Dispatchers.IO) {
        val requiredIds = tracks.mapNotNull { it.coverId }.toSet()
        val existing = dao.getCovers().associateBy { it.id }
        for (id in requiredIds) {
            val local = existing[id]?.let { File(it.localPath) }
            if (local?.isFile == true && local.length() == existing.getValue(id).size &&
                computeSha256(local).equals(id, ignoreCase = true)
            ) {
                continue
            }
            download(id)
        }
    }

    suspend fun prune(validIds: Set<String>) = withContext(Dispatchers.IO) {
        dao.getCovers().filter { it.id !in validIds }.forEach { cover ->
            File(cover.localPath).delete()
            dao.delete(cover.id)
        }
    }

    private suspend fun download(id: String) {
        require(SHA256.matches(id)) { "Некорректный идентификатор обложки" }
        coversDir.mkdirs()
        val target = File(coversDir, id)
        val partial = File(coversDir, "$id.partial")
        partial.delete()
        val response = api.getCover(id)
        if (!response.isSuccessful) throw ApiException(response.code(), errorMessage(response.code()))
        val body = response.bodyOrThrow()
        body.byteStream().use { input ->
            FileOutputStream(partial).use { output ->
                val buffer = ByteArray(32 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_COVER_BYTES) throw IOException("Обложка превышает 10 МБ")
                    output.write(buffer, 0, read)
                }
            }
        }
        if (partial.length() == 0L || !computeSha256(partial).equals(id, ignoreCase = true)) {
            partial.delete()
            throw IOException("SHA-256 обложки не совпадает")
        }
        if (target.exists() && !target.delete()) throw IOException("Не удалось заменить старую обложку")
        try {
            Os.rename(partial.absolutePath, target.absolutePath)
        } catch (error: Exception) {
            partial.delete()
            throw IOException("Не удалось сохранить обложку", error)
        }
        dao.upsert(CoverEntity(id, target.absolutePath, id, target.length()))
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val MAX_COVER_BYTES = 10L * 1024 * 1024
        val SHA256 = Regex("^[0-9a-fA-F]{64}$")
    }
}
