package com.panzane.iptv.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.TitleInfo

/** The frame of a movie's or show's page: the buttons are over the picture, then on a bar once the text [scrolled] under them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TitlePage(
    /** Null when there is nothing to add to the favorites. */
    favorite: Boolean?, onToggleFavorite: () -> Unit,
    scrolled: () -> Int, onBack: () -> Unit, content: @Composable (PaddingValues) -> Unit,
) {
    // The content goes under the bar: the remote doesn't find it below the buttons by itself
    val below = remember { FocusRequester() }
    Scaffold(
        topBar = {
            TopAppBar(
                modifier = Modifier.focusProperties { down = below },
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") } },
                actions = {
                    if (favorite != null) {
                        IconButton(onClick = onToggleFavorite) {
                            Icon(if (favorite) Icons.Default.Star else Icons.Default.StarBorder, "Favori",
                                tint = if (favorite) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    CastButton()
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background.copy(alpha = (scrolled() / 400f).coerceAtMost(1f)),
                ),
            )
        },
        content = { padding -> Box(Modifier.focusRequester(below).focusGroup()) { content(padding) } },
    )
}

/** Picture with the name over it, facts, description and play button. [details] is the playlist's own title and group, [news] about its next episodes. */
@Composable
fun TitleHeader(
    name: String, info: TitleInfo?, playlistImage: String?, placeholder: ImageVector, details: String,
    playLabel: String, focusPlay: MutableState<Boolean>, onPlay: () -> Unit, news: List<String> = emptyList(),
) {
    val background = MaterialTheme.colorScheme.background
    if (isWideScreen()) {
        WideTitleHeader(name, info, playlistImage, details, playLabel, focusPlay, onPlay, news)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Icon(placeholder, null, Modifier.size(64.dp).align(Alignment.Center), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            FirstImage(listOfNotNull(info?.backdrop) + posters(info, playlistImage), Modifier.fillMaxSize(), ContentScale.Crop)
            // Keeps the buttons and the name readable on any picture
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to background.copy(alpha = 0.7f), 0.32f to background.copy(alpha = 0.5f), 0.5f to Color.Transparent, 0.98f to background)
            ))
            Text(
                info?.title ?: name,
                Modifier.align(Alignment.BottomStart).padding(horizontal = 16.dp),
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (info != null) TitleFacts(info)
            Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            News(news)
        }
        if (info?.overview != null) Overview(info.overview, 5, Modifier.padding(horizontal = 16.dp))
        PlayButton(playLabel, focusPlay, Modifier.fillMaxWidth().padding(horizontal = 16.dp), onPlay)
    }
}

/** On a wide screen everything fits without scrolling: the text on the left, over the picture's darkened side. */
@Composable
private fun WideTitleHeader(
    name: String, info: TitleInfo?, playlistImage: String?, details: String,
    playLabel: String, focusPlay: MutableState<Boolean>, onPlay: () -> Unit, news: List<String>,
) {
    val background = MaterialTheme.colorScheme.background
    val height = LocalConfiguration.current.screenHeightDp.dp * 0.8f
    Box(Modifier.fillMaxWidth().heightIn(min = height)) {
        Box(Modifier.align(Alignment.TopEnd).height(height).aspectRatio(16f / 9f, matchHeightConstraintsFirst = true)) {
            FirstImage(listOfNotNull(info?.backdrop) + posters(info, playlistImage), Modifier.fillMaxSize(), ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to background, 0.6f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to background.copy(alpha = 0.6f), 0.3f to Color.Transparent, 0.6f to Color.Transparent, 1f to background)
            ))
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth(0.55f).padding(start = 48.dp, top = 72.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(info?.title ?: name, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (info != null) TitleFacts(info)
            Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            News(news)
            if (info?.overview != null) Overview(info.overview, 4)
            PlayButton(playLabel, focusPlay, Modifier.widthIn(min = 280.dp), onPlay)
        }
    }
}

@Composable
private fun News(lines: List<String>) {
    if (lines.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.Event, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Column { lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) } }
    }
}

@Composable
private fun Overview(text: String, lines: Int, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Text(
        text,
        Modifier.fillMaxWidth().clickable { expanded = !expanded }.then(modifier).animateContentSize(),
        style = MaterialTheme.typography.bodyLarge,
        maxLines = if (expanded) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis,
    )
}

/** Selected as soon as the page opens when a remote is used; [focusPlay] is then set to false. */
@Composable
private fun PlayButton(label: String, focusPlay: MutableState<Boolean>, modifier: Modifier, onClick: () -> Unit) {
    val requester = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(Unit) {
        if (focusPlay.value && input.inputMode == InputMode.Keyboard) runCatching { requester.requestFocus() }
        focusPlay.value = false
    }
    val shape = RoundedCornerShape(12.dp)
    NoFocusVeil { Button(onClick, modifier.height(56.dp).focusRequester(requester).focusFrame(shape), shape = shape) {
        Icon(Icons.Default.PlayArrow, null, Modifier.size(28.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.titleMedium)
    } }
}
