package com.flaxeo.iptv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.flaxeo.iptv.app
import com.flaxeo.iptv.data.Entry
import com.flaxeo.iptv.data.Library
import com.flaxeo.iptv.data.LibraryState
import com.flaxeo.iptv.data.Series
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.Normalizer

enum class Tab(val label: String, val icon: ImageVector) {
    LIVE("TV", Icons.Default.Tv),
    MOVIES("Films", Icons.Default.Movie),
    SERIES("Séries", Icons.Default.VideoLibrary),
    FAVORITES("Favoris", Icons.Default.Favorite),
}

fun seriesKey(s: Series) = "series:${s.name}"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenEntry: (Entry) -> Unit,
    onOpenSeries: (Series) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRemote: (String) -> Unit,
) {
    val app = LocalContext.current.app
    val repo = app.repository
    val state by repo.state.collectAsState()
    val remote by app.castHub.remote.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.LIVE) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Rechercher dans ${tab.label}") },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(tab.label)
                    }
                },
                actions = {
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                        Icon(if (searching) Icons.Default.Close else Icons.Default.Search, "Rechercher")
                    }
                    CastButton()
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, "Playlist") }
                },
            )
        },
        bottomBar = {
            Column {
                MiniRemoteBar(onOpen = { remote.entryUrl?.let(onOpenRemote) })
                NavigationBar {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Icon(t.icon, null) },
                            label = { Text(t.label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val lib = (state as? LibraryState.Ready)?.library
            if (lib == null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.padding(8.dp))
                    Text("Chargement de la playlist…")
                }
            } else {
                when (tab) {
                    Tab.LIVE -> LiveTab(lib, query, onOpenEntry)
                    Tab.MOVIES -> MoviesTab(lib, query, onOpenEntry)
                    Tab.SERIES -> SeriesTab(lib, query, onOpenSeries)
                    Tab.FAVORITES -> FavoritesTab(lib, query, onOpenEntry, onOpenSeries)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- filtering

private val diacritics = Regex("\\p{Mn}+")
fun normalize(s: String): String = diacritics.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

/** Filters off the main thread; keeps showing the previous result while recomputing. */
@Composable
fun <T> rememberFiltered(
    source: List<T>, query: String, group: String?, name: (T) -> String, groupOf: (T) -> String,
): List<T>? {
    val result by produceState<List<T>?>(null, source, query, group) {
        if (query.isNotEmpty()) delay(200) // debounce typing
        value = withContext(Dispatchers.Default) {
            val q = normalize(query.trim())
            source.filter { (group == null || groupOf(it) == group) && (q.isEmpty() || normalize(name(it)).contains(q)) }
        }
    }
    return result
}

@Composable
private fun GroupChips(groups: List<String>, selected: String?, onSelect: (String?) -> Unit) {
    if (groups.size <= 1) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text("Tout") }) }
        items(groups) { g ->
            FilterChip(selected = selected == g, onClick = { onSelect(if (selected == g) null else g) }, label = { Text(g) })
        }
    }
}

@Composable
private fun EmptyState(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- tabs

@Composable
private fun LiveTab(lib: Library, query: String, onOpen: (Entry) -> Unit) {
    val repo = LocalContext.current.app.repository
    val favs by repo.favorites.collectAsState()
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val items = rememberFiltered(lib.live, query, group, Entry::name, Entry::group)
    Column {
        GroupChips(lib.liveGroups, group) { group = it }
        when {
            items == null -> Unit
            items.isEmpty() -> EmptyState(if (lib.live.isEmpty()) "Aucune chaîne dans cette playlist" else "Aucun résultat")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(items, key = { it.id }) { e ->
                    EntryRow(e, e.url in favs, onClick = { onOpen(e) }, onToggleFav = { repo.toggleFavorite(e.url) })
                }
            }
        }
    }
}

