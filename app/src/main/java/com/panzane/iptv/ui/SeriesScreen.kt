package com.panzane.iptv.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab as TabButton
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.Series
import com.panzane.iptv.data.news
import com.panzane.iptv.data.nextEpisode
import com.panzane.iptv.data.seriesKey
import java.time.LocalDate

/** A show's page: like a movie's, with its episodes and similar shows of the playlist in two tabs. */
@Composable
fun SeriesScreen(name: String, onBack: () -> Unit, onPlay: (Entry) -> Unit, onOpenSeries: (Series) -> Unit) {
    val app = LocalContext.current.app
    val repo = app.repository
    val favs by repo.favorites.collectAsState()
    val watched by repo.watched.collectAsState()
    val series = repo.library.series(name)
    val info = rememberTitleInfo(series?.let(app.titles::query))
    val titles by app.titles.titles.collectAsState()
    val similar by produceState(emptyList<Series>(), info, titles) { value = info?.let { app.titles.similarSeries(it) }.orEmpty() }
    val schedules by app.titles.schedules.collectAsState()
    LaunchedEffect(info?.tmdbId) { info?.tmdbId?.let { app.titles.refreshSchedules(listOf(it)) } }
    val list = rememberLazyListState()
    val focusPlay = remember { mutableStateOf(true) }
    val columns = if (isWideScreen()) 6 else 3

    TitlePage(
        series?.let { seriesKey(it) in favs }, { series?.let { repo.toggleFavorite(seriesKey(it)) } },
        { if (list.firstVisibleItemIndex > 0) Int.MAX_VALUE else list.firstVisibleItemScrollOffset },
        onBack,
    ) { padding ->
        if (series == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { Text("Série introuvable") }
            return@TitlePage
        }
        val next = series.nextEpisode(watched, repo::resumePosition)
        val seasons = series.seasons.keys.toList()
        var season by rememberSaveable(name) { mutableIntStateOf(next.season ?: 1) }
        var showSimilar by rememberSaveable(name) { mutableStateOf(false) }
        val episodes = series.seasons[season].orEmpty()
        val names = rememberEpisodeNames(info?.tmdbId, season)

        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp)) {
            item {
                val resume = repo.resumePosition(next.url)
                val episode = next.episode?.let { "S%02d E%02d".format(next.season ?: 1, it) }
                TitleHeader(
                    name = app.titles.query(series).names.first(), info = info, playlistImage = series.poster,
                    placeholder = Icons.Default.VideoLibrary,
                    // Tells the language and quality, and shows a wrong match
                    details = "${series.name} · ${series.group}\n${seasons.size} saison${if (seasons.size > 1) "s" else ""} · " +
                        "${series.episodes.size} épisode${if (series.episodes.size > 1) "s" else ""}" +
                        series.episodes.count { it.url in watched }.let { if (it > 0) " · $it vu${if (it > 1) "s" else ""}" else "" },
                    playLabel = listOfNotNull(
                        if (resume > 0) "Reprendre" else "Regarder", episode, if (resume > 0) "à ${formatDuration(resume)}" else null,
                    ).joinToString(" "),
                    focusPlay = focusPlay,
                    onPlay = { onPlay(next) },
                    news = info?.tmdbId?.let(schedules::get)?.news(series, watched, LocalDate.now()).orEmpty(),
                )
            }
            if (similar.isNotEmpty()) {
                item {
                    TabRow(if (showSimilar) 1 else 0, Modifier.padding(top = 12.dp, bottom = 8.dp)) {
                        TabButton(!showSimilar, onClick = { showSimilar = false }, text = { Text("Épisodes") })
                        TabButton(showSimilar, onClick = { showSimilar = true }, text = { Text("Séries similaires") })
                    }
                }
            }
            if (showSimilar && similar.isNotEmpty()) {
                items(similar.chunked(columns), key = { row -> "similar:" + row.first().name }) { row ->
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { s ->
                            val i = titles[app.titles.query(s).key]
                            Box(Modifier.weight(1f)) {
                                PosterCard(i?.title ?: s.name, posters(i, s.poster), seriesKey(s) in favs, rating = i?.rating,
                                    onClick = { onOpenSeries(s) }, onLongClick = { repo.toggleFavorite(seriesKey(s)) })
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                return@LazyColumn
            }
            if (seasons.size > 1) {
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        state = rememberLazyListState(seasons.indexOf(season).coerceAtLeast(0)),
                    ) {
                        items(seasons) { s ->
                            val seen = series.seasons.getValue(s).all { it.url in watched }
                            FilterChip(selected = s == season, onClick = { season = s }, label = { Text("Saison $s") },
                                trailingIcon = if (seen) ({ Icon(Icons.Default.Check, "Vue", Modifier.size(18.dp)) }) else null)
                        }
                    }
                }
            }
            items(episodes, key = { it.id }) { ep ->
                EpisodeRow(
                    ep, name = names[ep.episode], watched = ep.url in watched, resume = repo.resumePosition(ep.url),
                    onPlay = { onPlay(ep) },
                    onSetWatched = { repo.setWatched(listOf(ep), it) },
                    onWatchedUpToHere = { repo.setWatched(series.episodes.takeWhile { it.id != ep.id } + ep, true) },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeRow(
    ep: Entry, name: String?, watched: Boolean, resume: Long, onPlay: () -> Unit, onSetWatched: (Boolean) -> Unit, onWatchedUpToHere: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val dimmed = MaterialTheme.colorScheme.onSurfaceVariant
    // The menu is beside the clickable part, not inside: the remote couldn't select it
    Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Row(
        Modifier.weight(1f).focusFrame(RoundedCornerShape(8.dp), enlarged = 1f)
            .combinedClickable(onClick = onPlay, onLongClick = { menuOpen = true })
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (watched) Icons.Default.CheckCircle else Icons.Default.PlayCircle, if (watched) "Vu" else null,
            tint = if (watched) dimmed else MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(ep.episode?.let { if (name != null) "$it. $name" else "Épisode $it" } ?: ep.name, style = MaterialTheme.typography.bodyLarge,
                color = if (watched) dimmed else MaterialTheme.colorScheme.onSurface)
            if (ep.episode != null) {
                Text(ep.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = dimmed)
            }
            if (resume > 0) {
                Text("Reprendre à ${formatDuration(resume)}", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
            }
        }
    }
        Box {
            IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, "Options de l'épisode", tint = dimmed) }
            DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(if (watched) "Marquer comme non vu" else "Marquer comme vu") },
                    onClick = { menuOpen = false; onSetWatched(!watched) },
                )
                DropdownMenuItem(text = { Text("Tout marquer comme vu jusqu'ici") }, onClick = { menuOpen = false; onWatchedUpToHere() })
            }
        }
    }
}
