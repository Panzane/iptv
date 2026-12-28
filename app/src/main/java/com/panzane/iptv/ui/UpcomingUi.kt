package com.panzane.iptv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.EpisodeRelease
import com.panzane.iptv.data.SearchKey
import com.panzane.iptv.data.SearchText
import com.panzane.iptv.data.Series
import com.panzane.iptv.data.dayName
import com.panzane.iptv.data.releases
import java.time.LocalDate

/** The episodes of the [favorites] that just came out, then those to come, day by day. */
@Composable
fun UpcomingEpisodes(favorites: List<Series>, query: String, returnFocus: ReturnFocus, onOpen: (Series) -> Unit) {
    val app = LocalContext.current.app
    val titles by app.titles.titles.collectAsState()
    val schedules by app.titles.schedules.collectAsState()
    val watched by app.repository.watched.collectAsState()
    val shows = remember(favorites, query) {
        val search = query.takeIf { it.isNotBlank() }?.let(::SearchText)
        favorites.filter { search == null || SearchKey(it.name).matches(search) }
    }
    // The copies of a show in several languages have the same episodes
    val byId = remember(shows, titles) {
        shows.mapNotNull { s -> titles[app.titles.query(s).key]?.tmdbId?.let { it to s } }.groupBy({ it.first }, { it.second })
    }
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(favorites) { favorites.forEach { app.titles.lookUp(app.titles.query(it)) } }
    LaunchedEffect(byId.keys, attempt) {
        loading = true
        failed = !app.titles.refreshSchedules(byId.keys)
        loading = false
    }

    val today = LocalDate.now()
    val releases = remember(byId, schedules, watched, today) {
        byId.flatMap { (id, copies) -> schedules[id]?.releases(copies, watched, today).orEmpty() }
    }
    val (out, toCome) = releases.partition { it.isOut(today) }
    val waiting = shows.filter { s -> releases.none { it.date >= today && s in byId.values.first { copies -> it.show in copies } } }
        .map { titles[app.titles.query(it).key]?.title ?: it.name }.distinct().sorted()
    fun title(show: Series) = titles[app.titles.query(show).key]?.title ?: show.name

    when {
        favorites.isEmpty() -> return ReplayMessage("Ajoute des séries à tes favoris pour voir ici leurs prochains épisodes.\nPour cela, fais un appui long sur une série.")
        shows.isEmpty() -> return ReplayMessage("Aucun résultat")
        releases.isEmpty() && loading -> return Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        releases.isEmpty() && failed -> return ReplayMessage("Les dates de sortie sont indisponibles pour l'instant") { attempt++ }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
        fun LazyListScope.section(name: String, shown: List<EpisodeRelease>, day: Boolean) {
            item(name) { Text(name, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium) }
            items(shown.sortedBy { title(it.show) }.let { if (day) it.sortedByDescending(EpisodeRelease::date) else it },
                key = { "${it.date}:${it.episodes.first().season}:${it.show.name}" }) { release ->
                val key = "$UPCOMING${release.date}:${release.episodes.first().season}:${release.show.name}"
                val info = titles[app.titles.query(release.show).key]
                ReleaseRow(release, title(release.show), posters(info, release.show.poster), if (day) dayName(release.date, today) else null,
                    release.date <= today, returnFocus.modifier(key)) { returnFocus.open(key); onOpen(release.show) }
            }
        }
        if (out.isNotEmpty()) section("Sortis récemment", out, day = true)
        toCome.groupBy { it.date }.toSortedMap().forEach { (date, shown) ->
            section(dayName(date, today).replaceFirstChar { it.uppercase() }, shown, day = false)
        }
        if (waiting.isNotEmpty() && !loading) item("waiting") {
            Column(Modifier.padding(12.dp)) {
                Text("Sans date annoncée", style = MaterialTheme.typography.titleMedium)
                Text(waiting.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** [day]: said here when it isn't above. */
@Composable
private fun ReleaseRow(
    release: EpisodeRelease, title: String, images: List<String>, day: String?, tellIfPresent: Boolean, modifier: Modifier, onClick: () -> Unit,
) {
    val dimmed = MaterialTheme.colorScheme.onSurfaceVariant
    NoFocusVeil {
        Row(
            modifier.fillMaxWidth().focusFrame(RoundedCornerShape(8.dp), enlarged = 1f).clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(48.dp, 72.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                FirstImage(images, Modifier.fillMaxSize(), ContentScale.Crop)
            }
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                val name = release.episodes.singleOrNull()?.name
                Text(listOfNotNull(release.label, name).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = dimmed)
                val present = when (release.inPlaylist) {
                    0 -> "pas encore dans la playlist"
                    release.episodes.size -> "dans la playlist"
                    else -> "${release.inPlaylist} sur ${release.episodes.size} dans la playlist"
                }
                val status = listOfNotNull(day, present.takeIf { tellIfPresent }).joinToString(" · ")
                if (status.isNotEmpty()) Text(status.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodySmall,
                    color = if (release.inPlaylist > 0) MaterialTheme.colorScheme.primary else dimmed)
            }
        }
    }
}
