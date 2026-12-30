package com.panzane.iptv.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.panzane.iptv.data.Entry

private const val ROWS_ABOVE = 3

/** A group of the playlist, or the favorites when [key] is [FAVORITES]. */
class ChannelCategory(val key: String, val channels: List<Entry>) {
    val label get() = if (key == FAVORITES) "Favoris" else key
}

/**
 * The channels of a category, on the left of the one being watched, which is selected first unless [fromTop].
 * [onMove] shows the previous (-1) or next (1) category: left and right on the remote do the same. A tap on the video
 * calls [onDismiss].
 * [onTouch] is called as long as the screen is touched, whatever is there.
 */
@Composable
fun ChannelList(
    category: ChannelCategory, currentId: Int, fromTop: Boolean,
    onMove: ((Int) -> Unit)?, onSelect: (Entry) -> Unit, onDismiss: () -> Unit, onTouch: () -> Unit,
) {
    val touched by rememberUpdatedState(onTouch)
    val watchTouches = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial) // before the list, and without taking it from it
                touched()
            }
        }
    }
    Box(Modifier.fillMaxSize().then(watchTouches).pointerInput(Unit) { detectTapGestures { onDismiss() } }) {
        // The empty gesture detector keeps a tap between two channels from closing the list
        Box(Modifier.fillMaxHeight().background(Color.Black.copy(alpha = 0.8f)).pointerInput(Unit) { detectTapGestures {} }) {
            NoFocusVeil {
                Column(Modifier.safeDrawingPadding().fillMaxHeight().width(320.dp)) {
                    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (onMove != null) MoveButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Catégorie précédente") { onMove(-1) }
                        Text(category.label, Modifier.weight(1f).padding(horizontal = 8.dp), color = Color.White, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
                        if (onMove != null) MoveButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Catégorie suivante") { onMove(1) }
                    }
                    key(category.key) { Channels(category.channels, currentId, fromTop, onSelect, Modifier.weight(1f).fillMaxWidth()) }
                }
            }
        }
    }
}

/** For touch only: the remote's selection stays in the list. */
@Composable
private fun MoveButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick, Modifier.focusProperties { canFocus = false }) { Icon(icon, description, tint = Color.White) }
}

@Composable
private fun Channels(channels: List<Entry>, currentId: Int, fromTop: Boolean, onSelect: (Entry) -> Unit, modifier: Modifier) {
    val input = LocalInputModeManager.current
    // The first one after changing category, even when coming back to that of the channel being watched
    val start = remember { if (fromTop) 0 else channels.indexOfFirst { it.id == currentId }.coerceAtLeast(0) }
    val list = rememberLazyListState((start - ROWS_ABOVE).coerceAtLeast(0))
    val first = remember { FocusRequester() }
    var selected by remember { mutableStateOf(false) }
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier,
    ) {
        itemsIndexed(channels, key = { _, e -> e.id }) { i, e ->
            val shape = RoundedCornerShape(8.dp)
            val current = e.id == currentId
            if (i == start && !selected) LaunchedEffect(Unit) {
                if (input.inputMode == InputMode.Keyboard) runCatching { first.requestFocus() }
                selected = true // not again when the row comes back after scrolling
            }
            Row(
                Modifier
                    .then(if (i == start) Modifier.focusRequester(first) else Modifier)
                    .onPreviewKeyEvent {
                        // The selection stays in the list
                        val key = it.nativeKeyEvent.keyCode
                        (i == 0 && key == KeyEvent.KEYCODE_DPAD_UP) || (i == channels.lastIndex && key == KeyEvent.KEYCODE_DPAD_DOWN)
                    }
                    .focusFrame(shape, enlarged = 1.02f)
                    .clip(shape)
                    .background(if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else Color.Transparent)
                    .clickable { onSelect(e) }
                    .fillMaxWidth().height(56.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(width = 56.dp, height = 36.dp)) {
                    FirstImage(listOfNotNull(e.logo), Modifier.fillMaxSize(), ContentScale.Fit)
                }
                val programme = rememberNowNext(e)?.current
                Column(Modifier.weight(1f)) {
                    Text(e.name, color = Color.White, maxLines = if (programme == null) 2 else 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium)
                    if (programme != null) Text(programme.title, color = Color.White.copy(alpha = 0.7f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                if (current) Icon(Icons.Default.PlayArrow, "En cours de lecture", tint = Color.White)
            }
        }
    }
}
