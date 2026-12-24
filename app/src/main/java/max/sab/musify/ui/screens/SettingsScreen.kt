package max.sab.musify.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import max.sab.musify.ui.components.formatDate
import max.sab.musify.ui.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onSync: () -> Unit, onLogout: () -> Unit) {
    val serverUrl by viewModel.serverUrl.collectAsStateWithLifecycle()
    val wifiOnly by viewModel.wifiOnly.collectAsStateWithLifecycle()
    val storageLimit by viewModel.storageLimitGb.collectAsStateWithLifecycle()
    val lastSync by viewModel.lastSyncTime.collectAsStateWithLifecycle()
    var confirmLogout by remember { mutableStateOf(false) }

    Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text(
            "Настройки",
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp)
        )
        Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text("Сервер NAS", style = MaterialTheme.typography.titleLarge)
                Text(serverUrl, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                Text(
                    "Последняя синхронизация: ${formatDate(lastSync)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Button(onClick = onSync, modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    androidx.compose.material3.Icon(Icons.Rounded.Sync, null)
                    Text("Синхронизировать", modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
        Card(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text("Загрузка и хранение", style = MaterialTheme.typography.titleLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Только по Wi-Fi")
                        Text(
                            "Не использовать мобильную сеть",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = wifiOnly, onCheckedChange = { viewModel.setWifiOnly(it) })
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 18.dp))
                Text("Лимит памяти: $storageLimit ГБ")
                Slider(
                    value = storageLimit.toFloat(),
                    onValueChange = { viewModel.setStorageLimit(it.toInt().coerceAtLeast(1)) },
                    valueRange = 1f..128f,
                    steps = 126
                )
                Text(
                    "Музыка хранится в папке приложения. При удалении Musify Android может удалить скачанные файлы.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        OutlinedButton(
            onClick = { confirmLogout = true },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
        ) {
            androidx.compose.material3.Icon(Icons.Rounded.Logout, null)
            Text("Выйти из аккаунта", modifier = Modifier.padding(start = 8.dp))
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("Выйти из Musify?") },
            text = { Text("Скачанная музыка останется на устройстве. Для входа снова понадобится пароль.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmLogout = false
                    onLogout()
                }) { Text("Выйти") }
            },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Отмена") } }
        )
    }
}
