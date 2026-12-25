package max.sab.musify.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import max.sab.musify.data.model.Track
import max.sab.musify.ui.components.EmptyState
import max.sab.musify.ui.components.TrackRow
import max.sab.musify.ui.viewmodel.SearchViewModel

@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onPlay: (Track, List<Track>) -> Unit,
    onToggleLike: (Track) -> Unit
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            "Поиск",
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)
        )
        OutlinedTextField(
            value = query,
            onValueChange = viewModel::setQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            placeholder = { Text("Трек, исполнитель или альбом") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = if (query.isEmpty()) null else {
                { IconButton(onClick = { viewModel.setQuery("") }) { Icon(Icons.Rounded.Close, "Очистить") } }
            },
            singleLine = true
        )
        when {
            query.isBlank() -> EmptyState("Найдите свою музыку", "Поиск работает по всему каталогу NAS")
            results.isEmpty() -> EmptyState("Ничего не найдено", "Попробуйте изменить запрос")
            else -> LazyColumn(modifier = Modifier.padding(top = 10.dp)) {
                items(results, key = { it.id }) { track ->
                    TrackRow(track, onClick = { onPlay(track, results) }, onToggleLike = { onToggleLike(track) })
                }
            }
        }
    }
}
