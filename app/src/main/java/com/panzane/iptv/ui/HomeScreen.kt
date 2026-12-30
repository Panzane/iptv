package com.panzane.iptv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.ContentType
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.Library
import com.panzane.iptv.data.LibraryState
import com.panzane.iptv.data.Rating
import com.panzane.iptv.data.ReplayState
import com.panzane.iptv.data.SearchKey
import com.panzane.iptv.data.SearchText
import com.panzane.iptv.data.Series
import com.panzane.iptv.data.SortOrder
import com.panzane.iptv.data.TitleQuery
import com.panzane.iptv.data.favoriteChannels
import com.panzane.iptv.data.isFavorite
import com.panzane.iptv.data.moviesInProgress
import com.panzane.iptv.data.nextEpisode
import com.panzane.iptv.data.seriesInProgress
import com.panzane.iptv.data.seriesKey
import com.panzane.iptv.data.sortedByOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

enum class Tab(val label: String, val icon: ImageVector) {
    LIVE("TV", Icons.Default.Tv),
    MOVIES("Films", Icons.Default.Movie),
    SERIES("Séries", Icons.Default.VideoLibrary),
    REPLAY("Replay", Icons.Default.History),
}

/** The favorites, chosen like a category. Not a name a playlist could use for one of its own. */
internal const val FAVORITES = "\u0000favorites"
/** The movies or shows in progress, likewise. Also tells them from the same ones in the other categories, see [ReturnFocus]. */
private const val IN_PROGRESS = "\u0000inProgress:"
/** The next episodes of the favorite shows. */
internal const val UPCOMING = "\u0000upcoming:"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenChannel: (Entry, fromFavorites: Boolean) -> Unit,
    takeLastChannel: () -> String?,
    takeLastCategory: () -> String?,
    onOpenMovie: (Entry) -> Unit,
    onOpenSeries: (Series) -> Unit,
    onOpenReplay: (Entry) -> Unit,
    onChooseProfile: () -> Unit,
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
    // Only when the search is opened: the keyboard must not come back with the results, after the player
    var typeNow by remember { mutableStateOf(false) }

    val wide = isWideScreen()
    // With the remote, back goes from the list to the menu on its left, then leaves
    val currentTab = remember { FocusRequester() }
    var inMenu by remember { mutableStateOf(false) }
    val withRemote = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    BackHandler(wide && withRemote && !inMenu) { currentTab.requestFocus() }
    Row(Modifier.fillMaxSize()) {
    if (wide) NavigationRail(Modifier.onFocusChanged { inMenu = it.hasFocus }) {
        Spacer(Modifier.weight(1f))
        Tab.entries.forEach { t ->
            NavigationRailItem(
                selected = tab == t,
                onClick = { tab = t },
                icon = { Icon(t.icon, null) },
                label = { Text(t.label) },
                modifier = if (tab == t) Modifier.focusRequester(currentTab) else Modifier,
            )
        }
        Spacer(Modifier.weight(1f))
    }
    Scaffold(
        modifier = Modifier.weight(1f),
        topBar = {
            TopAppBar(
                title = {
                    if (searching) {
                        RemoteField(typeNow) { readOnly, modifier ->
                            TextField(
                                value = query,
                                readOnly = readOnly,
                                onValueChange = { query = it },
                                placeholder = { Text("Rechercher dans ${tab.label}") },
                                singleLine = true,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                ),
                                modifier = Modifier.fillMaxWidth().then(modifier),
                            )
                        }
                        LaunchedEffect(Unit) { typeNow = false }
                    } else {
                        Text(tab.label)
                    }
                },
                actions = {
                    IconButton(onClick = { searching = !searching; typeNow = searching; if (!searching) query = "" }) {
                        Icon(if (searching) Icons.Default.Close else Icons.Default.Search, "Rechercher")
                    }
                    CastButton()
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, "Réglages") }
                    val profile by app.profiles.current.collectAsState()
                    IconButton(onClick = onChooseProfile, Modifier.semantics { contentDescription = "Profil : ${profile.name}" }) {
                        AvatarImage(avatar(profile.avatar), Modifier.size(30.dp))
                    }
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
                    Tab.LIVE -> LiveTab(lib, query, takeLastChannel, takeLastCategory, onOpenChannel)
                    Tab.MOVIES -> MoviesTab(lib, query, onOpenMovie)
                    Tab.SERIES -> SeriesTab(lib, query, onOpenSeries)
                    Tab.REPLAY -> ReplayTab(lib, query, onOpenReplay)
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
    val keys = remember(source) { lazy { source.map { SearchKey(name(it)) } } } // only once something is searched
    val result by produceState<List<T>?>(null, source, query, group) {
        if (query.isNotEmpty()) delay(200) // debounce typing
        value = withContext(Dispatchers.Default) {
            val search = query.takeIf { it.isNotBlank() }?.let(::SearchText)
            source.filterIndexed { i, it -> (group == null || groupOf(it) == group) && (search == null || keys.value[i].matches(search)) }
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
private fun GroupChips(
    groups: List<String>, selected: String?, withAll: Boolean = true,
    /** Whether something was started; its category also stays as long as it is selected. */
    inProgress: Boolean = false,
    upcoming: Boolean = false,
    /** Scrolls to the selected one at first: it was not chosen here. */
    reveal: Boolean = false,
    onSelect: (String?) -> Unit,
) {
    if (groups.isEmpty()) return
    val default = if (withAll) null else FAVORITES
    val showInProgress = inProgress || selected == IN_PROGRESS
    val showUpcoming = upcoming || selected == UPCOMING
    val row = rememberLazyListState()
    val current by rememberUpdatedState(selected)
    if (reveal) LaunchedEffect(Unit) {
        val before = 1 + (if (withAll) 1 else 0) + (if (showInProgress) 1 else 0) + (if (showUpcoming) 1 else 0) // "Tout", "Favoris"…
        // Again when the width changes: the screen only turns back upright after leaving the player
        snapshotFlow { row.layoutInfo.viewportSize.width }.filter { it > 0 }.collect {
            val index = if (current == FAVORITES) (if (withAll) 1 else 0) else groups.indexOf(current) + before
            if (row.layoutInfo.visibleItemsInfo.none { it.index == index }) row.scrollToItem(index)
        }
    }
    LazyRow(
        state = row,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (withAll) item { FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text("Tout") }) }
        item {
            FilterChip(
                selected = selected == FAVORITES,
                onClick = { onSelect(if (selected == FAVORITES) default else FAVORITES) },
                label = { Text("Favoris") },
                leadingIcon = { Icon(Icons.Default.Star, null, Modifier.size(18.dp)) },
            )
        }
        if (showInProgress) item {
            FilterChip(
                selected = selected == IN_PROGRESS,
                onClick = { onSelect(if (selected == IN_PROGRESS) default else IN_PROGRESS) },
                label = { Text("En cours") },
                leadingIcon = { Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp)) },
            )
        }
        if (showUpcoming) item {
            FilterChip(
                selected = selected == UPCOMING,
                onClick = { onSelect(if (selected == UPCOMING) default else UPCOMING) },
                label = { Text("À venir") },
                leadingIcon = { Icon(Icons.Default.Event, null, Modifier.size(18.dp)) },
            )
        }
        items(groups) { g ->
            FilterChip(selected = selected == g, onClick = { onSelect(if (selected == g) default else g) }, label = { Text(g) })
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
private fun LiveTab(
    lib: Library, query: String,
    takeLastChannel: () -> String?, takeLastCategory: () -> String?,
    onOpen: (Entry, fromFavorites: Boolean) -> Unit,
) {
    val repo = LocalContext.current.app.repository
    val favs by repo.favorites.collectAsState()
    val order by repo.favoriteOrder.collectAsState()
    val favorites = remember(lib, favs, order) { lib.favoriteChannels(favs, order) }
    // Opens on the first category as long as there is no favorite to show
    var group by rememberSaveable { mutableStateOf(if (favorites.isEmpty()) lib.liveGroups.firstOrNull() ?: FAVORITES else FAVORITES) }
    // Back from the player after changing category there. The results of a search stay as they were
    val moved = remember { takeLastCategory()?.takeIf { query.isBlank() }?.also { group = it } != null }
    val returnFocus = rememberReturnFocus()
    // There is no "Tout" here: a search made from the favorites looks through all the channels
    val onlyFavorites = group == FAVORITES && query.isBlank()
    val grid = key(group) { rememberLazyGridState() }
    val arranging = remember(lib, grid) { Arranging(grid, repo::arrangeFavorites) }
    val remote = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    var menuFor by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(onlyFavorites) { if (!onlyFavorites) arranging.stop() }
    BackHandler(arranging.active) { arranging.back() }
    val items = if (onlyFavorites) arranging.channels ?: favorites
        else rememberFiltered(lib.live, query, group.takeIf { it != FAVORITES }, Entry::name, Entry::group)
    // Back from the player: select the channel watched last, which may not be the one opened here, nor be on the screen
    val lastChannel = remember(items != null) {
        items?.let { shown ->
            takeLastChannel()?.let { url -> shown.indexOfFirst { it.url == url }.takeIf { it >= 0 && returnFocus.moveTo(url) } }
        }
    }
    LaunchedEffect(lastChannel) {
        if (lastChannel == null) return@LaunchedEffect
        val visible = snapshotFlow { grid.layoutInfo.visibleItemsInfo }.first { it.isNotEmpty() }
        if (visible.none { it.index == lastChannel }) grid.scrollToItem(lastChannel)
    }
    Column {
        if (arranging.active) ArrangingBar(arranging)
        else GroupChips(lib.liveGroups, group, withAll = false, reveal = moved) { group = it ?: FAVORITES }
        when {
            items == null -> Unit
            items.isEmpty() -> EmptyState(when {
                lib.live.isEmpty() -> "Aucune chaîne dans cette playlist"
                onlyFavorites -> "Pas encore de favoris.\nFais un appui long sur une chaîne pour l'ajouter."
                else -> "Aucun résultat"
            })
            else -> key(group) { PosterGrid(items, minWidth = if (isWideScreen()) 150.dp else 110.dp, grid, arranging) {
                items(items, key = { it.id }) { e ->
                    Box(arrangedItem(arranging, e.id)) {
                        PosterCard(e.name, listOfNotNull(e.logo), e.url in favs, returnFocus.modifier(e.url),
                            subtitle = e.group.takeIf { group == FAVORITES }, logo = true,
                            movable = arranging.active, lifted = arranging.held == e.id || arranging.dragged == e.id,
                            onClick = { returnFocus.open(e.url); onOpen(e, onlyFavorites) },
                            onLongClick = { if (onlyFavorites) menuFor = e.id else repo.toggleFavorite(e.url) })
                        if (menuFor == e.id) FavoriteMenu(
                            onDismiss = { menuFor = null },
                            onMove = { arranging.start(favorites, e.id, remote) },
                            onRemove = {
                                val i = favorites.indexOf(e)
                                arranging.focusNext = (favorites.getOrNull(i + 1) ?: favorites.getOrNull(i - 1))?.id
                                repo.toggleFavorite(e.url)
                            },
                        )
                    }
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
    val favorites = remember(lib, favs) { lib.movies.filter { it.url in favs } }
    val source = if (group == FAVORITES) favorites else lib.movies
    val filtered = rememberFiltered(source, query, group.takeIf { it != FAVORITES && it != IN_PROGRESS }, Entry::name, Entry::group)
    val versions by titleRepo.movieVersions.collectAsState()
    val once = remember(filtered, versions) { filtered?.let { versions?.distinct(it) } }
    val items = rememberBrowsed(ContentType.MOVIE, once, browsing, Entry::name, titleRepo::query)
    val played by repo.played.collectAsState()
    val inProgress by produceState<List<Entry>?>(null, lib, played, versions) {
        value = versions?.let { withContext(Dispatchers.Default) { it.distinct(lib.moviesInProgress(played)) } }
    }
    Column {
        GroupChips(lib.movieGroups, group, inProgress = !inProgress.isNullOrEmpty()) { group = it }
        if (group != IN_PROGRESS) BrowseBar(ContentType.MOVIE, browsing) { sort = it.sort; genre = it.genre }
        when {
            group == IN_PROGRESS -> InProgressGrid(inProgress, query, Entry::name, Entry::url, { versions.isFavorite(it, favs) }, repo::toggleFavorite, returnFocus,
                onRemove = { repo.dismiss(repo.versionsOf(it)) }) { e, modifier, onLongClick ->
                val info = titles[titleRepo.query(e).key]
                PosterCard(e.name, posters(info, e.logo), versions.isFavorite(e, favs), modifier, rating = info?.rating,
                    subtitle = "Arrêté à ${formatDuration(repo.resumePosition(e.url))}",
                    onClick = { returnFocus.open(IN_PROGRESS + e.url); onOpen(e) }, onLongClick = onLongClick)
            }
            items == null -> Unit
            items.isEmpty() -> EmptyState(when {
                lib.movies.isEmpty() -> "Aucun film dans cette playlist"
                source.isEmpty() -> "Pas encore de favoris.\nFais un appui long sur un film pour l'ajouter."
                else -> "Aucun résultat"
            })
            else -> key(browsing.sort, browsing.genre) { PosterGrid(items) {
                items(items, key = { it.id }) { e ->
                    val info = titles[titleRepo.query(e).key]
                    val count = versions?.of(e)?.size ?: 1
                    val query = titleRepo.query(e)
                    // The playlist's title tells the language and quality of a single version
                    PosterCard(if (count > 1) info?.title ?: query.names.first() else e.name, posters(info, e.logo),
                        versions.isFavorite(e, favs), returnFocus.modifier(e.url), rating = info?.rating,
                        subtitle = if (count > 1) listOfNotNull(query.year ?: info?.year, "$count versions").joinToString(" · ") else null,
                        onClick = { returnFocus.open(e.url); onOpen(e) }, onLongClick = { repo.toggleFavorite(e) })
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
    val favorites = remember(lib, favs) { lib.series.filter { seriesKey(it) in favs } }
    val source = if (group == FAVORITES) favorites else lib.series
    val filtered = rememberFiltered(source, query, group.takeIf { it != FAVORITES && it != IN_PROGRESS && it != UPCOMING }, Series::name, Series::group)
    val items = rememberBrowsed(ContentType.SERIES, filtered, browsing, Series::name, titleRepo::query)
    val played by repo.played.collectAsState()
    val watched by repo.watched.collectAsState()
    val inProgress by produceState<List<Series>?>(null, lib, played, watched) {
        value = withContext(Dispatchers.Default) { lib.seriesInProgress(played, watched, repo::resumePosition) }
    }
    Column {
        GroupChips(lib.seriesGroups, group, inProgress = !inProgress.isNullOrEmpty(), upcoming = enabled) { group = it }
        if (group != IN_PROGRESS && group != UPCOMING) BrowseBar(ContentType.SERIES, browsing) { sort = it.sort; genre = it.genre }
        when {
            group == UPCOMING -> UpcomingEpisodes(favorites, query, returnFocus, onOpen)
            group == IN_PROGRESS -> InProgressGrid(inProgress, query, Series::name, Series::name, { seriesKey(it) in favs }, { repo.toggleFavorite(seriesKey(it)) }, returnFocus,
                onRemove = { repo.dismiss(it.episodes) }) { s, modifier, onLongClick ->
                val info = titles[titleRepo.query(s).key]
                val next = s.nextEpisode(watched, repo::resumePosition)
                PosterCard(s.name, posters(info, s.poster), seriesKey(s) in favs, modifier, rating = info?.rating,
                    subtitle = next.episode?.let { "S%02d E%02d".format(next.season ?: 1, it) } ?: next.name,
                    onClick = { returnFocus.open(IN_PROGRESS + s.name); onOpen(s) }, onLongClick = onLongClick)
            }
            items == null -> Unit
            items.isEmpty() -> EmptyState(when {
                lib.series.isEmpty() -> "Aucune série dans cette playlist"
                source.isEmpty() -> "Pas encore de favoris.\nFais un appui long sur une série pour l'ajouter."
                else -> "Aucun résultat"
            })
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

/** What was started and not finished, last played first. [card] gets what to do on a long press. */
@Composable
private fun <T> InProgressGrid(
    inProgress: List<T>?, query: String, name: (T) -> String, key: (T) -> String,
    isFavorite: (T) -> Boolean, onToggleFavorite: (T) -> Unit, returnFocus: ReturnFocus,
    onRemove: (T) -> Unit, card: @Composable (T, Modifier, onLongClick: () -> Unit) -> Unit,
) {
    val shown = remember(inProgress, query) {
        val search = query.takeIf { it.isNotBlank() }?.let(::SearchText)
        inProgress?.filter { search == null || SearchKey(name(it)).matches(search) }
    } ?: return
    if (shown.isEmpty()) return EmptyState(if (inProgress.isNullOrEmpty()) "Rien en cours de lecture" else "Aucun résultat")
    val input = LocalInputModeManager.current
    var menuFor by remember { mutableStateOf<String?>(null) }
    var focusNext by remember { mutableStateOf<String?>(null) }
    // Starts on the title that was opened, which may have moved to the head of the list, or left it once finished
    val grid = remember {
        val opened = returnFocus.openedKey?.takeIf { it.startsWith(IN_PROGRESS) }?.removePrefix(IN_PROGRESS)
        val index = shown.indexOfFirst { key(it) == opened }
        if (opened != null && index < 0) returnFocus.moveTo(IN_PROGRESS + key(shown.first()))
        LazyGridState(index.coerceAtLeast(0))
    }
    PosterGrid(shown, state = grid) {
        items(shown, key = key) { item ->
            val id = key(item)
            val requester = remember { FocusRequester() }
            if (focusNext == id) LaunchedEffect(Unit) {
                if (input.inputMode == InputMode.Keyboard) runCatching { requester.requestFocus() }
                focusNext = null
            }
            Box(Modifier.focusRequester(requester)) {
                card(item, returnFocus.modifier(IN_PROGRESS + id)) { menuFor = id }
                if (menuFor == id) LongPressMenu(onDismiss = { menuFor = null }) {
                    DropdownMenuItem(text = { Text("Retirer de cette liste") }, onClick = {
                        menuFor = null
                        val i = shown.indexOf(item)
                        focusNext = (shown.getOrNull(i + 1) ?: shown.getOrNull(i - 1))?.let(key)
                        onRemove(item)
                    })
                    DropdownMenuItem(
                        text = { Text(if (isFavorite(item)) "Retirer des favoris" else "Ajouter aux favoris") },
                        onClick = { menuFor = null; onToggleFavorite(item) },
                    )
                }
            }
        }
    }
}

/** The channels whose past programmes can be watched. */
@Composable
private fun ReplayTab(lib: Library, query: String, onOpen: (Entry) -> Unit) {
    val app = LocalContext.current.app
    val repo = app.repository
    val state by app.replay.state.collectAsState()
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(lib, attempt) { app.replay.load(lib) }
    val channels = when (val s = state) {
        is ReplayState.Ready -> s.channels
        ReplayState.Loading -> return Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        ReplayState.Unavailable -> return ReplayMessage("Le fournisseur de cette playlist ne propose pas de replay")
        is ReplayState.Failed -> return ReplayMessage(s.message) { attempt++ }
    }
    val favs by repo.favorites.collectAsState()
    val order by repo.favoriteOrder.collectAsState()
    var group by rememberSaveable { mutableStateOf<String?>(null) }
    val returnFocus = rememberReturnFocus()
    val all = remember(channels) { channels.map { it.entry } }
    val days = remember(channels) { channels.associate { it.entry.id to it.days } }
    val favorites = remember(lib, days, favs, order) { lib.favoriteChannels(favs, order).filter { it.id in days } }
    val groups = remember(all) { all.map { it.group }.distinct() }
    val source = if (group == FAVORITES) favorites else all
    val items = rememberFiltered(source, query, group.takeIf { it != FAVORITES }, Entry::name, Entry::group)
    Column {
        GroupChips(groups, group) { group = it }
        when {
            items == null -> Unit
            items.isEmpty() -> EmptyState(if (source.isEmpty()) "Aucune chaîne favorite n'a de replay" else "Aucun résultat")
            else -> key(group) { PosterGrid(items, minWidth = if (isWideScreen()) 150.dp else 110.dp) {
                items(items, key = { it.id }) { e ->
                    val kept = days[e.id] ?: 1
                    PosterCard(e.name, listOfNotNull(e.logo), e.url in favs, returnFocus.modifier(e.url),
                        subtitle = "$kept jour${if (kept > 1) "s" else ""}", logo = true,
                        onClick = { returnFocus.open(e.url); onOpen(e) }, onLongClick = { repo.toggleFavorite(e.url) })
                }
            } }
        }
    }
}

// ---------------------------------------------------------------- items

@Composable
private fun PosterGrid(
    shown: List<*>, minWidth: Dp = 110.dp, state: LazyGridState = rememberLazyGridState(), arranging: Arranging? = null,
    content: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit,
) {
    val padding = with(LocalDensity.current) { 12.dp.toPx() }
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
        userScrollEnabled = arranging?.dragged == null, // the finger moves a channel, not the list
        modifier = Modifier.fillMaxSize().onFocusChanged { selecting = it.hasFocus }
            .let { if (arranging != null) it.arrangeByDragging(arranging, Offset(padding, padding)) else it },
        content = content,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PosterCard(
    title: String, images: List<String>, favorite: Boolean, modifier: Modifier = Modifier, subtitle: String? = null, rating: Rating? = null,
    logo: Boolean = false, // a channel: wide card, with the whole logo visible
    movable: Boolean = false, lifted: Boolean = false, // while arranging: selected but not opened, see Arranging
    onClick: () -> Unit, onLongClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    NoFocusVeil { Column(modifier.onFocusChanged { focused = it.isFocused }
        .then(if (movable) Modifier.focusable() else Modifier.remoteClicks(onClick, onLongClick).combinedClickable(onClick = onClick, onLongClick = onLongClick))) {
        Box(
            Modifier.focusLook(focused || lifted, RoundedCornerShape(8.dp), enlarged = if (lifted) 1.14f else 1.06f).fillMaxWidth().aspectRatio(if (logo) 16f / 9f else 2f / 3f).clip(RoundedCornerShape(8.dp))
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
                Icon(if (movable) Icons.Default.OpenWith else Icons.Default.Star, null, Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp),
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
