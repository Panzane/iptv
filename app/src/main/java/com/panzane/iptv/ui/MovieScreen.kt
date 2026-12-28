package com.panzane.iptv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.DISMISSED
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.isFavorite
import com.panzane.iptv.data.versionLabels

/** A movie's page: picture, name, description, play button, then similar movies of the playlist. */
@Composable
fun MovieScreen(entryId: Int, onBack: () -> Unit, onPlay: (Entry) -> Unit, onOpenMovie: (Entry) -> Unit) {
    val app = LocalContext.current.app
    val repo = app.repository
    val favs by repo.favorites.collectAsState()
    val played by repo.played.collectAsState()
    val opened = repo.library.entry(entryId)
    val movieVersions by app.titles.movieVersions.collectAsState()
    val versions = opened?.let { movieVersions?.of(it) ?: listOf(it) }.orEmpty()
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    // The one that was started, unless another one is chosen
    val entry = versions.find { it.url == chosen }
        ?: versions.filter { (played[it.url] ?: DISMISSED) != DISMISSED }.maxByOrNull { played.getValue(it.url) } ?: opened
    val info = rememberTitleInfo(entry?.let(app.titles::query))
    val titles by app.titles.titles.collectAsState()
    val similar by produceState(emptyList<Entry>(), info, titles) { value = info?.let { app.titles.similarMovies(it) }.orEmpty() }
    val scroll = rememberScrollState()
    val focusPlay = remember { mutableStateOf(true) }

    TitlePage(entry?.let { versions.any { it.url in favs } }, { entry?.let(repo::toggleFavorite) }, { scroll.value }, onBack) { padding ->
        if (entry == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { Text("Film introuvable") }
            return@TitlePage
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val resume = remember(played[entry.url]) { repo.resumePosition(entry.url) } // may come from another device
            TitleHeader(
                name = app.titles.query(entry).names.first(), info = info, playlistImage = entry.logo, placeholder = Icons.Default.Movie,
                // Tells the language and quality, and shows a wrong match
                details = "${entry.name} · ${entry.group}",
                playLabel = if (resume > 0) "Reprendre à ${formatDuration(resume)}" else "Regarder",
                focusPlay = focusPlay,
                onPlay = { onPlay(entry) },
            )
            val side = if (isWideScreen()) 48.dp else 16.dp
            if (versions.size > 1) {
                val labels = remember(versions) { versionLabels(versions, app.titles::query) }
                LazyRow(
                    contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    item { Text("Version", style = MaterialTheme.typography.titleMedium) }
                    itemsIndexed(versions) { i, version ->
                        FilterChip(selected = version.url == entry.url, onClick = { chosen = version.url }, label = { Text(labels[i]) })
                    }
                }
            }
            if (similar.isNotEmpty()) {
                Text("Films similaires", Modifier.padding(start = side, top = 8.dp), style = MaterialTheme.typography.titleLarge)
                LazyRow(contentPadding = PaddingValues(horizontal = side, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(similar, key = { it.id }) { e ->
                        val i = titles[app.titles.query(e).key]
                        Box(Modifier.width(120.dp)) {
                            PosterCard(i?.title ?: e.name, posters(i, e.logo), movieVersions.isFavorite(e, favs), rating = i?.rating,
                                onClick = { onOpenMovie(e) }, onLongClick = { repo.toggleFavorite(e) })
                        }
                    }
                }
            }
        }
    }
}
