package max.sab.musify

import max.sab.musify.data.model.AlbumKey
import max.sab.musify.data.model.ManifestTrack
import max.sab.musify.data.model.SyncManifest
import max.sab.musify.data.model.SyncScope
import max.sab.musify.data.model.Track
import max.sab.musify.data.repository.SyncPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPlannerTest {
    private val planner = SyncPlanner()

    @Test
    fun unchangedTrackDoesNotProduceOperations() {
        val plan = planner.build(listOf(local()), manifest(listOf(remote())))
        assertFalse(plan.hasChanges)
    }

    @Test
    fun missingAndChangedTracksAreDownloadedAndUpdated() {
        val changed = remote(id = "1", sha256 = "new")
        val added = remote(id = "2", sha256 = "two")
        val plan = planner.build(
            listOf(local(id = "1", sha256 = "old"), local(id = "3", sha256 = "three")),
            manifest(listOf(changed, added))
        )
        assertEquals(listOf("1"), plan.updates.map { it.id })
        assertEquals(listOf("2"), plan.downloads.map { it.id })
        assertEquals(listOf("3"), plan.deletes.map { it.id })
    }

    @Test
    fun changedPathWithSameHashUsesRename() {
        val plan = planner.build(
            listOf(local(path = "old.flac")),
            manifest(listOf(remote(path = "new.flac")))
        )
        assertEquals(1, plan.renames.size)
        assertTrue(plan.downloads.isEmpty())
        assertTrue(plan.deletes.isEmpty())
    }

    @Test
    fun changedIdAndPathWithSameHashUsesRename() {
        val plan = planner.build(
            listOf(local(id = "old", path = "old.flac")),
            manifest(listOf(remote(id = "new", path = "new.flac")))
        )
        assertEquals("old", plan.renames.single().local.id)
        assertEquals("new", plan.renames.single().remote.id)
        assertTrue(plan.downloads.isEmpty())
        assertTrue(plan.deletes.isEmpty())
    }

    @Test
    fun changedPathAndHashDownloadsReplacementAndRemovesOldPath() {
        val plan = planner.build(
            listOf(local(path = "old.flac", sha256 = "old")),
            manifest(listOf(remote(path = "new.flac", sha256 = "new")))
        )
        assertEquals(1, plan.updates.size)
        assertEquals(listOf("old.flac"), plan.obsoletePaths)
    }

    @Test
    fun deletingMoreThanTwentyPercentRequiresAdditionalConfirmation() {
        val localTracks = (1..5).map { local(id = "$it", sha256 = "$it") }
        val plan = planner.build(localTracks, manifest((1..3).map { remote(id = "$it", sha256 = "$it") }))
        assertTrue(plan.isMassDeletion)
        val safePlan = planner.build(localTracks, manifest((1..5).map { remote(id = "$it", sha256 = "$it") }))
        assertFalse(safePlan.isMassDeletion)
    }

    @Test
    fun selectedAlbumDoesNotTouchOtherAlbums() {
        val scope = SyncScope(
            fullCollection = false,
            albums = setOf(AlbumKey("Artist", "Selected"))
        )
        val plan = planner.build(
            listOf(
                local(id = "local", album = "Selected"),
                local(id = "outside", artist = "Other", album = "Other album", sha256 = "outside")
            ),
            manifest(
                listOf(
                    remote(id = "local", album = "Selected"),
                    remote(id = "new", album = "Selected", sha256 = "new"),
                    remote(id = "remoteOutside", artist = "Other", album = "Other album", sha256 = "other")
                )
            ),
            scope
        )
        assertEquals(listOf("new"), plan.downloads.map { it.id })
        assertTrue(plan.deletes.isEmpty())
        assertEquals(2, plan.remoteTracks.size)
    }

    @Test
    fun selectiveDeletionIsLimitedToSelectedAlbum() {
        val scope = SyncScope(false, albums = setOf(AlbumKey("Artist", "Selected")))
        val plan = planner.build(
            listOf(
                local(id = "selected", album = "Selected"),
                local(id = "outside", artist = "Other", album = "Other album")
            ),
            manifest(emptyList()),
            scope
        )
        assertEquals(listOf("selected"), plan.deletes.map { it.id })
    }

    @Test
    fun directoryScopeRespectsPathBoundary() {
        val scope = SyncScope(false, directories = setOf("Music"))
        val plan = planner.build(
            emptyList(),
            manifest(
                listOf(
                    remote(id = "inside", path = "Music/Album/track.flac"),
                    remote(id = "outside", path = "Music2/Album/track.flac")
                )
            ),
            scope
        )
        assertEquals(listOf("inside"), plan.downloads.map { it.id })
    }

    private fun manifest(tracks: List<ManifestTrack>) = SyncManifest(1, "now", tracks, "manifest")

    private fun remote(
        id: String = "1",
        path: String = "artist/album/track.flac",
        sha256: String = "hash",
        artist: String = "Artist",
        album: String = "Album"
    ) = ManifestTrack(id, path, 100, "now", sha256, "Title", artist, album, artist, 1, 1, 1000, null, "flac")

    private fun local(
        id: String = "1",
        path: String = "artist/album/track.flac",
        sha256: String = "hash",
        artist: String = "Artist",
        album: String = "Album"
    ) = Track(id, path, "Title", artist, album, artist, 1, 1, 1000, 100, sha256, null, "flac", true, path, 0)
}
