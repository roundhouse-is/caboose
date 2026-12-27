package app.caboose.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.caboose.agent.Fault
import app.caboose.data.Message
import app.caboose.audio.Speakable
import kotlinx.coroutines.withTimeoutOrNull

private const val OFFER_MS = 10_000
/** Time to hear what went, and then to find the button at the other end of the screen. */
private const val HEARD_MS = 60_000

/** A screen reader has said what a press changed where it stands, such as the new name of a button, or the place it went to. */
internal const val SETTLED_MS = 800L

/** How long an offer such as Undo stays. [asked] is what the settings of the phone ask for. [listens]: a screen reader is on. */
internal fun offerMs(asked: Int, listens: Boolean): Long = (if (listens) maxOf(asked, HEARD_MS) else asked).toLong()

/** A screen reader is on. */
internal fun listens(ctx: Context): Boolean = ctx.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled

internal fun offerMs(ctx: Context): Long = ctx.getSystemService(AccessibilityManager::class.java).let {
    offerMs(it.getRecommendedTimeoutMillis(OFFER_MS, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS), listens(ctx))
}

/** Says [text] with Undo beside it, in place of an older offer. True when it was taken. With [stays] it waits until it is swiped away or its page is left. */
internal suspend fun SnackbarHostState.offerUndo(ctx: Context, text: String, stays: Boolean = false): Boolean {
    currentSnackbarData?.dismiss()
    suspend fun taken() = showSnackbar(text, "Undo", duration = SnackbarDuration.Indefinite) == SnackbarResult.ActionPerformed
    return if (stays) taken() else withTimeoutOrNull(offerMs(ctx)) { taken() } ?: false
}

/** Where [snack] shows. With large text the button goes below, so that the words keep the width. A message longer than the room can be scrolled, and one that is swiped goes at once. */
@Composable
internal fun PassingMessage(snack: SnackbarHostState, modifier: Modifier) = SnackbarHost(snack, modifier.verticalScroll(rememberScrollState())) { data ->
    Swiped({ data.dismiss() }) { Snackbar(data, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), actionOnNewLine = bigText(), shape = RoundedCornerShape(14.dp), containerColor = C.inv, contentColor = C.onInv, actionColor = C.onInv, actionContentColor = C.onInv) }
}

/** A line that a swipe to either side takes away. */
@Composable
internal fun Swiped(onGone: () -> Unit, line: @Composable () -> Unit) {
    val gone by rememberUpdatedState(onGone)
    val swipe = rememberSwipeToDismissBoxState()
    LaunchedEffect(swipe.currentValue) { if (swipe.currentValue != SwipeToDismissBoxValue.Settled) gone() }
    SwipeToDismissBox(swipe, backgroundContent = {}) { line() }
}

/**
 * A page with a passing message over its foot, just above what is fixed under it. Nothing moves for the message. [page] leaves the given
 * room at its end, so that its last row can be scrolled free. The room stays when the message goes, as the end of the page would jump.
 * [inset] keeps the message off the bar of the system where nothing is fixed under the page.
 */
@Composable
internal fun UnderMessage(modifier: Modifier, inset: Modifier = Modifier, message: @Composable () -> Unit, page: @Composable BoxScope.(room: Dp) -> Unit) {
    var room by remember { mutableIntStateOf(0) }
    Box(modifier) {
        page(with(LocalDensity.current) { room.toDp() })
        Column(Modifier.align(Alignment.BottomCenter).then(inset).fillMaxWidth().onSizeChanged { room = maxOf(room, it.height) }) { message() }
    }
}

/** What a screen reader says when an answer has come, or when none did. */
internal fun spokenEnd(m: Message): String =
    if (m.kind == "error") "${Fault.title(m)}. ${m.content}" else "Caboose: " + Speakable.of(m.content).take(600).ifBlank { "Done." }
