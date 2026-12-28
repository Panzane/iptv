package com.panzane.iptv.ui

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.panzane.iptv.app
import com.panzane.iptv.data.LibraryState
import kotlinx.coroutines.flow.merge

object Routes {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val SETTINGS_PAGE = "settings/{page}"
    const val SERIES = "series/{name}"
    const val MOVIE = "movie/{id}"
    const val REPLAY = "replay/{id}"
    const val PLAYER = "player/{id}?favorites={favorites}"
    fun settings(page: SettingsPage) = "settings/${page.name}"
    fun series(name: String) = "series/${Uri.encode(name)}"
    fun movie(id: Int) = "movie/$id"
    fun replay(channelId: Int) = "replay/$channelId"
    fun player(id: Int, fromFavorites: Boolean = false) = "player/$id?favorites=$fromFavorites"
}

/** Left to the home screen by the player: the address of the channel watched last. */
private const val LAST_CHANNEL = "lastChannel"
/** With it, its category when another one was chosen in the player. */
private const val LAST_CATEGORY = "lastCategory"

/** Asks who is watching when there are several profiles, then shows the app for that one. */
@Composable
fun AppRoot() {
    val profiles = LocalContext.current.app.profiles
    val current by profiles.current.collectAsState()
    var choosing by rememberSaveable { mutableStateOf(profiles.all.value.size > 1) }
    var chosen by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        if (choosing) ProfilesScreen(onChosen = { choosing = false; chosen = true }, onCancel = if (chosen) ({ choosing = false }) else null)
        // Nothing on the screens may remain from another profile
        else key(current.id) { AppScreens(onChooseProfile = { choosing = true; chosen = true }) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppScreens(onChooseProfile: () -> Unit) {
    val context = LocalContext.current
    val repo = context.app.repository
    val hub = context.app.castHub
    val state by repo.state.collectAsState()
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        merge(repo.messages, hub.errors).collect { snackbar.showSnackbar(it) }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        // Not while a film or a channel is open: see updateIfDue
        if (nav.currentDestination?.route == Routes.HOME) repo.applyUpdate()
        repo.updateIfDue()
    }

    val bringIntoView = if (isWideScreen()) MarginAroundFocus else LocalBringIntoViewSpec.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides bringIntoView) {
        Box(Modifier.fillMaxSize()) {
            NavHost(nav, startDestination = Routes.HOME) {
                composable(Routes.HOME) { home ->
                    val showSetup = state is LibraryState.NoPlaylist || state is LibraryState.Error ||
                        (state is LibraryState.Loading && !repo.hasCachedPlaylist)
                    when {
                        showSetup -> SetupScreen(onDone = {})
                        else -> HomeScreen(
                            onOpenChannel = { e, fromFavorites -> nav.navigate(Routes.player(e.id, fromFavorites)) },
                            takeLastChannel = { home.savedStateHandle.remove<String>(LAST_CHANNEL) },
                            takeLastCategory = { home.savedStateHandle.remove<String>(LAST_CATEGORY) },
                            onOpenMovie = { nav.navigate(Routes.movie(it.id)) },
                            onOpenSeries = { nav.navigate(Routes.series(it.name)) },
                            onOpenReplay = { nav.navigate(Routes.replay(it.id)) },
                            onChooseProfile = onChooseProfile,
                            onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                            onOpenRemote = { url ->
                                context.app.entryByUrl(url)?.let { nav.navigate(Routes.player(it.id)) }
                            },
                        )
                    }
                    UpdateDialog()
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(onOpen = { nav.navigate(Routes.settings(it)) }, onBack = { nav.popBackStack() })
                }
                composable(Routes.SETTINGS_PAGE) { back ->
                    SettingsPageScreen(
                        SettingsPage.valueOf(back.arguments?.getString("page")!!),
                        onBack = { nav.popBackStack() },
                        onPlaylistLoaded = { nav.popBackStack(Routes.HOME, inclusive = false) },
                    )
                }
                composable(
                    Routes.SERIES,
                    arguments = listOf(navArgument("name") { type = NavType.StringType }),
                ) { back ->
                    SeriesScreen(
                        name = back.arguments?.getString("name").orEmpty(),
                        onBack = { nav.popBackStack() },
                        onPlay = { nav.navigate(Routes.player(it.id)) },
                        onOpenSeries = { nav.navigate(Routes.series(it.name)) },
                    )
                }
                composable(
                    Routes.MOVIE,
                    arguments = listOf(navArgument("id") { type = NavType.IntType }),
                ) { back ->
                    MovieScreen(
                        entryId = back.arguments?.getInt("id") ?: 0,
                        onBack = { nav.popBackStack() },
                        onPlay = { nav.navigate(Routes.player(it.id)) },
                        onOpenMovie = { nav.navigate(Routes.movie(it.id)) },
                    )
                }
                composable(
                    Routes.REPLAY,
                    arguments = listOf(navArgument("id") { type = NavType.IntType }),
                ) { back ->
                    ReplayScreen(
                        channelId = back.arguments?.getInt("id") ?: 0,
                        onBack = { nav.popBackStack() },
                        onPlay = { nav.navigate(Routes.player(it.id)) },
                    )
                }
                composable(
                    Routes.PLAYER,
                    arguments = listOf(
                        navArgument("id") { type = NavType.IntType },
                        navArgument("favorites") { type = NavType.BoolType; defaultValue = false },
                    ),
                ) { back ->
                    PlayerScreen(
                        entryId = back.arguments?.getInt("id") ?: 0,
                        fromFavorites = back.arguments?.getBoolean("favorites") ?: false,
                        onChannel = { channel, category ->
                            nav.previousBackStackEntry?.takeIf { it.destination.route == Routes.HOME }
                                ?.savedStateHandle?.let {
                                    it[LAST_CHANNEL] = channel.url
                                    it[LAST_CATEGORY] = category
                                }
                        },
                        onBack = { nav.popBackStack() },
                    )
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 80.dp))
        }
    }
}
