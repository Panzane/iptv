package com.panzane.iptv.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.LibraryState
import kotlinx.coroutines.launch

/** The playlist: the first screen as long as there is none ([onBack] is null), then a page of the settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(onDone: () -> Unit, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val repo = context.app.repository
    val state by repo.state.collectAsState()
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf(repo.sourceUrl.orEmpty()) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var showXtream by rememberSaveable { mutableStateOf(false) }
    var server by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var pass by rememberSaveable { mutableStateOf("") }
    var hls by rememberSaveable { mutableStateOf(true) }
    var changing by rememberSaveable { mutableStateOf(false) }
    val loading = state is LibraryState.Loading
    val current = repo.sourceLabel?.takeIf { onBack != null && (state is LibraryState.Ready || loading) }

    LaunchedEffect(state, submitted) {
        if (submitted && state is LibraryState.Ready) {
            submitted = false
            onDone()
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            submitted = true
            scope.launch { repo.importFromFile(uri, name) }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Playlist") },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).firstFocus(current == null).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (current != null) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Playlist actuelle", style = MaterialTheme.typography.titleSmall)
                        Text(current, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        (state as? LibraryState.Ready)?.library?.let { Text(it.summary(), style = MaterialTheme.typography.bodyMedium) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (repo.sourceUrl != null) {
                                TextButton(onClick = { if (!loading) scope.launch { context.app.replay.forget(); repo.refresh() } }) {
                                    Icon(Icons.Default.Refresh, null); Spacer(Modifier.padding(4.dp)); Text("Actualiser")
                                }
                            }
                            TextButton(onClick = { repo.clear() }) {
                                Icon(Icons.Default.Delete, null); Spacer(Modifier.padding(4.dp)); Text("Supprimer")
                            }
                        }
                    }
                }
                TextButton(onClick = { changing = !changing }) { Text(if (changing) "Garder cette playlist" else "Changer de playlist") }
            } else {
                Text(
                    "Ajoute ta playlist M3U : les chaînes TV, films et séries sont triés automatiquement.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }

            if (current == null || changing) {
                RemoteField { readOnly, modifier -> OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim() },
                    label = { Text("URL de la playlist M3U") },
                    placeholder = { Text("http://…/get.php?username=…") },
                    leadingIcon = { Icon(Icons.Default.Link, null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    readOnly = readOnly,
                    modifier = modifier.fillMaxWidth(),
                ) }
                Button(
                    onClick = { submitted = true; scope.launch { repo.importFromUrl(url) } },
                    enabled = !loading && (url.startsWith("http://") || url.startsWith("https://")),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Charger depuis l'URL") }

                TextButton(onClick = { showXtream = !showXtream }) {
                    Text(if (showXtream) "Masquer les identifiants Xtream Codes" else "J'ai un serveur + identifiant + mot de passe")
                }
                if (showXtream) {
                    RemoteField { readOnly, modifier -> OutlinedTextField(server, { server = it.trim() }, label = { Text("Serveur (http://hote:port)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        readOnly = readOnly, modifier = modifier.fillMaxWidth()) }
                    RemoteField { readOnly, modifier -> OutlinedTextField(user, { user = it.trim() }, label = { Text("Identifiant") }, singleLine = true,
                        readOnly = readOnly, modifier = modifier.fillMaxWidth()) }
                    RemoteField { readOnly, modifier -> OutlinedTextField(pass, { pass = it.trim() }, label = { Text("Mot de passe") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), readOnly = readOnly, modifier = modifier.fillMaxWidth()) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Format du direct :")
                        FilterChip(selected = hls, onClick = { hls = true }, label = { Text("HLS (conseillé pour Chromecast)") })
                        FilterChip(selected = !hls, onClick = { hls = false }, label = { Text("TS") })
                    }
                    Button(
                        onClick = {
                            val base = server.trimEnd('/').let { if (it.startsWith("http")) it else "http://$it" }
                            url = "$base/get.php?username=${Uri.encode(user)}&password=${Uri.encode(pass)}" +
                                "&type=m3u_plus&output=${if (hls) "m3u8" else "ts"}"
                            submitted = true
                            scope.launch { repo.importFromUrl(url) }
                        },
                        enabled = !loading && server.isNotBlank() && user.isNotBlank() && pass.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Se connecter") }
                }

                HorizontalDivider()
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !loading,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.FolderOpen, null); Spacer(Modifier.padding(4.dp)); Text("Choisir un fichier .m3u sur le téléphone")
                }
            }

            when (val s = state) {
                LibraryState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(); Spacer(Modifier.padding(8.dp)); Text("Chargement de la playlist…")
                }
                is LibraryState.Error -> Text(s.message, color = MaterialTheme.colorScheme.error)
                else -> Unit
            }
            if (onBack == null) UpdateSettings()
            Spacer(Modifier.height(24.dp))
        }
    }
}
