package app.caboose.ui

import android.content.res.Configuration
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.flow.MutableStateFlow

/** Hardware keyboard shortcuts. [hint] is the keys as shown on screen and [label] the action, for the system shortcut sheet. */
enum class Shortcut(val key: Int, val hint: String, val label: String, val shift: Boolean = false, val dest: Dest? = null) {
    Palette(KeyEvent.KEYCODE_K, "Ctrl K", "Search or jump to"),
    NewChat(KeyEvent.KEYCODE_N, "Ctrl N", "New chat"),
    Composer(KeyEvent.KEYCODE_L, "Ctrl L", "Write a message"),
    Details(KeyEvent.KEYCODE_SLASH, "Ctrl /", "Show or hide details"),
    Chat(KeyEvent.KEYCODE_1, "Ctrl 1", "Chat", dest = Dest.Chat),
    Library(KeyEvent.KEYCODE_2, "Ctrl 2", "Library", dest = Dest.Library),
    Live(KeyEvent.KEYCODE_3, "Ctrl 3", "Live", dest = Dest.Live),
    Timetable(KeyEvent.KEYCODE_4, "Ctrl 4", "Timetable", dest = Dest.Timetable),
    Tools(KeyEvent.KEYCODE_5, "Ctrl 5", "Tools", dest = Dest.Tools),
    Mute(KeyEvent.KEYCODE_M, "Ctrl M", "Mute or unmute in Live"),
    Look(KeyEvent.KEYCODE_L, "Ctrl Shift L", "Look in Live", shift = true),
    Escape(KeyEvent.KEYCODE_ESCAPE, "Esc", "Close, or leave a field");

    /** Live is full screen and on air, so nothing there may navigate away from it by accident. */
    fun worksIn(route: String) = if (route == "live") this == Mute || this == Look else this != Mute && this != Look

    companion object {
        fun match(key: Int, ctrl: Boolean, shift: Boolean, alt: Boolean): Shortcut? = when {
            alt -> null
            key == KeyEvent.KEYCODE_ESCAPE -> if (ctrl || shift) null else Escape
            !ctrl -> null
            else -> entries.firstOrNull { it != Escape && it.key == key && it.shift == shift }
        }

        fun of(e: KeyEvent): Shortcut? =
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) match(e.keyCode, e.isCtrlPressed, e.isShiftPressed, e.isAltPressed) else null

        /** For the system's own shortcut sheet (Meta and /). */
        fun group() = KeyboardShortcutGroup("Caboose", entries.map {
            KeyboardShortcutInfo(it.label, it.key, (if (it == Escape) 0 else KeyEvent.META_CTRL_ON) or (if (it.shift) KeyEvent.META_SHIFT_ON else 0))
        })

        /** Enter sends from a hardware keyboard. Shift and Enter, and the on-screen keyboard's Enter, stay a new line. */
        fun enterSends(key: Int, shift: Boolean, flags: Int) =
            (key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER) && !shift && flags and KeyEvent.FLAG_SOFT_KEYBOARD == 0
    }
}

/** Asks the composer to take focus. A state and not an event: the Chat screen may not be there yet when the keys are pressed. */
object ComposerFocus { val wanted = MutableStateFlow(false) }

/** For a sheet: it has its own window, so keys never reach the activity. It takes focus, or no key would reach it either. */
@Composable
fun Modifier.closeOnKeys(vararg keys: Shortcut, onClose: () -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    return onKeyEvent { e -> (Shortcut.of(e.nativeKeyEvent) in keys).also { if (it) onClose() } }.focusRequester(focus).focusTarget()
}

@Composable
fun hasKeyboard(): Boolean = LocalConfiguration.current.let { it.keyboard == Configuration.KEYBOARD_QWERTY && it.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO }

/** Enter sends and Shift with Enter makes a new line, from a hardware keyboard. */
@Composable
fun Modifier.sendOnEnter(onSend: () -> Unit): Modifier {
    val view = LocalView.current
    return onPreviewKeyEvent { e ->
        val n = e.nativeKeyEvent
        when {
            Shortcut.enterSends(n.keyCode, n.isShiftPressed, n.flags) -> { if (n.action == KeyEvent.ACTION_DOWN && n.repeatCount == 0) onSend(); true }
            // A text field ignores Enter with Shift, so it is sent on as the plain Enter of an on-screen keyboard.
            Shortcut.enterSends(n.keyCode, shift = false, n.flags) ->
                view.dispatchKeyEvent(KeyEvent(n.downTime, n.eventTime, n.action, n.keyCode, n.repeatCount, 0, n.deviceId, n.scanCode, KeyEvent.FLAG_SOFT_KEYBOARD, n.source))
            else -> false
        }
    }
}
