package max.sab.musify.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import max.sab.musify.ui.components.CoverArt
import max.sab.musify.ui.components.EmptyState
import max.sab.musify.ui.components.formatDuration
import max.sab.musify.ui.theme.Green
import max.sab.musify.ui.theme.TextSecondary
import max.sab.musify.ui.viewmodel.PlayerUiState
import max.sab.musify.ui.viewmodel.formatBitrate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    state: PlayerUiState,
    onBack: () -> Unit,
    onToggle: () -> Unit,
    onToggleLike: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onPlayAt: (Int) -> Unit
) {
    var showQueue by rememberSaveable { mutableStateOf(false) }
    val track = state.currentTrack
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(if (showQueue) "Очередь" else "Сейчас играет") },
            windowInsets = WindowInsets(0, 0, 0, 0),
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад") }
            },
            actions = {
                IconButton(onClick = { showQueue = !showQueue }) { Icon(Icons.Rounded.QueueMusic, "Очередь") }
            }
        )
        if (track == null) {
            EmptyState("Ничего не играет", "Выберите трек в библиотеке")
        } else if (showQueue) {
            LazyColumn {
                itemsIndexed(state.queue, key = { _, item -> item.id }) { index, item ->
                    val current = item.id == track.id
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onPlayAt(index) }.padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CoverArt(item.coverId, Modifier.size(48.dp), item.localCoverPath)
                        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(item.title, color = if (current) Green else MaterialTheme.colorScheme.onSurface, maxLines = 1)
                            Text(item.artist, color = TextSecondary, maxLines = 1)
                        }
                        if (current) Icon(Icons.Rounded.PlayArrow, "Текущий трек", tint = Green)
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize().padding(bottom = 20.dp)) {
                CoverArt(
                    track.coverId,
                    Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 16.dp).aspectRatio(1f),
                    track.localCoverPath
                )
                Spacer(Modifier.weight(1f))
                Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            track.title,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onToggleLike) {
                            Icon(
                                if (track.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                if (track.isLiked) "Убрать из Мне нравится" else "Добавить в Мне нравится",
                                tint = if (track.isLiked) MaterialTheme.colorScheme.error else TextSecondary
                            )
                        }
                    }
                    Text(
                        "${track.artist} · ${track.album}",
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Text(
                        "Битрейт: ${state.bitrate?.let(::formatBitrate) ?: "неизвестен"} · ${track.format.uppercase()}",
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    var soughtPosition by remember(track.id) { mutableStateOf<Float?>(null) }
                    val sliderPosition = soughtPosition ?: state.positionMs.toFloat()
                    Slider(
                        value = sliderPosition.coerceIn(0f, state.durationMs.toFloat().coerceAtLeast(1f)),
                        onValueChange = { soughtPosition = it },
                        onValueChangeFinished = {
                            soughtPosition?.let { onSeek(it.toLong()) }
                            soughtPosition = null
                        },
                        valueRange = 0f..state.durationMs.toFloat().coerceAtLeast(1f),
                        modifier = Modifier.padding(top = 16.dp)
                    )
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(formatDuration(soughtPosition?.toLong() ?: state.positionMs), color = TextSecondary)
                        Spacer(Modifier.weight(1f))
                        Text(formatDuration(state.durationMs), color = TextSecondary)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onShuffle) {
                            Icon(Icons.Rounded.Shuffle, "Перемешать", tint = if (state.shuffle) Green else TextSecondary)
                        }
                        IconButton(onClick = onPrevious) {
                            Icon(Icons.Rounded.SkipPrevious, "Предыдущий", modifier = Modifier.size(38.dp))
                        }
                        FilledIconButton(
                            onClick = onToggle,
                            modifier = Modifier.size(68.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Green)
                        ) {
                            Icon(
                                if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                if (state.isPlaying) "Пауза" else "Воспроизвести",
                                modifier = Modifier.size(38.dp)
                            )
                        }
                        IconButton(onClick = onNext) {
                            Icon(Icons.Rounded.SkipNext, "Следующий", modifier = Modifier.size(38.dp))
                        }
                        IconButton(onClick = onRepeat) {
                            Icon(
                                if (state.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                                "Повтор",
                                tint = if (state.repeatMode == Player.REPEAT_MODE_OFF) TextSecondary else Green
                            )
                        }
                    }
                }
            }
        }
    }
}
