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
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.flaxeo.iptv.app
import com.flaxeo.iptv.data.ContentType
import com.flaxeo.iptv.data.Entry
import com.flaxeo.iptv.data.Library
import com.flaxeo.iptv.data.LibraryState
import com.flaxeo.iptv.data.Rating
import com.flaxeo.iptv.data.Series
import com.flaxeo.iptv.data.SortOrder
import com.flaxeo.iptv.data.TitleQuery
import com.flaxeo.iptv.data.normalize
import com.flaxeo.iptv.data.sortedByOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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

    val wide = isWideScreen()
    Row(Modifier.fillMaxSize()) {
    if (wide) NavigationRail {
        Spacer(Modifier.weight(1f))
        Tab.entries.forEach { t ->
            NavigationRailItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(t.icon, null) }, label = { Text(t.label) })
        }
        Spacer(Modifier.weight(1f))
    }
    Scaffold(
        modifier = Modifier.weight(1f),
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
                if (!wide) NavigationBar {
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
}

// ---------------------------------------------------------------- filtering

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

/** The genres and sort order chosen in the Films or Séries tab. */
private class Browsing(val sort: SortOrder, val genre: String?) {
    val needsInfo get() = genre != null || sort.needsInfo
}

/** Sorts off the main thread, again whenever more titles have been looked up. */
@Composable
private fun <T> rememberBrowsed(
    type: ContentType, source: List<T>?, browsing: Browsing, name: (T) -> String, query: (T) -> TitleQuery,
): List<T>? {
    val titleRepo = LocalContext.current.app.titles
    val titles by titleRepo.titles.collectAsState()
    val popularity = titleRepo.popularity.collectAsState().value[type].orEmpty()
    val sort = browsing.sort
    val genre = browsing.genre
    val result by produceState<List<T>?>(null, source, sort, genre, if (browsing.needsInfo) titles else null, popularity) {
        value = withContext(Dispatchers.Default) {
            fun info(item: T) = titles[query(item).key]
            source?.filter { genre == null || genre in info(it)?.genres.orEmpty() }?.sortedByOrder(sort, name, query, ::info, popularity)
        }
    }
    return result
}

/** Sort menu and genres; the genres and the orders based on ratings only appear once there is something to show. */
@Composable
private fun BrowseBar(type: ContentType, browsing: Browsing, onChange: (Browsing) -> Unit) {
    val titleRepo = LocalContext.current.app.titles
    val titles by titleRepo.titles.collectAsState()
    val enabled = titleRepo.apiKey.collectAsState().value != null
    val genres = remember(titles, type) {
        titles.values.filter { it.key.startsWith(type.name) }.flatMap { it.genres }.distinct().sorted()
    }
    val default = if (enabled) SortOrder.POPULAR else SortOrder.PLAYLIST
    var menuOpen by remember { mutableStateOf(false) }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Box {
                FilterChip(
                    selected = browsing.sort != default,
                    onClick = { menuOpen = true },
                    label = { Text(if (browsing.sort == SortOrder.PLAYLIST) "Trier" else browsing.sort.label) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(18.dp)) },
                )
                DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                    SortOrder.entries.filter { enabled || !it.needsKey }.forEach { o ->
                        DropdownMenuItem(
                            text = { Text(o.label) },
                            onClick = { menuOpen = false; onChange(Browsing(o, browsing.genre)) },
                            trailingIcon = { if (o == browsing.sort) Icon(Icons.Default.Check, null) },
                        )
                    }
                }
            }
        }
        if (enabled) items(genres) { g ->
            FilterChip(
                selected = browsing.genre == g,
                onClick = { onChange(Browsing(browsing.sort, if (browsing.genre == g) null else g)) },
                label = { Text(g) },
            )
        }
    }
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
    val returnFocus = rememberReturnFocus()
    val items = rememberFiltered(lib.live, query, group, Entry::name, Entry::group)
    Column {
        GroupChips(lib.liveGroups, group) { group = it }
        when {
            items == null -> Unit
            items.isEmpty() -> EmptyState(if (lib.live.isEmpty()) "Aucune chaîne dans cette playlist" else "Aucun résultat")
            else -> key(group) { PosterGrid(items, minWidth = if (isWideScreen()) 150.dp else 110.dp) {
                items(items, key = { it.id }) { e ->
                    PosterCard(e.name, listOfNotNull(e.logo), e.url in favs, returnFocus.modifier(e.url),
                        subtitle = e.group.takeIf { group == null }, logo = true,
                        onClick = { returnFocus.open(e.url); onOpen(e) }, onLongClick = { repo.toggleFavorite(e.url) })
                }
            } }
        }
    }
}

