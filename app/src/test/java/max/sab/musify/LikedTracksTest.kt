package max.sab.musify

import max.sab.musify.data.db.toggleLikedId
import max.sab.musify.data.model.Track
import max.sab.musify.data.repository.selectLikedTracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LikedTracksTest {
    @Test
    fun addsAndRemovesTrackFromLikedPlaylist() {
        val liked = toggleLikedId(emptySet(), "track-1")
        assertEquals(setOf("track-1"), liked)
        assertEquals(emptySet<String>(), toggleLikedId(liked, "track-1"))
    }

    @Test
    fun keepsOtherLikedTracks() {
        val liked = toggleLikedId(setOf("track-1", "track-2"), "track-3")
        assertEquals(setOf("track-1", "track-2", "track-3"), liked)
        assertEquals(setOf("track-1", "track-3"), toggleLikedId(liked, "track-2"))
    }

    @Test
    fun selectsPlaylistTracksByPersistedIds() {
        val tracks = listOf(track("track-1"), track("track-2"), track("track-3"))
        val selected = selectLikedTracks(tracks, setOf("track-2", "track-3"))
        assertEquals(listOf("track-2", "track-3"), selected.map { it.id })
        assertTrue(selected.all { it.isLiked })
    }

    private fun track(id: String) = Track(
        id = id,
        path = "$id.flac",
        title = id,
        artist = "Artist",
        album = "Album",
        albumArtist = null,
        trackNumber = 1,
        discNumber = 1,
        durationMs = 1000,
        size = 100,
        sha256 = id,
        coverId = null,
        format = "flac"
    )
}
