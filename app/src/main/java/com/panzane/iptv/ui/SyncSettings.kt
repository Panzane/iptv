package com.panzane.iptv.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.normalize
import com.panzane.iptv.sync.CODE_LENGTH
import com.panzane.iptv.sync.SyncManager
import com.panzane.iptv.sync.cleanCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

/** Links the user's devices, and shows when they were last in sync. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncSettings() {
    val sync = LocalContext.current.app.sync
    val status by sync.status.collectAsState()
    val scope = rememberCoroutineScope()
    var showing by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Synchronisation des appareils", style = MaterialTheme.typography.titleSmall)
            Text("Partage les profils, les favoris, les lectures en cours et les épisodes vus entre tes appareils, par le Wi-Fi, quand l'appli y est ouverte en même temps. " +
                "Ils doivent utiliser la même playlist.", style = MaterialTheme.typography.bodySmall)
            if (status.inGroup) {
                if (status.devices.isEmpty()) Text("Pas encore d'autre appareil", style = MaterialTheme.typography.bodyMedium)
                status.devices.forEach {
                    Text("${it.name} · ${DateUtils.getRelativeTimeSpanString(it.last, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)}",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            status.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showing = true }) { Text(if (status.inGroup) "Ajouter un appareil" else "Afficher un code") }
                if (!status.inGroup) TextButton(onClick = { typing = true }) { Text("Saisir un code") }
                else TextButton(onClick = { leaving = true }) { Text("Arrêter sur cet appareil") }
            }
        }
    }
    if (showing) ShowCode(onClose = { showing = false })
    if (typing) TypeCode(onClose = { typing = false })
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Arrêter la synchronisation ?") },
        text = { Text("Les profils et les favoris restent sur cet appareil, mais ne suivront plus ceux des autres.") },
        confirmButton = { TextButton(onClick = { leaving = false; scope.launch { sync.leave() } }) { Text("Arrêter") } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text("Annuler") } },
    )
}

@Composable
private fun ShowCode(onClose: () -> Unit) {
    val sync = LocalContext.current.app.sync
    val code by sync.shownCode.collectAsState()
    val joined by sync.joined.collectAsState()
    var asked by remember { mutableStateOf(0) }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(asked) {
        ready = false
        sync.showCode()
        ready = true
        delay(CODE_SHOWN_MS)
        sync.hideCode()
    }
    DisposableEffect(Unit) { onDispose { sync.hideCode() } }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Ajouter un appareil") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    !ready -> CircularProgressIndicator()
                    joined != null -> Text("« $joined » est associé.")
                    code != null -> {
                        Text("Sur l'autre appareil, ouvre les réglages, choisis « Saisir un code » et tape :")
                        Text(code!!.chunked(4).joinToString("-"), style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace)
                        sync.address?.let { Text("Adresse, si elle est demandée : $it", style = MaterialTheme.typography.bodySmall) }
                    }
                    else -> Text("Ce code n'est plus valable.")
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fermer") } },
        dismissButton = { if (ready && (code == null)) TextButton(onClick = { asked++ }) { Text("Nouveau code") } },
    )
}

@Composable
private fun TypeCode(onClose: () -> Unit) {
    val sync = LocalContext.current.app.sync
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var withAddress by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var invitation by remember { mutableStateOf<SyncManager.Invitation?>(null) }

    invitation?.let { return MatchProfiles(it, onClose) }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Saisir un code") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sur l'autre appareil, ouvre les réglages et choisis « Afficher un code » ou « Ajouter un appareil ».")
                RemoteField { readOnly, modifier ->
                    OutlinedTextField(typed, { typed = it }, modifier, label = { Text("Code") }, singleLine = true, enabled = !busy, readOnly = readOnly,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
                }
                if (withAddress) RemoteField { readOnly, modifier ->
                    OutlinedTextField(address, { address = it }, modifier, label = { Text("Adresse affichée sous le code") }, singleLine = true, enabled = !busy, readOnly = readOnly)
                }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && cleanCode(typed).length == CODE_LENGTH, onClick = {
                busy = true
                error = null
                scope.launch {
                    try {
                        invitation = sync.ask(cleanCode(typed), address)
                    } catch (e: IOException) {
                        error = e.message ?: "L'autre appareil ne répond pas"
                        withAddress = true
                    }
                    busy = false
                }
            }) { Text("Associer") }
        },
        dismissButton = { TextButton(onClick = onClose, enabled = !busy) { Text("Annuler") } },
    )
}

/** Which of the group's profiles is each one of this device: otherwise everyone would be there twice. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MatchProfiles(invitation: SyncManager.Invitation, onClose: () -> Unit) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val local = remember { app.profiles.all.value }
    val theirs = invitation.offer.profiles
    var busy by remember { mutableStateOf(false) }
    val same = remember {
        mutableStateMapOf<Int, String>().apply {
            for (p in local) theirs.find { (id, look) -> normalize(look.name) == normalize(p.name) && id !in values }?.let { put(p.id, it.first) }
            if (local.size == 1 && theirs.size == 1) put(local[0].id, theirs[0].first)
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text("Associer à « ${invitation.offer.deviceName} »") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("À quel profil de l'autre appareil correspond chacun des tiens ? Leurs favoris et leurs lectures seront réunis.")
                local.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AvatarImage(avatar(p.avatar), Modifier.size(32.dp))
                        Text(p.name, style = MaterialTheme.typography.titleSmall)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        theirs.forEach { (id, look) ->
                            val taken = same.any { (other, uid) -> uid == id && other != p.id }
                            FilterChip(selected = same[p.id] == id, enabled = !taken && !busy, onClick = { same[p.id] = id }, label = { Text(look.name) })
                        }
                        FilterChip(selected = p.id !in same, enabled = !busy, onClick = { same.remove(p.id) }, label = { Text("Aucun, l'ajouter") })
                    }
                }
                if (busy) CircularProgressIndicator(Modifier.size(24.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { app.sync.join(invitation, same.toMap()); onClose() }
            }) { Text("Associer") }
        },
        dismissButton = { TextButton(onClick = onClose, enabled = !busy) { Text("Annuler") } },
    )
}

private const val CODE_SHOWN_MS = 5 * 60_000L
