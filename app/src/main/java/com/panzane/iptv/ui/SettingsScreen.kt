package com.panzane.iptv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Theaters
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.panzane.iptv.BuildConfig
import com.panzane.iptv.app
import com.panzane.iptv.data.Library
import com.panzane.iptv.data.LibraryState

enum class SettingsPage(val title: String, val icon: ImageVector) {
    PLAYLIST("Playlist", Icons.AutoMirrored.Filled.PlaylistPlay),
    SYNC("Synchronisation des appareils", Icons.Default.Sync),
    FAVORITES("Export et import des favoris", Icons.Default.Star),
    TITLES("Notes et descriptions", Icons.Default.Theaters),
    UPDATES("Mises à jour", Icons.Default.SystemUpdate),
}

fun Library.summary() = "${live.size} chaînes · ${movies.size} films · ${series.size} séries"

/** The list of the settings, each on its own page. */
@Composable
fun SettingsScreen(onOpen: (SettingsPage) -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.app
    val library by app.repository.state.collectAsState()
    val favorites by app.repository.favorites.collectAsState()
    val profile by app.profiles.current.collectAsState()
    val sync by app.sync.status.collectAsState()
    val key by app.titles.apiKey.collectAsState()
    val update by app.updater.state.collectAsState()
    val returnFocus = rememberReturnFocus()
    val coming = returnFocus.openedKey != null

    SettingsScaffold("Réglages", onBack, if (coming) Modifier else Modifier.firstFocus()) {
        for (page in SettingsPage.entries) {
            val detail = when (page) {
                SettingsPage.PLAYLIST -> when (val s = library) {
                    is LibraryState.Ready -> s.library.summary()
                    LibraryState.Loading -> "Chargement…"
                    is LibraryState.Error -> s.message
                    LibraryState.NoPlaylist -> "Aucune playlist"
                }
                SettingsPage.SYNC -> when {
                    !sync.inGroup || sync.devices.isEmpty() -> "Aucun appareil associé"
                    else -> "Avec " + sync.devices.joinToString { it.name }
                }
                SettingsPage.FAVORITES -> "${favorites.size} ${if (favorites.size > 1) "favoris" else "favori"} pour « ${profile.name} »"
                SettingsPage.TITLES -> if (key != null) "Activées" else "Il manque une clé TMDB"
                SettingsPage.UPDATES -> "Version ${BuildConfig.VERSION_NAME}" + (update.available?.let { " · la ${it.version} est disponible" } ?: "")
            }
            // The others are about what is in the playlist
            if (library is LibraryState.Ready || page == SettingsPage.PLAYLIST || page == SettingsPage.UPDATES)
                SettingsRow(page, detail, returnFocus.modifier(page.name)) { returnFocus.open(page.name); onOpen(page) }
        }
    }
}

@Composable
private fun SettingsRow(page: SettingsPage, detail: String, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    NoFocusVeil {
        Surface(modifier.fillMaxWidth().focusFrame(shape, enlarged = 1.01f).clickable(onClick = onClick), shape, MaterialTheme.colorScheme.surfaceContainerHighest) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(page.icon, null, tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text(page.title, style = MaterialTheme.typography.titleMedium)
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
            }
        }
    }
}

@Composable
fun SettingsPageScreen(page: SettingsPage, onBack: () -> Unit, onPlaylistLoaded: () -> Unit) {
    if (page == SettingsPage.PLAYLIST) return SetupScreen(onDone = onPlaylistLoaded, onBack = onBack)
    SettingsScaffold(page.title, onBack, Modifier.firstFocus()) {
        when (page) {
            SettingsPage.SYNC -> SyncSettings()
            SettingsPage.FAVORITES -> FavoritesSettings()
            SettingsPage.TITLES -> TitleSettings()
            else -> UpdateSettings()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScaffold(title: String, onBack: () -> Unit, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).then(modifier).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
        )
    }
}
