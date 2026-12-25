package max.sab.musify.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import android.system.Os
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import max.sab.musify.data.api.ApiException
import max.sab.musify.data.api.MusicApi
import max.sab.musify.data.api.bodyOrThrow
import max.sab.musify.data.api.errorMessage
import max.sab.musify.data.db.SettingsStore
import max.sab.musify.data.db.TrackDao
import max.sab.musify.data.model.ManifestTrack
import max.sab.musify.data.model.SyncManifest
import max.sab.musify.data.model.SyncPlan
import max.sab.musify.data.model.SyncResult
import max.sab.musify.data.model.SyncScope
import max.sab.musify.data.model.SyncState
import max.sab.musify.data.model.Track
import max.sab.musify.data.model.toTrack
import max.sab.musify.service.PlaybackGuard
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: TrackDao,
    private val api: MusicApi,
    private val settings: SettingsStore,
    private val planner: SyncPlanner,
    private val coverRepository: CoverRepository,
    private val playbackGuard: PlaybackGuard
) {
    private val _state = MutableStateFlow(SyncState())
    val state = _state.asStateFlow()

    private val musicDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "music")
    private val stagingDir: File
        get() = File(context.externalCacheDir ?: musicDir, "sync_staging")

    suspend fun preparePlan(scope: SyncScope = SyncScope()): Result<SyncPlan> = withContext(Dispatchers.IO) {
        try {
            _state.value = _state.value.copy(error = null)
            checkPrerequisites()
            val manifest = api.getManifest().bodyOrThrow()
            val local = inspectLocalTracks()
            val plan = planner.build(local, manifest, scope)
            validatePaths(plan)
            checkStorage(plan.downloadBytes)
            Result.success(plan)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    suspend fun executeSync(
        expectedGeneration: Int,
        allowDeletion: Boolean,
        allowMassDeletion: Boolean,
        scope: SyncScope = SyncScope(),
        onProgress: suspend (Float, String?) -> Unit = { _, _ -> }
    ): Result<SyncResult> = withContext(Dispatchers.IO) {
        _state.value = SyncState(isSyncing = true)
        try {
            require(expectedGeneration >= 0) { "Не выбрано поколение коллекции" }
            checkPrerequisites()
            val manifest = api.getManifest().bodyOrThrow()
            val local = inspectLocalTracks()
            if (manifest.generation != expectedGeneration) {
                val freshPlan = planner.build(local, manifest, scope)
                require(freshPlan.deletes.isEmpty()) {
                    "Коллекция изменилась и появились новые удаления. Получите новый план"
                }
            }
            val plan = planner.build(local, manifest, scope)
            validatePaths(plan)
            require(plan.deletes.isEmpty() || allowDeletion) {
                "Подтвердите удаление файлов в сводке синхронизации"
            }
            require(!plan.isMassDeletion || allowMassDeletion) {
                "Удаляется более 20% библиотеки. Требуется отдельное подтверждение"
            }
            checkStorage(plan.downloadBytes)

            val operations = plan.downloads + plan.updates
            val total = operations.size + plan.renames.size + plan.deletes.size
            var completed = 0
            suspend fun progress(file: String?) {
                val value = if (total == 0) 1f else completed.toFloat() / total
                _state.value = _state.value.copy(progress = value, currentFile = file)
                onProgress(value, file)
            }

            operations.forEach { remote ->
                progress(remote.path)
                downloadTrack(remote, manifest.generation)
                completed++
                progress(remote.path)
            }

            plan.renames.forEach { operation ->
                progress(operation.remote.path)
                renameTrack(operation.local, operation.remote, manifest.generation)
                completed++
                progress(operation.remote.path)
            }

            coverRepository.syncCovers(plan.remoteTracks)

            val latestGeneration = api.getManifest().bodyOrThrow().generation
            if (latestGeneration != manifest.generation) {
                throw ApiException(409, errorMessage(409))
            }

            plan.deletes.forEach { track ->
                progress(track.path)
                val file = safeResolve(musicDir, track.path)
                playbackGuard.deleteWhenNotPlaying(file)
                deleteEmptyParents(file.parentFile)
                completed++
                progress(track.path)
            }
            plan.obsoletePaths.forEach { path ->
                val file = safeResolve(musicDir, path)
                playbackGuard.deleteWhenNotPlaying(file)
                deleteEmptyParents(file.parentFile)
            }

            val localAfter = dao.getAllTracks().associateBy { it.id }
            dao.replaceAll(manifest.tracks.map { remote ->
                remote.toTrack(manifest.generation, localAfter[remote.id])
            })
            coverRepository.prune(manifest.tracks.mapNotNull { it.coverId }.toSet())
            settings.recordSync(manifest.generation, System.currentTimeMillis())
            stagingDir.listFiles()?.filter { it.name.endsWith(".partial") && it.length() == 0L }
                ?.forEach { it.delete() }

            val result = SyncResult(
                downloaded = plan.downloads.size,
                updated = plan.updates.size,
                deleted = plan.deletes.size,
                renamed = plan.renames.size,
                totalTracks = plan.remoteTracks.size
            )
            _state.value = SyncState(progress = 1f, lastResult = result)
            Result.success(result)
        } catch (cancelled: CancellationException) {
            _state.value = SyncState(error = "Синхронизация остановлена")
            throw cancelled
        } catch (error: Exception) {
            _state.value = SyncState(error = error.message ?: "Ошибка синхронизации")
            Result.failure(error)
        }
    }

    private suspend fun checkPrerequisites() {
        require(!settings.accessToken.first().isNullOrBlank()) { "Войдите в учётную запись" }
        val capabilities = (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
            .activeNetwork
            ?.let { network ->
                (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
                    .getNetworkCapabilities(network)
            }
        require(capabilities != null) { "Нет подключения к сети" }
        if (settings.wifiOnly.first()) {
            require(capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                "Для синхронизации требуется Wi-Fi"
            }
        }
    }

    private suspend fun inspectLocalTracks(): List<Track> = dao.getAllTracks().map { track ->
        if (!track.isDownloaded) return@map track
        val file = safeResolve(musicDir, track.path)
        if (!file.isFile) {
            val missing = track.copy(isDownloaded = false, localPath = null)
            dao.upsert(missing)
            missing
        } else {
            val actualHash = computeSha256(file)
            track.copy(sha256 = actualHash, localPath = file.absolutePath)
        }
    }

    private fun validatePaths(plan: SyncPlan) {
        val destinations = plan.remoteTracks.map { safeResolve(musicDir, it.path).path }
        require(destinations.distinct().size == destinations.size) { "Манифест содержит повторяющиеся пути" }
        plan.deletes.forEach { safeResolve(musicDir, it.path) }
        plan.obsoletePaths.forEach { safeResolve(musicDir, it) }
    }

    private suspend fun checkStorage(requiredBytes: Long) {
        musicDir.mkdirs()
        val available = StatFs(musicDir.absolutePath).availableBytes
        require(requiredBytes <= available) { "Недостаточно свободного места" }
        val limitBytes = settingsStorageLimitBytes()
        val used = musicDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        require(limitBytes == Long.MAX_VALUE || used + requiredBytes <= limitBytes) {
            "Превышен лимит памяти, заданный в настройках"
        }
    }

    private suspend fun settingsStorageLimitBytes(): Long =
        settings.storageLimitGb.first().toLong() * 1024 * 1024 * 1024

    private suspend fun downloadTrack(remote: ManifestTrack, generation: Int) {
        musicDir.mkdirs()
        stagingDir.mkdirs()
        val target = safeResolve(musicDir, remote.path)
        target.parentFile?.mkdirs()
        val partial = File(stagingDir, "${remote.sha256}.partial")
        if (partial.length() > remote.size) partial.delete()
        if (partial.isFile && partial.length() == remote.size &&
            computeSha256(partial).equals(remote.sha256, ignoreCase = true)
        ) {
            commitDownload(partial, target, remote, generation)
            return
        }
        val offset = partial.length()
        val response = api.getMedia(
            trackId = remote.id,
            expectedHash = remote.sha256,
            range = if (offset > 0) "bytes=$offset-" else null
        )
        if (!response.isSuccessful) throw ApiException(response.code(), errorMessage(response.code()))
        val body = response.body() ?: throw IOException("Пустой ответ при скачивании ${remote.path}")
        val append = response.code() == 206 && offset > 0
        if (append) {
            val start = response.headers()["Content-Range"]
                ?.substringAfter("bytes ", "")
                ?.substringBefore('-')
                ?.toLongOrNull()
            if (start != offset) {
                body.close()
                partial.delete()
                throw IOException("Сервер вернул неверный диапазон для ${remote.path}")
            }
        }
        body.byteStream().use { input ->
            FileOutputStream(partial, append).use { output -> input.copyTo(output) }
        }
        val etag = response.headers()["ETag"]?.removePrefix("W/")?.trim('"')
        if (etag != null && etag != "sha256:${remote.sha256}") {
            partial.delete()
            throw IOException("ETag не совпадает для ${remote.path}")
        }
        if (partial.length() != remote.size) {
            if (partial.length() > remote.size) partial.delete()
            throw IOException("Неверный размер файла ${remote.path}")
        }
        if (!computeSha256(partial).equals(remote.sha256, ignoreCase = true)) {
            partial.delete()
            throw IOException("SHA-256 не совпадает для ${remote.path}")
        }
        commitDownload(partial, target, remote, generation)
    }

    private suspend fun commitDownload(
        partial: File,
        target: File,
        remote: ManifestTrack,
        generation: Int
    ) {
        try {
            Os.rename(partial.absolutePath, target.absolutePath)
        } catch (error: Exception) {
            throw IOException("Не удалось атомарно переместить ${remote.path}", error)
        }
        dao.upsert(remote.toTrack(generation).copy(isDownloaded = true, localPath = target.absolutePath))
    }

    private suspend fun renameTrack(local: Track, remote: ManifestTrack, generation: Int) {
        val oldFile = safeResolve(musicDir, local.path)
        val newFile = safeResolve(musicDir, remote.path)
        newFile.parentFile?.mkdirs()
        if (oldFile.isFile) {
            try {
                Os.rename(oldFile.absolutePath, newFile.absolutePath)
            } catch (error: Exception) {
                throw IOException("Не удалось переименовать ${local.path}", error)
            }
        } else if (!newFile.isFile || !computeSha256(newFile).equals(remote.sha256, ignoreCase = true)) {
            throw IOException("Локальный файл не найден: ${local.path}")
        }
        dao.delete(local.id)
        dao.upsert(remote.toTrack(generation).copy(isDownloaded = true, localPath = newFile.absolutePath))
        deleteEmptyParents(oldFile.parentFile)
    }

    private fun safeResolve(root: File, relativePath: String): File {
        require(relativePath.isNotBlank() && !File(relativePath).isAbsolute) { "Небезопасный путь" }
        val canonicalRoot = root.canonicalFile
        val result = File(canonicalRoot, relativePath).canonicalFile
        require(result.path.startsWith(canonicalRoot.path + File.separator)) { "Путь выходит за musicDir" }
        return result
    }

    private fun deleteEmptyParents(start: File?) {
        var directory = start
        val root = musicDir.canonicalFile
        while (directory != null && directory.canonicalFile != root && directory.isDirectory) {
            if (!directory.delete()) break
            directory = directory.parentFile
        }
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
}