@Composable
private fun MoviesTab(lib: Library, query: String, onOpen: (Entry) -> Unit) {
    val repo = LocalContext.current.app.repository
    val favs by repo.favorites.collectAsState()
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val items = rememberFiltered(lib.movies, query, group, Entry::name, Entry::group)
    Column {
        GroupChips(lib.movieGroups, group) { group = it }
        when {
            items == null -> Unit
            items.isEmpty() -> EmptyState(if (lib.movies.isEmpty()) "Aucun film dans cette playlist" else "Aucun résultat")
            else -> PosterGrid {
                items(items, key = { it.id }) { e ->
                    PosterCard(e.name, e.logo, e.url in favs, onClick = { onOpen(e) }, onLongClick = { repo.toggleFavorite(e.url) })
                }
            }
        }
    }
}

@Composable
private fun SeriesTab(lib: Library, query: String, onOpen: (Series) -> Unit) {
    val repo = LocalContext.current.app.repository
    val favs by repo.favorites.collectAsState()
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val items = rememberFiltered(lib.series, query, group, Series::name, Series::group)
    Column {
        GroupChips(lib.seriesGroups, group) { group = it }
        when {
            items == null -> Unit
            items.isEmpty() -> EmptyState(if (lib.series.isEmpty()) "Aucune série dans cette playlist" else "Aucun résultat")
            else -> PosterGrid {
                items(items, key = { it.name }) { s ->
                    PosterCard(
                        s.name, s.poster, seriesKey(s) in favs,
                        subtitle = "${s.seasons.size} saison${if (s.seasons.size > 1) "s" else ""}",
                        onClick = { onOpen(s) }, onLongClick = { repo.toggleFavorite(seriesKey(s)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoritesTab(lib: Library, query: String, onOpenEntry: (Entry) -> Unit, onOpenSeries: (Series) -> Unit) {
    val repo = LocalContext.current.app.repository
    val favs by repo.favorites.collectAsState()
    val favEntries = remember(lib, favs) { lib.entries.filter { it.url in favs } }
    val favSeries = remember(lib, favs) { lib.series.filter { seriesKey(it) in favs } }
    val entries = rememberFiltered(favEntries, query, null, Entry::name, Entry::group)
    val series = rememberFiltered(favSeries, query, null, Series::name, Series::group)
    if (entries == null || series == null) return
    if (entries.isEmpty() && series.isEmpty()) {
        EmptyState("Pas encore de favoris.\nTouche l'étoile d'une chaîne, ou appui long sur un film ou une série.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(entries, key = { "e${it.id}" }) { e ->
            EntryRow(e, true, onClick = { onOpenEntry(e) }, onToggleFav = { repo.toggleFavorite(e.url) })
        }
        items(series, key = { "s${it.name}" }) { s ->
            EntryRow(
                Entry(-1, s.name, "", s.poster, "Série · ${s.episodes.size} épisodes", com.flaxeo.iptv.data.ContentType.SERIES),
                true, onClick = { onOpenSeries(s) }, onToggleFav = { repo.toggleFavorite(seriesKey(s)) },
            )
        }
    }
}

// ---------------------------------------------------------------- items

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EntryRow(e: Entry, favorite: Boolean, onClick: () -> Unit, onToggleFav: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onToggleFav)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 64.dp, height = 44.dp).clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            var logoOk by remember(e.logo) { mutableStateOf(false) }
            if (!logoOk) Text(e.name.take(3), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            if (e.logo != null) {
                AsyncImage(e.logo, null, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit,
                    onSuccess = { logoOk = true })
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(e.group, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onToggleFav) {
            Icon(
                if (favorite) Icons.Default.Star else Icons.Default.StarBorder,
                if (favorite) "Retirer des favoris" else "Ajouter aux favoris",
                tint = if (favorite) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PosterGrid(content: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(110.dp),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
        content = content,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(
    title: String, image: String?, favorite: Boolean, subtitle: String? = null,
    onClick: () -> Unit, onLongClick: () -> Unit,
) {
    Column(Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            var imageOk by remember(image) { mutableStateOf(false) }
            if (!imageOk) {
                Text(title, Modifier.padding(8.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                    maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            if (image != null) {
                AsyncImage(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { imageOk = true })
            }
            if (favorite) {
                Icon(Icons.Default.Star, null, Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp),
                    tint = MaterialTheme.colorScheme.secondary)
            }
        }
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp))
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