@Composable
private fun MoviesTab(lib: Library, query: String, onOpen: (Entry) -> Unit) {
    val repo = LocalContext.current.app.repository
    val favs by repo.favorites.collectAsState()
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val titleRepo = LocalContext.current.app.titles
    val titles by titleRepo.titles.collectAsState()
    var sort by rememberSaveable { mutableStateOf(SortOrder.POPULAR) }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    // Without a key (or once it is removed), there is nothing to rank or filter on
    val enabled = titleRepo.apiKey.collectAsState().value != null
    val returnFocus = rememberReturnFocus()
    val browsing = Browsing(if (enabled || !sort.needsKey) sort else SortOrder.PLAYLIST, genre.takeIf { enabled })
    val filtered = rememberFiltered(lib.movies, query, group, Entry::name, Entry::group)
    val items = rememberBrowsed(ContentType.MOVIE, filtered, browsing, Entry::name, titleRepo::query)
    Column {
        GroupChips(lib.movieGroups, group) { group = it }
        BrowseBar(ContentType.MOVIE, browsing) { sort = it.sort; genre = it.genre }
        when {
            items == null -> Unit
            items.isEmpty() -> EmptyState(if (lib.movies.isEmpty()) "Aucun film dans cette playlist" else "Aucun résultat")
            else -> key(browsing.sort, browsing.genre) { PosterGrid(items) {
                items(items, key = { it.id }) { e ->
                    val info = titles[titleRepo.query(e).key]
                    PosterCard(e.name, posters(info, e.logo), e.url in favs, returnFocus.modifier(e.url), rating = info?.rating,
                        onClick = { returnFocus.open(e.url); onOpen(e) }, onLongClick = { repo.toggleFavorite(e.url) })
                }
            } }
        }
    }
}

@Composable
private fun SeriesTab(lib: Library, query: String, onOpen: (Series) -> Unit) {
    val repo = LocalContext.current.app.repository
    val favs by repo.favorites.collectAsState()
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val titleRepo = LocalContext.current.app.titles
    val titles by titleRepo.titles.collectAsState()
    var sort by rememberSaveable { mutableStateOf(SortOrder.POPULAR) }
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    // Without a key (or once it is removed), there is nothing to rank or filter on
    val enabled = titleRepo.apiKey.collectAsState().value != null
    val returnFocus = rememberReturnFocus()
    val browsing = Browsing(if (enabled || !sort.needsKey) sort else SortOrder.PLAYLIST, genre.takeIf { enabled })
    val filtered = rememberFiltered(lib.series, query, group, Series::name, Series::group)
    val items = rememberBrowsed(ContentType.SERIES, filtered, browsing, Series::name, titleRepo::query)
    Column {
        GroupChips(lib.seriesGroups, group) { group = it }
        BrowseBar(ContentType.SERIES, browsing) { sort = it.sort; genre = it.genre }
        when {
            items == null -> Unit
            items.isEmpty() -> EmptyState(if (lib.series.isEmpty()) "Aucune série dans cette playlist" else "Aucun résultat")
            else -> key(browsing.sort, browsing.genre) { PosterGrid(items) {
                items(items, key = { it.name }) { s ->
                    val info = titles[titleRepo.query(s).key]
                    PosterCard(
                        s.name, posters(info, s.poster), seriesKey(s) in favs, returnFocus.modifier(s.name), rating = info?.rating,
                        subtitle = "${s.seasons.size} saison${if (s.seasons.size > 1) "s" else ""}",
                        onClick = { returnFocus.open(s.name); onOpen(s) }, onLongClick = { repo.toggleFavorite(seriesKey(s)) },
                    )
                }
            } }
        }
    }
}

