package com.panzane.iptv.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.panzane.iptv.app
import com.panzane.iptv.data.Profile

private const val NAME_LENGTH = 20
private const val NONE = -1
private const val NEW = -2

/** Who is watching, and where profiles are created and changed. [onCancel] is null when one has to be chosen. */
@Composable
fun ProfilesScreen(onChosen: () -> Unit, onCancel: (() -> Unit)?) {
    val app = LocalContext.current.app
    val profiles by app.profiles.all.collectAsState()
    var managing by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableIntStateOf(NONE) }
    BackHandler(onCancel != null && !managing) { onCancel?.invoke() }
    BackHandler(managing) { managing = false }

    if (editing != NONE) {
        BackHandler { editing = NONE }
        val profile = profiles.find { it.id == editing }
        ProfileEditor(
            profile,
            suggested = AVATARS.indices.firstOrNull { i -> profiles.none { it.avatar == i } } ?: 0,
            onSave = { name, avatar ->
                if (profile == null) app.profiles.add(name, avatar) else app.profiles.update(profile.copy(name = name, avatar = avatar))
                editing = NONE
            },
            onDelete = if (profile != null && profiles.size > 1) ({ app.repository.removeProfile(profile); editing = NONE }) else null,
            onCancel = { editing = NONE },
        )
    } else {
        ProfileChoice(
            profiles, app.profiles.current.collectAsState().value, managing,
            onChoose = { app.profiles.select(it); onChosen() },
            onEdit = { editing = it.id },
            onAdd = { editing = NEW },
            onManage = { managing = !managing },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileChoice(
    profiles: List<Profile>, current: Profile, managing: Boolean,
    onChoose: (Profile) -> Unit, onEdit: (Profile) -> Unit, onAdd: () -> Unit, onManage: () -> Unit,
) {
    val first = rememberFirstFocus()
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(32.dp, Alignment.CenterVertically),
    ) {
        Text(if (managing) "Quel profil modifier ?" else "Qui regarde ?", style = MaterialTheme.typography.headlineMedium)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            profiles.forEach { p ->
                ProfileTile(
                    p.name, if (p.id == current.id) Modifier.focusRequester(first) else Modifier,
                    onClick = { if (managing) onEdit(p) else onChoose(p) }, onLongClick = { onEdit(p) },
                ) {
                    AvatarImage(avatar(p.avatar), Modifier.fillMaxSize())
                    if (managing) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Edit, "Modifier", tint = Color.White)
                    }
                }
            }
            ProfileTile("Ajouter", onClick = onAdd, onLongClick = onAdd) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Add, null, Modifier.size(40.dp))
                }
            }
        }
        OutlinedButton(onClick = onManage, Modifier.focusFrame(ButtonDefaults.shape)) { Text(if (managing) "Terminé" else "Gérer les profils") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProfileTile(name: String, modifier: Modifier = Modifier, onClick: () -> Unit, onLongClick: () -> Unit, picture: @Composable () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    NoFocusVeil {
        Column(
            modifier.width(112.dp).onFocusChanged { focused = it.isFocused }.remoteClicks(onClick, onLongClick)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.focusLook(focused, CircleShape, enlarged = 1.08f).size(96.dp)) { picture() }
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ProfileEditor(
    profile: Profile?, suggested: Int, onSave: (String, Int) -> Unit, onDelete: (() -> Unit)?, onCancel: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(profile?.name.orEmpty()) }
    var chosen by rememberSaveable { mutableIntStateOf(profile?.avatar?.takeIf { it in AVATARS.indices } ?: suggested) }
    val opened = remember { chosen }
    var confirming by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val first = rememberFirstFocus()
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        Text(if (profile == null) "Nouveau profil" else "Modifier le profil", style = MaterialTheme.typography.headlineSmall)
        Row(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AvatarImage(avatar(chosen), Modifier.size(72.dp))
            OutlinedTextField(
                name, { name = it.take(NAME_LENGTH) }, label = { Text("Nom") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                modifier = Modifier.weight(1f).then(if (profile == null) Modifier.focusRequester(first) else Modifier).onPreviewKeyEvent {
                    // Some remotes are taken for a keyboard, whose arrows stay in the field
                    val down = it.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    if (down && it.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) focus.moveFocus(FocusDirection.Down)
                    down
                },
            )
        }
        FlowRow(
            Modifier.widthIn(max = 520.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            maxItemsInEachRow = 6,
        ) {
            AVATARS.forEachIndexed { i, a ->
                NoFocusVeil {
                    // The name is already there: don't open the keyboard
                    AvatarImage(a, Modifier.then(if (profile != null && i == opened) Modifier.focusRequester(first) else Modifier).focusFrame(CircleShape, enlarged = 1.12f)
                        .then(if (i == chosen) Modifier.border(4.dp, MaterialTheme.colorScheme.primary, CircleShape).padding(6.dp) else Modifier)
                        .size(if (i == chosen) 60.dp else 72.dp)
                        .combinedClickable(onClick = { chosen = i }))
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
            Button(onClick = { onSave(name.trim(), chosen) }, Modifier.focusFrame(ButtonDefaults.shape), enabled = name.isNotBlank()) { Text("Enregistrer") }
            OutlinedButton(onClick = onCancel, Modifier.focusFrame(ButtonDefaults.shape)) { Text("Annuler") }
            if (onDelete != null) TextButton(onClick = { confirming = true }, Modifier.focusFrame(ButtonDefaults.shape)) {
                Text("Supprimer", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirming && onDelete != null) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Supprimer « ${profile?.name} » ?") },
        text = { Text("Ses favoris et sa progression dans les films et les séries seront effacés" +
            if (LocalContext.current.app.sync.status.value.inGroup) ", sur tous les appareils synchronisés." else ".") },
        confirmButton = { TextButton(onClick = { confirming = false; onDelete() }) { Text("Supprimer", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Annuler") } },
    )
}

/** For what the remote should select first. */
@Composable
private fun rememberFirstFocus(): FocusRequester {
    val requester = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(Unit) { if (input.inputMode == InputMode.Keyboard) runCatching { requester.requestFocus() } }
    return requester
}
