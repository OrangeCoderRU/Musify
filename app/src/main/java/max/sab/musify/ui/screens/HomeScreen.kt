package max.sab.musify.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import max.sab.musify.data.model.Track
import max.sab.musify.ui.components.EmptyState
import max.sab.musify.ui.components.SectionTitle
import max.sab.musify.ui.components.TrackRow

@Composable
fun HomeScreen(
    tracks: List<Track>,
    recentTracks: List<Track>,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onSync: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onToggleLike: (Track) -> Unit
) {
    val downloaded = tracks.filter { it.isDownloaded }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Musify", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onRefresh, enabled = !isRefreshing) {
                    if (isRefreshing) CircularProgressIndicator(modifier = Modifier.height(22.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, "Обновить каталог")
                }
            }
        }
        item {
            Button(onClick = onSync, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                Icon(Icons.Rounded.Sync, null)
                Text("Синхронизировать", modifier = Modifier.padding(start = 8.dp))
            }
        }
        item { SectionTitle("Быстрые плейлисты") }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                QuickPlaylist("Скачанные", downloaded.size, Icons.Rounded.CloudDownload, Modifier.weight(1f)) {
                    downloaded.firstOrNull()?.let { onPlay(it, downloaded) }
                }
                QuickPlaylist("Недавние", recentTracks.size, Icons.Rounded.History, Modifier.weight(1f)) {
                    recentTracks.firstOrNull()?.let { onPlay(it, recentTracks) }
                }
            }
        }
        if (recentTracks.isNotEmpty()) {
            item { SectionTitle("Продолжить прослушивание") }
            items(recentTracks.take(5), key = { "recent_${it.id}" }) { track ->
                TrackRow(track, onClick = { onPlay(track, recentTracks) }, onToggleLike = { onToggleLike(track) })
            }
        }
        item { SectionTitle("Недавно добавленное") }
        if (tracks.isEmpty()) {
            item {
                EmptyState(
                    "Каталог пока пуст",
                    "Обновите каталог или выполните синхронизацию с NAS"
                )
            }
        } else {
            items(tracks.sortedByDescending { it.generation }.take(10), key = { it.id }) { track ->
                TrackRow(track, onClick = { onPlay(track, tracks) }, onToggleLike = { onToggleLike(track) })
            }
        }
    }
}

@Composable
private fun QuickPlaylist(
    title: String,
    count: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Card(onClick = onClick, modifier = modifier, enabled = count > 0) {
        Column(modifier = Modifier.padding(16.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 18.dp))
            Text("$count треков", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
