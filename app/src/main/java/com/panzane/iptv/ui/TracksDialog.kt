package com.panzane.iptv.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.panzane.iptv.cast.RemoteState
import com.panzane.iptv.cast.StreamTrack
import com.panzane.iptv.cast.TrackKind
import java.util.Locale

/** Three-letter codes, used by most streams, to the two-letter ones [Locale] can name. */
private val shortCodes by lazy {
    Locale.getISOLanguages().associateBy { runCatching { Locale.forLanguageTag(it).isO3Language }.getOrDefault(it) }
}

/** "Français — VFF", or "Piste 2" when the stream says nothing about it. */
fun trackLabel(track: StreamTrack, index: Int): String {
    // Streams often use the older bibliographic codes, which Android doesn't know.
    val code = when (val c = track.language?.lowercase()) {
        "fre" -> "fra"; "ger" -> "deu"; "dut" -> "nld"; "gre" -> "ell"; "chi" -> "zho"; "cze" -> "ces"; "rum" -> "ron"
        "per" -> "fas"; "alb" -> "sqi"; "arm" -> "hye"; "slo" -> "slk"; "ice" -> "isl"; "mac" -> "mkd"; "may" -> "msa"
        "vff", "vfq", "vfi" -> "fra"
        "und", "mis", "mul", "zxx", "qaa", "" -> null
        else -> c
    }
    val language = code?.let { Locale.forLanguageTag(shortCodes[it] ?: it).getDisplayLanguage(Locale.FRENCH) }?.ifBlank { null }
        ?.replaceFirstChar { it.titlecase(Locale.FRENCH) }
    val name = track.name?.trim()?.ifEmpty { null }?.takeIf { !it.equals(language, ignoreCase = true) }
    return listOfNotNull(language, name).joinToString(" — ").ifEmpty { "Piste ${index + 1}" }
}

/** Audio language and subtitles of what is playing on the TV. */
@Composable
fun TracksDialog(remote: RemoteState, onSelect: (TrackKind, Long?) -> Unit, onDismiss: () -> Unit) {
    val pick = { kind: TrackKind, id: Long? -> onSelect(kind, id); onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Langue et sous-titres") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Header("Langue")
                if (remote.audio.tracks.isEmpty()) Note("Aucune piste détectée pour l'instant.")
                remote.audio.tracks.forEachIndexed { i, t ->
                    Choice(trackLabel(t, i), t.id == remote.audio.selected) { pick(TrackKind.AUDIO, t.id) }
                }
                Header("Sous-titres")
                when {
                    remote.textUnsupported -> Note("Le Chromecast ne sait pas afficher les sous-titres intégrés à ce fichier.")
                    remote.text.tracks.isEmpty() -> Note("Aucun sous-titre détecté.")
                    else -> {
                        Choice("Désactivés", remote.text.selected == null) { pick(TrackKind.TEXT, null) }
                        remote.text.tracks.forEachIndexed { i, t ->
                            Choice(trackLabel(t, i), t.id == remote.text.selected) { pick(TrackKind.TEXT, t.id) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
    )
}

@Composable
private fun Header(text: String) =
    Text(text, Modifier.padding(top = 12.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(label)
    }
}
