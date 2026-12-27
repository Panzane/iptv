package com.panzane.iptv.ui

import android.view.KeyEvent
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import com.panzane.iptv.data.Entry
import com.panzane.iptv.data.gridTarget
import com.panzane.iptv.data.moved

// Arranging the favorite channels: dragged with a finger, or taken with OK and moved with the arrows of the remote.

/** The grid's items must have the channel's id as key. [onSave] gets the new order each time a channel is put down. */
class Arranging(private val grid: LazyGridState, private val onSave: (List<Entry>) -> Unit) {
    /** The channels in their current order, null when not arranging. */
    var channels by mutableStateOf<List<Entry>?>(null)
        private set
    /** Taken with the remote. */
    var held by mutableStateOf<Int?>(null)
        private set
    /** Taken with the remote, or just put down: the grid keeps it on the screen. */
    var followed by mutableStateOf<Int?>(null)
        private set
    /** Under the finger. */
    var dragged by mutableStateOf<Int?>(null)
        private set
    /** Channel the remote should select next, once. */
    var focusNext by mutableStateOf<Int?>(null)

    val active get() = channels != null
    private var last: Int? = null
    private var beforeHeld: List<Entry> = emptyList()
    private var corner by mutableStateOf(Offset.Zero) // of the dragged tile, where the finger puts it

    fun start(all: List<Entry>, id: Int, remote: Boolean) {
        channels = all
        last = id
        if (remote) take(id)
        focusNext = id
    }

    fun stop() {
        if (!active) return
        if (dragged != null) drop()
        channels = null
        held = null
        followed = null
        focusNext = last
    }

    // ---- remote

    private fun take(id: Int) {
        beforeHeld = channels.orEmpty()
        held = id
        followed = id
        last = id
    }

    /** Back: puts the channel back where it was, or leaves when none is held. */
    fun back() {
        if (held == null) return stop()
        keepScroll()
        channels = beforeHeld
        held = null
    }

    /** True when the key was for us. */
    fun onKey(id: Int, event: KeyEvent): Boolean {
        last = id // the one selected when leaving
        val down = event.action == KeyEvent.ACTION_DOWN
        val (dx, dy) = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (down && event.repeatCount == 0) {
                    if (held == null) take(id) else { held = null; save() }
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> -1 to 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1 to 0
            KeyEvent.KEYCODE_DPAD_UP -> 0 to -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 0 to 1
            else -> return false
        }
        if (held != id) return false
        val all = channels ?: return false
        if (down) {
            val index = all.indexOfFirst { it.id == id }
            val columns = (grid.layoutInfo.visibleItemsInfo.maxOfOrNull { it.column } ?: 0) + 1
            move(id, gridTarget(index, all.size, columns, dx, dy))
        }
        return true
    }

    /** Scrolls when the channel moved with the remote leaves the screen. */
    suspend fun follow() {
        val index = channels?.indexOfFirst { it.id == followed }?.takeIf { it >= 0 } ?: return
        withFrameNanos {} // the grid has to place it first
        val layout = grid.layoutInfo
        val item = layout.visibleItemsInfo.find { it.key == followed }
        val hidden = item == null || item.offset.y < 0 || item.offset.y + item.size.height > layout.viewportEndOffset - layout.afterContentPadding
        if (hidden) grid.animateScrollToItem(index, -layout.viewportSize.height / 3)
    }

    // ---- finger

    fun drag(position: Offset): Boolean {
        val item = itemAt(position) ?: return false
        held = null
        followed = null
        dragged = item.key as Int
        last = dragged
        corner = item.offset.toOffset()
        return true
    }

    fun dragBy(delta: Offset) {
        if (dragged == null) return
        corner += delta
        moveUnderFinger()
    }

    fun drop() {
        if (dragged == null) return
        dragged = null
        save()
    }

    /** Scrolls while the dragged channel is held against the top or the bottom. */
    suspend fun scrollAtEdges() {
        while (dragged != null) {
            withFrameNanos {}
            val layout = grid.layoutInfo
            val height = layout.visibleItemsInfo.firstOrNull()?.size?.height ?: continue
            val bottom = layout.viewportEndOffset - layout.afterContentPadding
            val over = when {
                corner.y < 0 -> corner.y
                corner.y + height > bottom -> corner.y + height - bottom
                else -> continue
            }
            if (grid.scrollBy((over / 6).coerceIn(-30f, 30f)) != 0f) moveUnderFinger()
        }
    }

