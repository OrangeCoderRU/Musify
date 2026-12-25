package max.sab.musify.ui.screens

import max.sab.musify.data.model.Artist
import java.util.Locale

internal fun artistSection(name: String): String {
    val first = name.firstOrNull { it.isLetterOrDigit() } ?: return "#"
    return if (first.isLetter()) first.titlecase(Locale.getDefault()) else "#"
}

internal fun artistSections(artists: List<Artist>): List<Pair<String, List<Artist>>> =
    artists.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { artist: Artist -> artist.name })
        .groupBy { artist -> artistSection(artist.name) }
        .toList()
        .sortedWith(compareBy<Pair<String, List<Artist>>> { it.first == "#" }.thenBy { it.first })
