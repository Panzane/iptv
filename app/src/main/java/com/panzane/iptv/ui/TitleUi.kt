package com.panzane.iptv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.panzane.iptv.app
import com.panzane.iptv.data.IndexState
import com.panzane.iptv.data.Rating
import com.panzane.iptv.data.TitleInfo
import com.panzane.iptv.data.TitleQuery
import com.panzane.iptv.data.TitleRepository
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

/** What is known about a title, looked up now if it hasn't been yet. */
@Composable
fun rememberTitleInfo(query: TitleQuery?): TitleInfo? {
    val repo = LocalContext.current.app.titles
    val titles by repo.titles.collectAsState()
    LaunchedEffect(query) { if (query != null) repo.lookUp(query) }
    return query?.let { titles[it.key] }?.takeIf { it.found }
}

/** The names of the episodes of a season, by number, looked up now if they haven't been yet. */
@Composable
fun rememberEpisodeNames(showId: Int?, season: Int): Map<Int, String> {
    val repo = LocalContext.current.app.titles
    var names by remember(showId, season) { mutableStateOf(showId?.let { repo.knownEpisodeNames(it, season) }.orEmpty()) }
    LaunchedEffect(showId, season) { if (showId != null) names = repo.episodeNames(showId, season) }
    return names
}

/** TMDB's poster, then the playlist's: many of those are dead links. */
fun posters(info: TitleInfo?, fromPlaylist: String?): List<String> = listOfNotNull(info?.poster, fromPlaylist)

/** Shows the first of [urls] that loads. */
@Composable
fun FirstImage(urls: List<String>, modifier: Modifier, contentScale: ContentScale, onSuccess: () -> Unit = {}) {
    var index by remember(urls) { mutableIntStateOf(0) }
    val url = urls.getOrNull(index) ?: return
    AsyncImage(url, null, modifier, contentScale = contentScale, onSuccess = { onSuccess() }, onError = { index++ })
}

private fun Rating.format() = String.format(Locale.FRANCE, "%.1f", value)

@Composable
fun RatingBadge(rating: Rating, modifier: Modifier = Modifier) {
    Row(
        modifier.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Star, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.width(3.dp))
        Text(rating.format(), style = MaterialTheme.typography.labelSmall, color = Color.White)
    }
}

/** `2010 · 2 h 28 · Action, Science-Fiction`, then the rating and where it comes from. */
@Composable
fun TitleFacts(info: TitleInfo) {
    val runtime = info.runtimeMinutes?.let { if (it >= 60) "%d h %02d".format(it / 60, it % 60) else "$it min" }
    val facts = listOfNotNull(info.year?.toString(), runtime, info.genres.joinToString().ifEmpty { null })
    if (facts.isNotEmpty()) {
        Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val rating = info.rating ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Star, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.width(4.dp))
        Text("${rating.format()}/10", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(8.dp))
        val votes = NumberFormat.getIntegerInstance(Locale.FRANCE).format(rating.votes)
        Text("${if (info.imdbRating != null) "IMDb" else "TMDB"} · $votes votes", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The settings card: TMDB key, progress of the background lookup, and the credits both sources require. */
@Composable
fun TitleSettings() {
    val repo = LocalContext.current.app.titles
    val key by repo.apiKey.collectAsState()
    val state by repo.indexState.collectAsState()
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current
    var input by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Notes et descriptions", style = MaterialTheme.typography.titleSmall)
            if (key == null) {
                Text(
                    "Affiche la note IMDb, la description et le genre des films et séries, et permet de les trier. " +
                        "Il faut une clé TMDB, gratuite pour un usage personnel.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { runCatching { links.openUri("https://www.themoviedb.org/settings/api") } }) {
                    Text("Obtenir une clé sur themoviedb.org")
                }
                RemoteField { readOnly, modifier ->
                    OutlinedTextField(input, { input = it.trim(); error = null }, label = { Text("Clé d'API ou jeton TMDB") },
                        singleLine = true, isError = error != null, supportingText = error?.let { { Text(it) } },
                        readOnly = readOnly, modifier = modifier.fillMaxWidth())
                }
                Button(
                    onClick = {
                        checking = true
                        scope.launch {
                            error = repo.setApiKey(input)
                            checking = false
                            if (error == null) input = ""
                        }
                    },
                    enabled = !checking && input.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (checking) "Vérification…" else "Activer") }
            } else {
                when (val s = state) {
                    IndexState.Idle -> Text("Activées", style = MaterialTheme.typography.bodyMedium)
                    is IndexState.Running -> {
                        Text("Analyse de la playlist : ${s.done} / ${s.total} titres", style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { if (s.total == 0) 0f else s.done.toFloat() / s.total }, Modifier.fillMaxWidth())
                    }
                    is IndexState.WaitingForWifi -> {
                        Text("${s.remaining} titres à analyser, en attente du Wi-Fi", style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = repo::startIndexing) { Text("Analyser en données mobiles") }
                    }
                    is IndexState.Failed -> {
                        Text(s.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = repo::startIndexing) { Text("Réessayer") }
                    }
                }
                if (key != TitleRepository.BUILT_IN_KEY) TextButton(onClick = repo::removeApiKey) { Text("Retirer la clé TMDB") }
            }
            Text(
                "This product uses the TMDB API but is not endorsed or certified by TMDB.\n" +
                    "Information courtesy of IMDb (https://www.imdb.com). Used with permission.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
