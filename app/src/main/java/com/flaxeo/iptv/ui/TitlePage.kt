package com.flaxeo.iptv.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flaxeo.iptv.app
import com.flaxeo.iptv.data.TitleInfo

/** The frame of a movie's or show's page: the buttons are over the picture, then on a bar once the text [scrolled] under them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TitlePage(favoriteKey: String?, scrolled: () -> Int, onBack: () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    val repo = LocalContext.current.app.repository
    val favs by repo.favorites.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") } },
                actions = {
                    if (favoriteKey != null) {
                        val fav = favoriteKey in favs
                        IconButton(onClick = { repo.toggleFavorite(favoriteKey) }) {
                            Icon(if (fav) Icons.Default.Star else Icons.Default.StarBorder, "Favori",
                                tint = if (fav) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    CastButton()
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background.copy(alpha = (scrolled() / 400f).coerceAtMost(1f)),
                ),
            )
        },
        content = content,
    )
}

/** Picture with the name over it, facts, description and play button. [details] is the playlist's own title and group. */
@Composable
fun TitleHeader(
    name: String, info: TitleInfo?, playlistImage: String?, placeholder: ImageVector, details: String,
    playLabel: String, onPlay: () -> Unit,
) {
    val background = MaterialTheme.colorScheme.background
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
        }
        if (info?.overview != null) {
            var expanded by rememberSaveable { mutableStateOf(false) }
            Text(
                info.overview,
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 16.dp).animateContentSize(),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = if (expanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
            )
        }
        Button(onClick = onPlay, Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(56.dp), shape = RoundedCornerShape(12.dp)) {
            Icon(Icons.Default.PlayArrow, null, Modifier.size(28.dp))
            Spacer(Modifier.width(8.dp))
            Text(playLabel, style = MaterialTheme.typography.titleMedium)
        }
    }
}
