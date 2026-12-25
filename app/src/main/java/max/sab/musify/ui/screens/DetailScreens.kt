package max.sab.musify.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import max.sab.musify.data.model.Album
import max.sab.musify.data.model.Artist
import max.sab.musify.data.model.Track
import max.sab.musify.ui.components.AlbumCard
import max.sab.musify.ui.components.CoverArt
import max.sab.musify.ui.components.EmptyState
import max.sab.musify.ui.components.TrackRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumScreen(
    album: Album,
    tracks: List<Track>,
    onBack: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onToggleLike: (Track) -> Unit,
    onSyncAlbum: () -> Unit
) {
    val ordered = tracks.sortedWith(compareBy(Track::discNumber, Track::trackNumber, Track::title))
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item { DetailTopBar(album.title, onBack) }
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CoverArt(album.coverId, Modifier.size(220.dp), album.localCoverPath)
                Text(album.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 20.dp))
                Text(
                    "${album.artist} · ${album.downloadedTrackCount} из ${album.trackCount} скачано",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
                Button(
                    onClick = { ordered.firstOrNull()?.let { onPlay(it, ordered) } },
                    enabled = ordered.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Text("Слушать альбом", modifier = Modifier.padding(start = 8.dp))
                }
                OutlinedButton(
                    onClick = onSyncAlbum,
                    enabled = ordered.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp)
                ) {
                    Text("Синхронизировать альбом")
                }
            }
        }
        items(ordered, key = { it.id }) { track ->
            TrackRow(track, onClick = { onPlay(track, ordered) }, onToggleLike = { onToggleLike(track) }, trackNumber = track.trackNumber)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtistScreen(
    artist: Artist,
    albums: List<Album>,
    tracks: List<Track>,
    onBack: () -> Unit,
    onAlbum: (Album) -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onToggleLike: (Track) -> Unit
) {
    val artistAlbums = albums.filter { it.artist == artist.name }
    val artistTracks = tracks.filter {
        (it.albumArtist?.takeIf(String::isNotBlank) ?: it.artist) == artist.name
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item { DetailTopBar(artist.name, onBack) }
        item {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(artist.name, style = MaterialTheme.typography.headlineLarge)
                Text(
                    "${artist.albumCount} альбомов · ${artist.trackCount} треков",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
                Button(
                    onClick = { artistTracks.firstOrNull()?.let { onPlay(it, artistTracks) } },
                    enabled = artistTracks.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Text("Слушать всё", modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
        item {
            Text("Дискография", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(20.dp))
        }
        items(artistAlbums.chunked(2)) { rowAlbums ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                rowAlbums.forEach { album ->
                    AlbumCard(album, onClick = { onAlbum(album) }, modifier = Modifier.weight(1f))
                }
                if (rowAlbums.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        item {
            Text("Все треки", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(20.dp))
        }
        items(artistTracks, key = { it.id }) { track ->
            TrackRow(track, onClick = { onPlay(track, artistTracks) }, onToggleLike = { onToggleLike(track) })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title, maxLines = 1) },
        windowInsets = WindowInsets(0, 0, 0, 0),
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад") }
        }
    )
}
