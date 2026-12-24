package com.panzane.iptv.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.panzane.iptv.app
import com.panzane.iptv.cast.DeviceKind

/** Cast icon: opens the device picker, or the "connected to X" dialog. */
@Composable
fun CastButton(tint: Color = MaterialTheme.colorScheme.onSurface) {
    val hub = LocalContext.current.app.castHub
    val connected by hub.connected.collectAsState()
    val connecting by hub.connecting.collectAsState()
    var open by remember { mutableStateOf(false) }

    // The "casting" notification (with its stop button) needs a permission. Casting works without it.
    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(connected) {
        if (connected?.kind == DeviceKind.DLNA && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    IconButton(onClick = { open = true }) {
        when {
            connecting != null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = tint)
            connected != null -> Icon(Icons.Default.CastConnected, "Diffusion en cours", tint = MaterialTheme.colorScheme.primary)
            else -> Icon(Icons.Default.Cast, "Caster sur la TV", tint = tint)
        }
    }
    if (open) {
        val device = connected
        if (device != null) {
            AlertDialog(
                onDismissRequest = { open = false },
                icon = { Icon(Icons.Default.CastConnected, null) },
                title = { Text(device.name) },
                text = { Text(if (device.kind == DeviceKind.CHROMECAST) "Connecté via Google Cast" else "Connecté via DLNA") },
                confirmButton = { TextButton(onClick = { hub.disconnect(); open = false }) { Text("Déconnecter") } },
                dismissButton = { TextButton(onClick = { open = false }) { Text("Fermer") } },
            )
        } else {
            DevicePickerDialog(onDismiss = { open = false })
        }
    }
}

@Composable
private fun DevicePickerDialog(onDismiss: () -> Unit) {
    val hub = LocalContext.current.app.castHub
    val devices by hub.devices.collectAsState()
    val connected by hub.connected.collectAsState()
    var searchedLong by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        hub.startDiscovery()
        onDispose { hub.stopDiscovery() }
    }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(8000)
        searchedLong = true
    }
    LaunchedEffect(connected) { if (connected != null) onDismiss() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Caster sur…") },
        text = {
            Column {
                if (!searchedLong) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))
                if (devices.isEmpty()) {
                    Text(
                        if (searchedLong) "Aucune TV trouvée. Vérifie que le téléphone et la TV sont sur le même Wi-Fi, " +
                            "et que la TV est allumée (option DLNA / partage multimédia activée)."
                        else "Recherche des TV sur le Wi-Fi…",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(devices, key = { it.id }) { d ->
                        Row(
                            Modifier.fillMaxWidth().clickable { hub.connect(d); if (d.kind == DeviceKind.DLNA) onDismiss() }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(if (d.kind == DeviceKind.CHROMECAST) Icons.Default.Cast else Icons.Default.Tv, null)
                            Spacer(Modifier.width(16.dp))
                            Column {
                                Text(d.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    if (d.kind == DeviceKind.CHROMECAST) "Google Cast" else "DLNA / UPnP",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Small "now playing on the TV" bar shown above the bottom navigation. */
@Composable
fun MiniRemoteBar(onOpen: () -> Unit) {
    val hub = LocalContext.current.app.castHub
    val connected by hub.connected.collectAsState()
    val remote by hub.remote.collectAsState()
    val device = connected ?: return
    val title = remote.title ?: return

    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column {
            if (!remote.isLive && remote.durationMs > 0) {
                LinearProgressIndicator(
                    progress = { (remote.positionMs.toFloat() / remote.durationMs).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                )
            }
            Row(
                Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Default.CastConnected, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    Text(device.name, maxLines = 1, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = hub::togglePause) {
                    Icon(if (remote.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Lecture/pause")
                }
                IconButton(onClick = hub::stopMedia) { Icon(Icons.Default.Stop, "Arrêter") }
            }
        }
    }
}
