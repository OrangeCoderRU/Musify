package max.sab.musify.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import max.sab.musify.data.model.Album
import max.sab.musify.data.model.Artist
import max.sab.musify.data.model.Track
import max.sab.musify.ui.components.AlbumCard
import max.sab.musify.ui.components.EmptyState
import max.sab.musify.ui.components.TrackRow

@Composable
fun LibraryScreen(
    tracks: List<Track>,
    likedTracks: List<Track>,
    albums: List<Album>,
    artists: List<Artist>,
    onPlay: (Track, List<Track>) -> Unit,
    onToggleLike: (Track) -> Unit,
    onLikedPlaylist: () -> Unit,
    onAlbum: (Album) -> Unit,
    onArtist: (Artist) -> Unit
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Исполнители", "Альбомы", "Треки", "Плейлисты")
    androidx.compose.foundation.layout.Column {
        Text(
            "Библиотека",
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)
        )
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 16.dp) {
            tabs.forEachIndexed { index, title ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
            }
        }
        when (tab) {
            0 -> ArtistList(artists, onArtist)
            1 -> AlbumGrid(albums, onAlbum)
            2 -> TrackList(tracks, onPlay, onToggleLike)
            else -> PlaylistOverview(likedTracks, onLikedPlaylist)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArtistList(artists: List<Artist>, onArtist: (Artist) -> Unit) {
    if (artists.isEmpty()) return EmptyState("Исполнители не найдены", "Синхронизируйте каталог с NAS")
    LazyColumn {
        artistSections(artists).forEach { (section, sectionArtists) ->
            stickyHeader {
                Text(
                    section,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
            items(sectionArtists, key = { it.name }) { artist ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onArtist(artist) }.padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Person, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                    androidx.compose.foundation.layout.Column(modifier = Modifier.padding(start = 16.dp)) {
                        Text(artist.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${artist.albumCount} альбомов · ${artist.trackCount} треков",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumGrid(albums: List<Album>, onAlbum: (Album) -> Unit) {
    if (albums.isEmpty()) return EmptyState("Альбомы не найдены", "Синхронизируйте каталог с NAS")
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(20.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        items(albums, key = { it.id }) { album -> AlbumCard(album, onClick = { onAlbum(album) }) }
    }
}

@Composable
private fun TrackList(tracks: List<Track>, onPlay: (Track, List<Track>) -> Unit, onToggleLike: (Track) -> Unit) {
    if (tracks.isEmpty()) return EmptyState("Треки не найдены", "Синхронизируйте каталог с NAS")
    LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
        items(tracks, key = { it.id }) { track ->
            TrackRow(track, onClick = { onPlay(track, tracks) }, onToggleLike = { onToggleLike(track) })
        }
    }
}

@Composable
private fun PlaylistOverview(likedTracks: List<Track>, onLikedPlaylist: () -> Unit) {
    androidx.compose.foundation.layout.Column {
        Card(
            onClick = onLikedPlaylist,
            modifier = Modifier.fillMaxWidth().padding(20.dp)
        ) {
            Row(
                modifier = Modifier.padding(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(36.dp)
                )
                androidx.compose.foundation.layout.Column(modifier = Modifier.padding(start = 16.dp).weight(1f)) {
                    Text("Мне нравится", style = MaterialTheme.typography.titleLarge)
                    Text("${likedTracks.size} треков", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Rounded.ChevronRight, contentDescription = "Открыть плейлист")
            }
        }
        Text(
            "Создание собственных плейлистов появится в версии 2.0",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
    }
}
