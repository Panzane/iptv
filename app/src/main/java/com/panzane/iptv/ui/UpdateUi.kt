package com.panzane.iptv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import com.panzane.iptv.BuildConfig
import com.panzane.iptv.app

/** Offers the new version, if there is one. Only shown on the home screen, never over a video. */
@Composable
fun UpdateDialog() {
    val updater = LocalContext.current.app.updater
    val state by updater.state.collectAsState()
    val release = state.available ?: return
    if (state.postponed) return
    val progress = state.progress
    AlertDialog(
        onDismissRequest = { if (progress == null) updater.postpone() },
        title = { Text("Nouvelle version ${release.version}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Tu as la version ${BuildConfig.VERSION_NAME}. Ta playlist et tes favoris sont conservés.")
                if (progress != null) DownloadProgress(progress)
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (progress == null) {
                val requester = remember { FocusRequester() }
                val input = LocalInputModeManager.current
                LaunchedEffect(Unit) { if (input.inputMode == InputMode.Keyboard) runCatching { requester.requestFocus() } }
                Button(updater::install, Modifier.focusRequester(requester).focusFrame(ButtonDefaults.shape)) { Text("Mettre à jour") }
            }
        },
        dismissButton = {
            if (progress == null) TextButton(updater::postpone) { Text("Plus tard") }
            else TextButton(updater::cancel) { Text("Annuler") }
        },
    )
}

/** Installed version and search for a new one, in the settings. */
@Composable
fun UpdateSettings() {
    val updater = LocalContext.current.app.updater
    val state by updater.state.collectAsState()
    val release = state.available
    val progress = state.progress
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Mises à jour", style = MaterialTheme.typography.titleSmall)
            Text(
                "Version ${BuildConfig.VERSION_NAME}" + when {
                    release != null -> " · la ${release.version} est disponible"
                    state.upToDate -> " · à jour"
                    else -> ""
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            when {
                progress != null -> {
                    DownloadProgress(progress)
                    TextButton(updater::cancel) { Text("Annuler") }
                }
                release != null -> TextButton(updater::install) { Text("Mettre à jour") }
                else -> TextButton({ updater.check() }, enabled = !state.checking) {
                    Text(if (state.checking) "Recherche…" else "Rechercher une mise à jour")
                }
            }
        }
    }
}

@Composable
private fun DownloadProgress(progress: Float) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Téléchargement… ${(progress * 100).toInt()} %", style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
    }
}
