package max.sab.musify.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import max.sab.musify.data.model.Album
import max.sab.musify.data.model.AlbumKey
import max.sab.musify.data.model.SyncPlan
import max.sab.musify.data.model.Track
import max.sab.musify.ui.components.formatBytes
import max.sab.musify.ui.components.formatDate
import max.sab.musify.ui.viewmodel.SyncViewModel
import max.sab.musify.sync.SyncWorker

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(
    viewModel: SyncViewModel,
    tracks: List<Track>,
    albums: List<Album>,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val plan by viewModel.plan.collectAsStateWithLifecycle()
    val scope by viewModel.scope.collectAsStateWithLifecycle()
    val preparing by viewModel.isPreparing.collectAsStateWithLifecycle()
    val prepareError by viewModel.error.collectAsStateWithLifecycle()
    val lastSync by viewModel.lastSyncTime.collectAsStateWithLifecycle()
    val workInfos by viewModel.workInfo.observeAsState(emptyList())
    val activeWork = workInfos.firstOrNull {
        it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED
    }
    val running = state.isSyncing || activeWork != null
    val workProgress = activeWork?.progress?.getFloat(SyncWorker.PROGRESS, 0f)
    val progress = if (state.isSyncing) state.progress else workProgress ?: state.progress
    val currentFile = state.currentFile ?: activeWork?.progress?.getString(SyncWorker.CURRENT_FILE)
    val directories = remember(tracks) { directoryChoices(tracks) }
    val context = LocalContext.current

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Синхронизация") },
            windowInsets = WindowInsets(0, 0, 0, 0),
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Назад") }
            }
        )
        LazyColumn(modifier = Modifier.weight(1f)) {
            item {
                Card(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            if (scope.fullCollection) "Зеркало всей коллекции" else "Выборочная синхронизация",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            if (scope.fullCollection) {
                                "Новые файлы будут скачаны, изменённые — заменены, отсутствующие на сервере — удалены после подтверждения."
                            } else {
                                "Изменения и удаления затрагивают только выбранные альбомы и директории. Остальная музыка на устройстве не затрагивается."
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                        Text(
                            "Последний успешный запуск: ${formatDate(lastSync)}",
                            modifier = Modifier.padding(top = 16.dp)
                        )
                        if (running) {
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().padding(top = 20.dp)
                            )
                            Text(
                                currentFile ?: "Подготовка синхронизации…",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                modifier = Modifier.padding(top = 10.dp)
                            )
                        }
                        Button(
                            onClick = viewModel::prepare,
                            enabled = !running && !preparing && (scope.fullCollection || scope.hasSelection),
                            modifier = Modifier.fillMaxWidth().padding(top = 20.dp)
                        ) {
                            if (preparing) CircularProgressIndicator()
                            else {
                                Icon(Icons.Rounded.Sync, null)
                                Text("Получить план синхронизации", modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            }
            item {
                TabRow(selectedTabIndex = if (scope.fullCollection) 0 else 1) {
                    Tab(
                        selected = scope.fullCollection,
                        onClick = { viewModel.setFullCollection(true) },
                        text = { Text("Вся коллекция") }
                    )
                    Tab(
                        selected = !scope.fullCollection,
                        onClick = { viewModel.setFullCollection(false) },
                        text = { Text("Выборочно") }
                    )
                }
            }
            if (!scope.fullCollection) {
                item { ScopeHeader("Альбомы", scope.albums.size) }
                items(albums, key = { it.id }) { album ->
                    val key = AlbumKey(album.artist, album.title)
                    ScopeCheckRow(
                        title = album.title,
                        subtitle = "${album.artist} · ${album.trackCount} треков",
                        checked = key in scope.albums,
                        onClick = { viewModel.toggleAlbum(key) }
                    )
                }
                item { ScopeHeader("Директории", scope.directories.size) }
                items(directories, key = { it.path }) { directory ->
                    ScopeCheckRow(
                        title = directory.path,
                        subtitle = "${directory.trackCount} треков",
                        checked = directory.path in scope.directories,
                        onClick = { viewModel.toggleDirectory(directory.path) }
                    )
                }
            }
            state.lastResult?.let { result ->
                item {
                    Card(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
                        Row(modifier = Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.padding(start = 12.dp)) {
                                Text("Синхронизация завершена", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Скачано: ${result.downloaded} · Обновлено: ${result.updated} · Удалено: ${result.deleted} · Переименовано: ${result.renamed}",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
            (state.error ?: prepareError)?.let { error ->
                item {
                    Text(
                        error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
                    )
                }
            }
            item {
                Text(
                    "Перед записью каждый файл проверяется по размеру и SHA-256. Играющий локальный файл не удаляется до переключения трека.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(20.dp)
                )
            }
        }
    }

    plan?.let {
        SyncPlanDialog(
            plan = it,
            onDismiss = viewModel::dismissPlan,
            onConfirm = { viewModel.confirm(context) }
        )
    }
}

private data class DirectoryChoice(val path: String, val trackCount: Int)

private fun directoryChoices(tracks: List<Track>): List<DirectoryChoice> = tracks
    .flatMap { track ->
        val parts = track.path.split('/').dropLast(1)
        parts.indices.map { index -> parts.take(index + 1).joinToString("/") }
    }
    .groupingBy { it }
    .eachCount()
    .map { DirectoryChoice(it.key, it.value) }
    .sortedBy { it.path }

@Composable
private fun ScopeHeader(title: String, selected: Int) {
    Text(
        "$title · выбрано: $selected",
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
    )
}

@Composable
private fun ScopeCheckRow(title: String, subtitle: String, checked: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Checkbox(checked = checked, onCheckedChange = { onClick() })
    }
}

@Composable
private fun SyncPlanDialog(plan: SyncPlan, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var confirmMassDeletion by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (confirmMassDeletion) {
        AlertDialog(
            onDismissRequest = { confirmMassDeletion = false },
            title = { Text("Подтвердите массовое удаление") },
            text = { Text("Будет удалено ${plan.deletes.size} файлов — более 20% выбранной локальной области. Файлы на NAS не изменятся.") },
            confirmButton = { TextButton(onClick = onConfirm) { Text("Удалить и синхронизировать") } },
            dismissButton = { TextButton(onClick = { confirmMassDeletion = false }) { Text("Назад") } }
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("План синхронизации") },
        text = {
            Column {
                if (!plan.scope.fullCollection) {
                    Text(
                        "Выбрано: ${plan.scope.albums.size} альбомов, ${plan.scope.directories.size} директорий",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text("Скачать: ${plan.downloads.size} файлов")
                Text("Объём загрузки: ${formatBytes(plan.downloadBytes)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Обновить: ${plan.updates.size} файлов", modifier = Modifier.padding(top = 8.dp))
                Text("Удалить: ${plan.deletes.size} файлов")
                Text("Переименовать: ${plan.renames.size} файлов")
                if (plan.isMassDeletion) {
                    Text(
                        "Внимание: будет удалено более 20% выбранной области.",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
                if (!plan.hasChanges) Text("Выбранная область уже синхронизирована.", modifier = Modifier.padding(top = 12.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = { if (plan.isMassDeletion) confirmMassDeletion = true else onConfirm() }) {
                Text("Синхронизировать")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}
