package max.sab.musify.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import max.sab.musify.ui.components.MiniPlayer
import max.sab.musify.ui.viewmodel.AppViewModel
import max.sab.musify.ui.viewmodel.PlayerViewModel
import max.sab.musify.ui.viewmodel.SearchViewModel
import max.sab.musify.ui.viewmodel.SettingsViewModel
import max.sab.musify.ui.viewmodel.SyncViewModel

private data class BottomDestination(val route: String, val label: String, val icon: ImageVector)

private val bottomDestinations = listOf(
    BottomDestination("home", "Главная", Icons.Rounded.Home),
    BottomDestination("library", "Библиотека", Icons.Rounded.Folder),
    BottomDestination("search", "Поиск", Icons.Rounded.Search),
    BottomDestination("settings", "Настройки", Icons.Rounded.Settings)
)

@Composable
fun MainScreen(
    appViewModel: AppViewModel,
    playerViewModel: PlayerViewModel,
    searchViewModel: SearchViewModel,
    settingsViewModel: SettingsViewModel,
    syncViewModel: SyncViewModel
) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val tracks by appViewModel.tracks.collectAsStateWithLifecycle()
    val likedTracks by appViewModel.likedTracks.collectAsStateWithLifecycle()
    val albums by appViewModel.albums.collectAsStateWithLifecycle()
    val artists by appViewModel.artists.collectAsStateWithLifecycle()
    val recent by appViewModel.recentTracks.collectAsStateWithLifecycle()
    val refreshing by appViewModel.isRefreshing.collectAsStateWithLifecycle()
    val playerState by playerViewModel.state.collectAsStateWithLifecycle()
    val catalogError by appViewModel.catalogError.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(catalogError) {
        catalogError?.let {
            snackbar.showSnackbar(it)
            appViewModel.dismissError()
        }
    }
    LaunchedEffect(playerState.error) {
        playerState.error?.let {
            snackbar.showSnackbar(it)
            playerViewModel.dismissError()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (route != "player") {
                androidx.compose.foundation.layout.Column {
                    MiniPlayer(
                        state = playerState,
                        onOpen = { navController.navigate("player") { launchSingleTop = true } },
                        onToggle = playerViewModel::togglePlayPause
                    )
                    NavigationBar {
                        bottomDestinations.forEach { destination ->
                            NavigationBarItem(
                                selected = route == destination.route,
                                onClick = {
                                    navController.navigate(destination.route) {
                                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(destination.icon, null) },
                                label = { Text(destination.label) }
                            )
                        }
                    }
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = "home",
            modifier = Modifier.padding(padding)
        ) {
            composable("home") {
                HomeScreen(
                    tracks = tracks,
                    recentTracks = recent,
                    isRefreshing = refreshing,
                    onRefresh = appViewModel::refreshCatalog,
                    onSync = { navController.navigate("sync") },
                    onPlay = playerViewModel::play,
                    onToggleLike = { appViewModel.toggleLikedTrack(it.id) }
                )
            }
            composable("library") {
                LibraryScreen(
                    tracks = tracks,
                    likedTracks = likedTracks,
                    albums = albums,
                    artists = artists,
                    onPlay = playerViewModel::play,
                    onToggleLike = { appViewModel.toggleLikedTrack(it.id) },
                    onLikedPlaylist = { navController.navigate("playlist/liked") },
                    onAlbum = { album ->
                        navController.navigate("album/${Uri.encode(album.artist)}/${Uri.encode(album.title)}")
                    },
                    onArtist = { artist -> navController.navigate("artist/${Uri.encode(artist.name)}") }
                )
            }
            composable("playlist/liked") {
                LikedPlaylistScreen(
                    tracks = likedTracks,
                    onBack = navController::popBackStack,
                    onPlay = playerViewModel::play,
                    onToggleLike = { appViewModel.toggleLikedTrack(it.id) }
                )
            }
            composable("search") {
                SearchScreen(searchViewModel, playerViewModel::play, { appViewModel.toggleLikedTrack(it.id) })
            }
            composable("settings") {
                SettingsScreen(
                    viewModel = settingsViewModel,
                    onSync = { navController.navigate("sync") },
                    onLogout = {
                        playerViewModel.stop()
                        settingsViewModel.logout()
                    }
                )
            }
            composable("sync") {
                SyncScreen(
                    viewModel = syncViewModel,
                    tracks = tracks,
                    albums = albums,
                    onBack = navController::popBackStack
                )
            }
            composable("player") {
                PlayerScreen(
                    state = playerState,
                    onBack = navController::popBackStack,
                    onToggle = playerViewModel::togglePlayPause,
                    onToggleLike = playerViewModel::toggleLikedTrack,
                    onNext = playerViewModel::next,
                    onPrevious = playerViewModel::previous,
                    onSeek = playerViewModel::seekTo,
                    onShuffle = playerViewModel::toggleShuffle,
                    onRepeat = playerViewModel::toggleRepeat,
                    onPlayAt = playerViewModel::playAt
                )
            }
            composable("album/{artist}/{title}") { entry ->
                val artist = entry.arguments?.getString("artist").orEmpty()
                val title = entry.arguments?.getString("title").orEmpty()
                val album = albums.firstOrNull { it.artist == artist && it.title == title }
                if (album != null) {
                    AlbumScreen(
                        album = album,
                        tracks = tracks.filter {
                            (it.albumArtist?.takeIf(String::isNotBlank) ?: it.artist) == artist && it.album == title
                        },
                        onBack = navController::popBackStack,
                        onPlay = playerViewModel::play,
                        onToggleLike = { appViewModel.toggleLikedTrack(it.id) },
                        onSyncAlbum = {
                            syncViewModel.prepareAlbum(artist, title)
                            navController.navigate("sync")
                        }
                    )
                }
            }
            composable("artist/{name}") { entry ->
                val name = entry.arguments?.getString("name").orEmpty()
                val artist = artists.firstOrNull { it.name == name }
                if (artist != null) {
                    ArtistScreen(
                        artist = artist,
                        albums = albums,
                        tracks = tracks,
                        onBack = navController::popBackStack,
                        onAlbum = { album ->
                            navController.navigate("album/${Uri.encode(album.artist)}/${Uri.encode(album.title)}")
                        },
                        onPlay = playerViewModel::play,
                        onToggleLike = { appViewModel.toggleLikedTrack(it.id) }
                    )
                }
            }
        }
    }
}
