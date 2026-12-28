package com.panzane.iptv.ui

import android.view.KeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.focusGroup
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

// What a TV remote needs: everything reachable with the arrows, and the selected item easy to see from a sofa.

/** TV, tablet or phone on its side: the menu goes on the left, where the remote can always reach it. */
@Composable
fun isWideScreen(): Boolean = LocalConfiguration.current.screenWidthDp >= 600

/** White frame, slightly enlarged, around the item selected with the remote. Goes before `clickable`. */
@Composable
fun Modifier.focusFrame(shape: Shape, enlarged: Float = 1.04f): Modifier {
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.hasFocus }.focusLook(focused, shape, enlarged)
}

/** For what has a [focusFrame]: no need to also cover it with a light veil. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoFocusVeil(content: @Composable () -> Unit) {
    val ripple = RippleConfiguration(rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0f, hoveredAlpha = 0.08f, pressedAlpha = 0.1f))
    CompositionLocalProvider(LocalRippleConfiguration provides ripple, content = content)
}

@Composable
fun Modifier.focusLook(focused: Boolean, shape: Shape, enlarged: Float): Modifier {
    val scale by animateFloatAsState(if (focused) enlarged else 1f, label = "focus")
    return zIndex(if (focused) 1f else 0f)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .then(if (focused) Modifier.border(3.dp, Color.White, shape) else Modifier)
}

/** `combinedClickable` ignores a long press on the remote's OK button. Goes before it. */
@Composable
fun Modifier.remoteClicks(onClick: () -> Unit, onLongClick: () -> Unit): Modifier {
    var pressed by remember { mutableStateOf(false) }
    return onPreviewKeyEvent { event ->
        val key = event.nativeKeyEvent
        if (key.keyCode != KeyEvent.KEYCODE_DPAD_CENTER && key.keyCode != KeyEvent.KEYCODE_ENTER) return@onPreviewKeyEvent false
        if (key.action == KeyEvent.ACTION_DOWN) {
            if (key.repeatCount == 0) pressed = true
            else if (pressed) { // held down: only once, and no click on release
                pressed = false
                onLongClick()
            }
        } else if (key.action == KeyEvent.ACTION_UP && pressed) {
            pressed = false
            onClick()
        }
        true
    }
}

/**
 * Keeps a margin around the selected item, so that the next row is already there when going down: otherwise it is
 * created too late and the selection jumps to its first column.
 */
@OptIn(ExperimentalFoundationApi::class)
object MarginAroundFocus : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val margin = minOf(containerSize * 0.2f, (containerSize - size) / 2).coerceAtLeast(0f)
        val end = offset + size
        return when {
            offset < margin && end > containerSize - margin -> 0f
            offset < margin -> offset - margin
            end > containerSize - margin -> end - (containerSize - margin)
            else -> 0f
        }
    }
}

/**
 * A text field the remote can go past: the keyboard only opens with OK, not as soon as the field is selected.
 * [field] gets whether it is read only, and what to add to its modifier. [typeNow]: selects it at first, with the keyboard.
 */
@Composable
fun RemoteField(typeNow: Boolean = false, field: @Composable (readOnly: Boolean, modifier: Modifier) -> Unit) {
    val remote = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var editing by remember { mutableStateOf(false) }
    var touched by remember { mutableStateOf(false) }
    if (editing) LaunchedEffect(Unit) { keyboard?.show() }
    val requester = remember { FocusRequester() }
    if (typeNow) LaunchedEffect(Unit) {
        requester.requestFocus()
        editing = true
    }
    val modifier = Modifier
        .focusRequester(requester)
        // Typing on a keyboard doesn't make a field that was touched read only
        .onFocusChanged { if (!it.hasFocus) { editing = false; touched = false } else if (!remote) touched = true }
        .onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            val direction = when (key.keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> FocusDirection.Down
                KeyEvent.KEYCODE_DPAD_UP -> FocusDirection.Up
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (editing || touched) return@onPreviewKeyEvent false
                    if (key.action == KeyEvent.ACTION_UP) editing = true
                    return@onPreviewKeyEvent true
                }
                else -> return@onPreviewKeyEvent false
            }
            // Some remotes are taken for a keyboard, whose arrows stay in the field
            if (key.action == KeyEvent.ACTION_DOWN) focus.moveFocus(direction)
            true
        }
    field(remote && !editing && !touched, modifier)
}

/** For a page: selects the first thing in it when it opens with the remote, and each time [key] changes. */
@Composable
fun Modifier.firstFocus(key: Any? = Unit): Modifier {
    val requester = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(key) { if (input.inputMode == InputMode.Keyboard) runCatching { requester.requestFocus() } }
    return focusRequester(requester).focusGroup()
}

/** Selects again the item that was opened, when coming back to the list with the remote. */
class ReturnFocus(private val opened: MutableState<String?>) {
    private var pending = opened.value != null
    val openedKey: String? get() = opened.value

    fun open(key: String) {
        opened.value = key
    }

    /** Selects [key] instead of the item that was opened. False when not coming back to the list. */
    fun moveTo(key: String): Boolean {
        if (pending) opened.value = key
        return pending
    }

    @Composable
    fun modifier(key: String): Modifier {
        if (key != opened.value) return Modifier
        val requester = remember { FocusRequester() }
        val input = LocalInputModeManager.current
        LaunchedEffect(Unit) {
            if (pending && input.inputMode == InputMode.Keyboard) runCatching { requester.requestFocus() }
            pending = false
        }
        return Modifier.focusRequester(requester)
    }
}

@Composable
fun rememberReturnFocus(): ReturnFocus {
    val opened = rememberSaveable { mutableStateOf<String?>(null) }
    return remember { ReturnFocus(opened) }
}
