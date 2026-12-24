package max.sab.musify

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import max.sab.musify.ui.screens.LoginScreen
import max.sab.musify.ui.screens.MainScreen
import max.sab.musify.ui.theme.MusifyTheme
import max.sab.musify.ui.viewmodel.AppViewModel
import max.sab.musify.ui.viewmodel.AuthViewModel
import max.sab.musify.ui.viewmodel.PlayerViewModel
import max.sab.musify.ui.viewmodel.SearchViewModel
import max.sab.musify.ui.viewmodel.SettingsViewModel
import max.sab.musify.ui.viewmodel.SyncViewModel

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            MusifyTheme {
                SystemPermissionsRequest()
                val appViewModel: AppViewModel = hiltViewModel()
                val loggedIn by appViewModel.isLoggedIn.collectAsStateWithLifecycle()
                when (loggedIn) {
                    null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    false -> LoginScreen(hiltViewModel<AuthViewModel>())
                    true -> MainScreen(
                        appViewModel = appViewModel,
                        playerViewModel = hiltViewModel<PlayerViewModel>(),
                        searchViewModel = hiltViewModel<SearchViewModel>(),
                        settingsViewModel = hiltViewModel<SettingsViewModel>(),
                        syncViewModel = hiltViewModel<SyncViewModel>()
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemPermissionsRequest() {
    val permissions = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= 37) {
            add(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }
    if (permissions.isEmpty()) return
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(permissions) { launcher.launch(permissions.toTypedArray()) }
}