@Composable
private fun FavoritesTab(lib: Library, query: String, onOpenEntry: (Entry) -> Unit, onOpenSeries: (Series) -> Unit) {
    val repo = LocalContext.current.app.repository
    val favs by repo.favorites.collectAsState()
    val titleRepo = LocalContext.current.app.titles
    val titles by titleRepo.titles.collectAsState()
    val favEntries = remember(lib, favs) { lib.entries.filter { it.url in favs } }
    val favSeries = remember(lib, favs) { lib.series.filter { seriesKey(it) in favs } }
    val entries = rememberFiltered(favEntries, query, null, Entry::name, Entry::group)
    val series = rememberFiltered(favSeries, query, null, Series::name, Series::group)
    if (entries == null || series == null) return
    if (entries.isEmpty() && series.isEmpty()) {
        EmptyState("Pas encore de favoris.\nFais un appui long sur une chaîne, un film ou une série.")
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(entries, key = { "e${it.id}" }) { e ->
            EntryRow(e, true, onClick = { onOpenEntry(e) }, onToggleFav = { repo.toggleFavorite(e.url) },
                images = posters(if (e.type == ContentType.MOVIE) titles[titleRepo.query(e).key] else null, e.logo))
        }
        items(series, key = { "s${it.name}" }) { s ->
            EntryRow(
                Entry(-1, s.name, "", s.poster, "Série · ${s.episodes.size} épisodes", ContentType.SERIES),
                true, onClick = { onOpenSeries(s) }, onToggleFav = { repo.toggleFavorite(seriesKey(s)) },
                images = posters(titles[titleRepo.query(s).key], s.poster),
            )
        }
    }
}

// ---------------------------------------------------------------- items

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EntryRow(
    e: Entry, favorite: Boolean, onClick: () -> Unit, onToggleFav: () -> Unit, images: List<String> = listOfNotNull(e.logo),
) {
    // The star is beside the clickable part, not inside: the remote couldn't select it
    Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(
        Modifier.weight(1f).focusFrame(RoundedCornerShape(8.dp), enlarged = 1f)
            .combinedClickable(onClick = onClick, onLongClick = onToggleFav)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 64.dp, height = 44.dp).clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            var logoOk by remember(images) { mutableStateOf(false) }
            if (!logoOk) Text(e.name.take(3), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            FirstImage(images, Modifier.fillMaxSize().padding(4.dp), ContentScale.Fit, onSuccess = { logoOk = true })
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(e.group, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
private fun PosterGrid(shown: List<*>, minWidth: Dp = 110.dp, content: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit) {
    val state = rememberLazyGridState()
    var selecting by remember { mutableStateOf(false) }
    // The grid follows its first item when the order changes. At the top, show the new first ones instead,
    // unless that would take away the item selected with the remote.
    DisposableEffect(shown) {
        if (!selecting && state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) state.requestScrollToItem(0)
        onDispose {}
    }
    LazyVerticalGrid(
        state = state,
        columns = GridCells.Adaptive(minWidth),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize().onFocusChanged { selecting = it.hasFocus },
        content = content,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(
    title: String, images: List<String>, favorite: Boolean, modifier: Modifier = Modifier, subtitle: String? = null, rating: Rating? = null,
    logo: Boolean = false, // a channel: wide card, with the whole logo visible
    onClick: () -> Unit, onLongClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    NoFocusVeil { Column(modifier.onFocusChanged { focused = it.isFocused }.remoteClicks(onClick, onLongClick)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            Modifier.focusLook(focused, RoundedCornerShape(8.dp), enlarged = 1.06f).fillMaxWidth().aspectRatio(if (logo) 16f / 9f else 2f / 3f).clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            var imageOk by remember(images) { mutableStateOf(false) }
            if (!imageOk) {
                Text(title, Modifier.padding(8.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium,
                    maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            FirstImage(images, Modifier.fillMaxSize().padding(if (logo) 10.dp else 0.dp), if (logo) ContentScale.Fit else ContentScale.Crop,
                onSuccess = { imageOk = true })
            if (rating != null) RatingBadge(rating, Modifier.align(Alignment.BottomStart).padding(4.dp))
            if (favorite) {
                Icon(Icons.Default.Star, null, Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp),
                    tint = MaterialTheme.colorScheme.secondary)
            }
        }
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp))
        if (subtitle != null) {
            Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    } }
}
