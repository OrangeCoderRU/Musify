package max.sab.musify.data.repository

import max.sab.musify.data.model.ManifestTrack
import max.sab.musify.data.model.RenameOperation
import max.sab.musify.data.model.SyncManifest
import max.sab.musify.data.model.SyncPlan
import max.sab.musify.data.model.SyncScope
import max.sab.musify.data.model.Track
import javax.inject.Inject

class SyncPlanner @Inject constructor() {
    fun build(
        localTracks: List<Track>,
        manifest: SyncManifest,
        scope: SyncScope = SyncScope()
    ): SyncPlan {
        require(manifest.tracks.map { it.id }.distinct().size == manifest.tracks.size) {
            "Манифест содержит повторяющиеся идентификаторы"
        }
        val remoteTracks = manifest.tracks.filter(scope::matches)
        val scopedLocal = localTracks.filter(scope::matches)
        val downloaded = scopedLocal.filter { it.isDownloaded }
        val localById = scopedLocal.associateBy { it.id }
        val remoteIds = remoteTracks.mapTo(mutableSetOf()) { it.id }
        val matchedLocalIds = mutableSetOf<String>()
        val downloads = mutableListOf<ManifestTrack>()
        val updates = mutableListOf<ManifestTrack>()
        val renames = mutableListOf<RenameOperation>()
        val newTracks = mutableListOf<ManifestTrack>()

        remoteTracks.forEach { remote ->
            val local = localById[remote.id]
            when {
                local == null -> newTracks += remote
                !local.isDownloaded -> downloads += remote
                local.sha256 != remote.sha256 -> {
                    matchedLocalIds += local.id
                    updates += remote
                }
                local.path != remote.path -> {
                    matchedLocalIds += local.id
                    renames += RenameOperation(local, remote)
                }
                else -> matchedLocalIds += local.id
            }
        }

        val unmatchedByHash = downloaded
            .filter { it.id !in remoteIds && it.id !in matchedLocalIds }
            .groupBy { it.sha256 }
            .mapValues { (_, tracks) -> ArrayDeque(tracks) }
        newTracks.forEach { remote ->
            val old = unmatchedByHash[remote.sha256]?.removeFirstOrNull()
            if (old == null) downloads += remote else {
                matchedLocalIds += old.id
                renames += RenameOperation(old, remote)
            }
        }

        val deletes = downloaded.filter { it.id !in remoteIds && it.id !in matchedLocalIds }
        return SyncPlan(
            generation = manifest.generation,
            downloads = downloads,
            updates = updates,
            deletes = deletes,
            renames = renames,
            remoteTracks = remoteTracks,
            localTrackCount = downloaded.size,
            obsoletePaths = updates.mapNotNull { remote ->
                localById[remote.id]?.takeIf { it.isDownloaded && it.path != remote.path }?.path
            },
            scope = scope
        )
    }
}