    /** How far the dragged channel is from its place in the grid. */
    fun dragOffset(id: Int): Offset {
        val item = grid.layoutInfo.visibleItemsInfo.find { it.key == id } ?: return Offset.Zero
        return corner - item.offset.toOffset()
    }

    private fun moveUnderFinger() {
        val id = dragged ?: return
        val size = grid.layoutInfo.visibleItemsInfo.find { it.key == id }?.size ?: return
        val target = itemAt(corner + Offset(size.width / 2f, size.height / 2f)) ?: return
        move(id, target.index)
    }

    // ----

    private fun itemAt(position: Offset): LazyGridItemInfo? = grid.layoutInfo.visibleItemsInfo.find {
        val inside = position - it.offset.toOffset()
        val size = it.size.toSize()
        inside.x in 0f..size.width && inside.y in 0f..size.height
    }

    private fun move(id: Int, to: Int) {
        val all = channels ?: return
        val from = all.indexOfFirst { it.id == id }
        if (from < 0 || from == to || to !in all.indices) return
        keepScroll()
        channels = all.moved(from, to)
    }

    /** Otherwise the grid follows its first item when that one moves. */
    private fun keepScroll() = grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)

    private fun save() {
        channels?.let(onSave)
    }
}

/** For the grid. [padding] is its content padding, which the positions of its items don't include. */
@Composable
fun Modifier.arrangeByDragging(arranging: Arranging, padding: Offset): Modifier {
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(arranging, arranging.dragged != null) { arranging.scrollAtEdges() }
    LaunchedEffect(arranging, arranging.followed, arranging.channels) { arranging.follow() }
    if (!arranging.active) return this
    return pointerInput(arranging) {
        detectDragGesturesAfterLongPress(
            onDragStart = { if (arranging.drag(it - padding)) haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
            onDragEnd = { arranging.drop() },
            onDragCancel = { arranging.drop() },
            onDrag = { change, delta -> change.consume(); arranging.dragBy(delta) },
        )
    }
}

/** For each channel of the grid. */
@Composable
fun LazyGridItemScope.arrangedItem(arranging: Arranging, id: Int): Modifier {
    val requester = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    if (arranging.focusNext == id) LaunchedEffect(Unit) {
        if (input.inputMode == InputMode.Keyboard) runCatching { requester.requestFocus() }
        arranging.focusNext = null
    }
    val place = when {
        !arranging.active -> Modifier
        arranging.dragged == id -> Modifier.zIndex(2f).graphicsLayer {
            val offset = arranging.dragOffset(id)
            translationX = offset.x
            translationY = offset.y
        }
        else -> Modifier.zIndex(if (arranging.held == id) 1f else 0f).animateItem()
    }
    return place
        .onPreviewKeyEvent { arranging.active && arranging.onKey(id, it.nativeKeyEvent) }
        .focusRequester(requester)
}

/** Takes the place of the categories meanwhile. */
@Composable
fun ArrangingBar(arranging: Arranging) {
    val remote = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                !remote -> "Maintiens une chaîne, puis fais-la glisser"
                arranging.held != null -> "Flèches : déplacer · OK : poser · Retour : annuler"
                else -> "OK : prendre une chaîne · Retour : terminer"
            },
            Modifier.weight(1f).padding(end = 12.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = arranging::stop) { Text("Terminé") }
    }
}

/** What a long press on a favorite channel offers. */
@Composable
fun FavoriteMenu(onDismiss: () -> Unit, onMove: () -> Unit, onRemove: () -> Unit) = LongPressMenu(onDismiss) {
    DropdownMenuItem(text = { Text("Déplacer") }, onClick = { onDismiss(); onMove() })
    DropdownMenuItem(text = { Text("Retirer des favoris") }, onClick = { onDismiss(); onRemove() })
}

@Composable
fun LongPressMenu(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    // Opened by holding OK down: releasing it must not choose the first line
    var released by remember { mutableStateOf(false) }
    DropdownMenu(true, onDismissRequest = onDismiss, modifier = Modifier.onPreviewKeyEvent {
        val key = it.nativeKeyEvent
        if (key.keyCode != KeyEvent.KEYCODE_DPAD_CENTER && key.keyCode != KeyEvent.KEYCODE_ENTER) return@onPreviewKeyEvent false
        if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) released = true
        !released
    }, content = content)
}
