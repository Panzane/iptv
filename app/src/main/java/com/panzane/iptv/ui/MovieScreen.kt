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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.Entry

/** A movie's page: picture, name, description, play button, then similar movies of the playlist. */
@Composable
fun MovieScreen(entryId: Int, onBack: () -> Unit, onPlay: (Entry) -> Unit, onOpenMovie: (Entry) -> Unit) {
    val app = LocalContext.current.app
    val repo = app.repository
    val favs by repo.favorites.collectAsState()
    val played by repo.played.collectAsState()
    val entry = repo.library.entry(entryId)
    val info = rememberTitleInfo(entry?.let(app.titles::query))
    val titles by app.titles.titles.collectAsState()
    val similar by produceState(emptyList<Entry>(), info, titles) { value = info?.let { app.titles.similarMovies(it) }.orEmpty() }
    val scroll = rememberScrollState()
    val focusPlay = remember { mutableStateOf(true) }

    TitlePage(entry?.url, { scroll.value }, onBack) { padding ->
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
            if (similar.isNotEmpty()) {
                val side = if (isWideScreen()) 48.dp else 16.dp
                Text("Films similaires", Modifier.padding(start = side, top = 8.dp), style = MaterialTheme.typography.titleLarge)
                LazyRow(contentPadding = PaddingValues(horizontal = side, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(similar, key = { it.id }) { e ->
                        val i = titles[app.titles.query(e).key]
                        Box(Modifier.width(120.dp)) {
                            PosterCard(i?.title ?: e.name, posters(i, e.logo), e.url in favs, rating = i?.rating,
                                onClick = { onOpenMovie(e) }, onLongClick = { repo.toggleFavorite(e.url) })
                        }
                    }
                }
            }
        }
    }
}
