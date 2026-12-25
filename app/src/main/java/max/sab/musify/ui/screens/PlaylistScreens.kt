package max.sab.musify.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import max.sab.musify.data.model.Track
import max.sab.musify.ui.components.EmptyState
import max.sab.musify.ui.components.TrackRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LikedPlaylistScreen(
    tracks: List<Track>,
    onBack: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onToggleLike: (Track) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Мне нравится") },
            windowInsets = WindowInsets(0, 0, 0, 0),
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад") }
            }
        )
        if (tracks.isEmpty()) {
            EmptyState("Пока нет лайкнутых треков", "Отмечайте треки сердцем, и они появятся здесь")
        } else {
            LazyColumn(contentPadding = PaddingValues(bottom = 20.dp)) {
                item {
                    Text(
                        "${tracks.size} треков",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                    )
                }
                items(tracks, key = { it.id }) { track ->
                    TrackRow(track, onClick = { onPlay(track, tracks) }, onToggleLike = { onToggleLike(track) })
                }
            }
        }
    }
}
