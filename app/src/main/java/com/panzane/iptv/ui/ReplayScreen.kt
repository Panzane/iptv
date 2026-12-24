package com.panzane.iptv.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.LibraryState
import com.panzane.iptv.data.Programme
import com.panzane.iptv.data.ReplayChannel
import com.panzane.iptv.data.ReplayState
import com.panzane.iptv.data.replayDays
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY_LABEL = DateTimeFormatter.ofPattern("EEE d MMM", Locale.FRENCH)
private val HOUR_LABEL = DateTimeFormatter.ofPattern("HH:mm")

/** The past programmes of a channel: its days, today first, then what was on that day. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplayScreen(channelId: Int, onBack: () -> Unit, onPlay: (Entry) -> Unit) {
    val app = LocalContext.current.app
    val state by app.replay.state.collectAsState()
    val library = (app.repository.state.collectAsState().value as? LibraryState.Ready)?.library
    LaunchedEffect(library) { if (library != null) app.replay.load(library) }
    val channel = (state as? ReplayState.Ready)?.channels?.find { it.entry.id == channelId }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(channel?.entry?.name ?: "Replay", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") } },
                actions = { CastButton() },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (channel != null) Programmes(channel, onPlay)
            else if (state is ReplayState.Loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else ReplayMessage("Replay indisponible pour cette chaîne")
        }
    }
}

@Composable
private fun Programmes(channel: ReplayChannel, onPlay: (Entry) -> Unit) {
    val replay = LocalContext.current.app.replay
    var programmes by remember(channel) { mutableStateOf(replay.knownProgrammes(channel)) }
    var error by remember(channel) { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(channel, attempt) {
        if (programmes != null) return@LaunchedEffect
        error = null
        try {
            programmes = replay.programmes(channel)
        } catch (e: IOException) {
            error = "Programmes indisponibles : ${e.message}"
        }
    }
    val all = programmes
    if (all == null) {
        if (error != null) ReplayMessage(error!!) { attempt++ }
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    val zone = remember { ZoneId.systemDefault() }
    val today = remember(all) { LocalDate.now(zone) }
    val days = remember(all) { replayDays(all, today, zone) }
    var chosen by rememberSaveable { mutableStateOf<Long?>(null) }
    val day = days.find { it.toEpochDay() == chosen } ?: today
    val shown = remember(all, day) { all.filter { it.day(zone) == day } }
    val returnFocus = rememberReturnFocus()
    val input = LocalInputModeManager.current
    val firstDay = remember { FocusRequester() }
    var arrived by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!arrived && input.inputMode == InputMode.Keyboard) runCatching { firstDay.requestFocus() }
        arrived = true
    }
    Column {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(days, key = { it.toEpochDay() }) { d ->
                FilterChip(
                    selected = d == day, onClick = { chosen = d.toEpochDay() }, label = { Text(dayLabel(d, today)) },
                    modifier = if (d == today) Modifier.focusRequester(firstDay) else Modifier,
                )
            }
        }
        if (shown.isEmpty()) ReplayMessage("Rien à revoir pour l'instant aujourd'hui")
        else key(day) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                items(shown, key = { it.start }) { p ->
                    ProgrammeRow(p, zone, returnFocus.modifier("${p.start}")) {
                        replay.open(channel, p)?.let { returnFocus.open("${p.start}"); onPlay(it) }
                    }
                }
            }
        }
    }
}

private fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Aujourd'hui"
    today.minusDays(1) -> "Hier"
    else -> DAY_LABEL.format(day).replaceFirstChar { it.uppercase() }
}

@Composable
private fun ProgrammeRow(p: Programme, zone: ZoneId, modifier: Modifier, onClick: () -> Unit) {
    fun hour(seconds: Long) = HOUR_LABEL.format(Instant.ofEpochSecond(seconds).atZone(zone))
    NoFocusVeil {
        Row(
            modifier.fillMaxWidth().focusFrame(RoundedCornerShape(8.dp), enlarged = 1f).clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 12.dp),
        ) {
            Text(hour(p.start), Modifier.width(64.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(p.title.ifEmpty { "De ${hour(p.start)} à ${hour(p.stop)}" }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium)
                if (p.title.isNotEmpty()) Text("${(p.stop - p.start) / 60} min", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (p.description.isNotEmpty()) Text(p.description, Modifier.padding(top = 2.dp), maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun ReplayMessage(text: String, onRetry: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (onRetry != null) Button(onClick = onRetry) { Text("Réessayer") }
    }
}
