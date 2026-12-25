package max.sab.musify

import max.sab.musify.data.model.Artist
import max.sab.musify.ui.screens.artistSection
import max.sab.musify.ui.screens.artistSections
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtistSectionsTest {
    @Test
    fun findsFirstLetterAndUsesNumberSectionForOtherNames() {
        assertEquals("L", artistSection("[LINKIN PARK]"))
        assertEquals("А", artistSection("  Ария"))
        assertEquals("#", artistSection("4 Non Blondes"))
        assertEquals("#", artistSection("!!!"))
        assertEquals("#", artistSection(""))
    }

    @Test
    fun groupsAndSortsArtistsBySection() {
        val artists = listOf(
            Artist("Linkin Park", 1, 1),
            Artist("Ария", 1, 1),
            Artist("4 Non Blondes", 1, 1),
            Artist("abba", 1, 1)
        )
        val sections = artistSections(artists)
        assertEquals(listOf("A", "L", "А", "#"), sections.map { it.first })
        assertEquals("abba", sections[0].second.single().name)
        assertEquals("4 Non Blondes", sections[3].second.single().name)
    }
}
