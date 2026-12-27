package com.panzane.iptv.ui

import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.panzane.iptv.data.Entry

private const val ROWS_ABOVE = 3

/** The channels, on the left of the one being watched, which is selected first. A tap on the video calls [onDismiss]. */
@Composable
fun ChannelList(channels: List<Entry>, currentId: Int, onSelect: (Entry) -> Unit, onDismiss: () -> Unit) {
    val input = LocalInputModeManager.current
    val start = remember { channels.indexOfFirst { it.id == currentId }.coerceAtLeast(0) }
    val list = rememberLazyListState((start - ROWS_ABOVE).coerceAtLeast(0))
    val first = remember { FocusRequester() }
    var selected by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } }) {
        // The empty gesture detector keeps a tap between two channels from closing the list
        Box(Modifier.fillMaxHeight().background(Color.Black.copy(alpha = 0.8f)).pointerInput(Unit) { detectTapGestures {} }) {
            NoFocusVeil {
                LazyColumn(
                    state = list,
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.safeDrawingPadding().fillMaxHeight().width(320.dp),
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
                            Text(e.name, Modifier.weight(1f), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium)
                            if (current) Icon(Icons.Default.PlayArrow, "En cours de lecture", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}
