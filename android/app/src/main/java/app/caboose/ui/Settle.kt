package app.caboose.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.WindowInfo
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/** Returns once the frame after this one has been drawn, so that what was changed now has been composed and laid out. */
suspend fun composed() = repeat(2) { withFrameNanos { } }

/** Focuses once the field can take it: a request before the field is laid out fails. A frame is the event, [FOCUS_FRAMES] the bound. */
suspend fun FocusRequester.focusSoon(): Boolean {
    repeat(FOCUS_FRAMES) {
        withFrameNanos { }
        if (runCatching { requestFocus(FocusDirection.Enter) }.getOrDefault(false)) return true
    }
    return false
}
private const val FOCUS_FRAMES = 30

/**
 * Focuses the field and raises the keyboard. A field that already has the focus gets no focus change, so nothing asks for the keyboard
 * again, and one that was hidden stays hidden: the show is requested here. The keyboard only comes to a window that has the focus, which a
 * screen that was just opened may not have yet.
 */
suspend fun FocusRequester.focusAndShow(window: WindowInfo, kb: SoftwareKeyboardController?): Boolean {
    snapshotFlow { window.isWindowFocused }.first { it }
    if (!focusSoon()) return false
    kb?.show()
    return true
}

/**
 * Brings [r] into view when it is shown and each time the keyboard has finished leaving, which changes the room it is shown in.
 * A keyboard that opens is left alone: somebody is typing elsewhere. [later] waits more frames, for a part that has to end up in
 * view after another one that answers to the same change.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun InViewOnceTheKeyboardLeaves(r: BringIntoViewRequester, key: Any?, later: Int = 0) {
    val ime = WindowInsets.ime; val target = WindowInsets.imeAnimationTarget; val d = LocalDensity.current
    LaunchedEffect(key) {
        var shown = false
        snapshotFlow { ime.getBottom(d) == 0 && target.getBottom(d) == 0 }.distinctUntilChanged().collect { gone ->
            if (shown && !gone) return@collect
            shown = true
            repeat(1 + later) { withFrameNanos { } }
            r.bringIntoView()
        }
    }
}
