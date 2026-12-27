package com.panzane.iptv.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.exportFavorites
import com.panzane.iptv.data.importFavorites
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private const val MAX_FILE_BYTES = 5_000_000

private fun count(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"

/** Saves the favorites of the current profile to a file, or adds those of a file. */
@Composable
fun FavoritesSettings() {
    val context = LocalContext.current
    val repo = context.app.repository
    val scope = rememberCoroutineScope()
    val profile by context.app.profiles.current.collectAsState()
    val favorites by repo.favorites.collectAsState()
    var message by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }

    fun run(action: suspend () -> String) {
        scope.launch {
            failed = false
            message = try {
                action()
            } catch (e: IOException) {
                failed = true
                e.message ?: "Fichier inaccessible"
            } catch (_: SecurityException) {
                failed = true
                "Fichier inaccessible"
            }
        }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) run {
            val file = withContext(Dispatchers.Default) { repo.library.exportFavorites(repo.favorites.value, repo.favoriteOrder.value) }
            context.write(uri, file.json)
            count(file.count, "favori exporté", "favoris exportés") +
                if (file.missing > 0) ". ${count(file.missing, "autre n'est plus", "autres ne sont plus")} dans la playlist." else ""
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run {
            val text = context.read(uri)
            val file = withContext(Dispatchers.Default) { repo.library.importFavorites(text) }
            val added = repo.addFavorites(file.keys)
            val known = file.keys.size - added
            listOfNotNull(
                count(added, "favori ajouté", "favoris ajoutés"),
                if (known > 0) count(known, "l'était déjà", "l'étaient déjà") else null,
                if (file.missing.isNotEmpty()) "absents de cette playlist : " + file.missing.take(5).joinToString() +
                    (if (file.missing.size > 5) " et ${file.missing.size - 5} de plus" else "") else null,
            ).joinToString(", ")
        }
    }
    fun open(launch: () -> Unit) = try {
        launch()
    } catch (_: ActivityNotFoundException) { // most TVs
        failed = true
        message = "Cet appareil n'a pas d'appli pour choisir un fichier"
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Favoris de « ${profile.name} »", style = MaterialTheme.typography.titleSmall)
            Text("Le fichier ne contient ni l'adresse ni les identifiants de la playlist. L'import complète les favoris, sans en retirer.",
                style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { open { exporter.launch("favoris-${profile.name.replace(Regex("[^\\p{L}\\p{N}]+"), "-")}.json") } }, enabled = favorites.isNotEmpty()) {
                    Icon(Icons.Default.FileUpload, null); Spacer(Modifier.padding(4.dp)); Text("Exporter")
                }
                // Not every file manager knows the type of the file
                TextButton(onClick = { open { importer.launch(arrayOf("*/*")) } }) {
                    Icon(Icons.Default.FileDownload, null); Spacer(Modifier.padding(4.dp)); Text("Importer")
                }
            }
            message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        }
    }
}

private suspend fun Context.write(uri: Uri, text: String) = withContext(Dispatchers.IO) {
    // "wt": a longer file being replaced must not keep its end
    val out = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Fichier inaccessible")
    out.use { it.write(text.toByteArray()) }
}

private suspend fun Context.read(uri: Uri): String = withContext(Dispatchers.IO) {
    val input = contentResolver.openInputStream(uri) ?: throw IOException("Fichier inaccessible")
    input.use {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            bytes.write(buffer, 0, n)
            if (bytes.size() > MAX_FILE_BYTES) throw IOException("Ce fichier ne contient pas de favoris exportés")
        }
        bytes.toString("UTF-8")
    }
}
