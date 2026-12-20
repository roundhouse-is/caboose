package app.caboose.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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

/** Says [text] with Undo beside it, in place of an older offer. True when it was taken. */
internal suspend fun SnackbarHostState.offerUndo(ctx: Context, text: String): Boolean {
    currentSnackbarData?.dismiss()
    return withTimeoutOrNull(offerMs(ctx)) { showSnackbar(text, "Undo", duration = SnackbarDuration.Indefinite) == SnackbarResult.ActionPerformed } ?: false
}

/** Where [snack] shows. With large text the button goes below, so that the words keep the width. A message longer than the room can be scrolled. */
@Composable
internal fun PassingMessage(snack: SnackbarHostState, modifier: Modifier) = SnackbarHost(snack, modifier.verticalScroll(rememberScrollState())) {
    Snackbar(it, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), actionOnNewLine = bigText(), shape = RoundedCornerShape(14.dp), containerColor = C.inv, contentColor = C.onInv, actionColor = C.onInv, actionContentColor = C.onInv)
}

/** What a screen reader says when an answer has come, or when none did. */
internal fun spokenEnd(m: Message): String =
    if (m.kind == "error") "${Fault.title(m)}. ${m.content}" else "Caboose: " + Speakable.of(m.content).take(600).ifBlank { "Done." }
