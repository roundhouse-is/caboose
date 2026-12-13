package app.caboose.ui

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import app.caboose.agent.Fault
import app.caboose.data.Message
import app.caboose.audio.Speakable
import kotlinx.coroutines.withTimeoutOrNull

private const val OFFER_MS = 10_000
/** Time to hear what went, and then to find the button at the other end of the screen. */
private const val HEARD_MS = 60_000

/** A screen reader has found its new place after a button that it stood on went away. */
internal const val SETTLED_MS = 800L

/** How long an offer such as Undo stays. [asked] is what the settings of the phone ask for. [listens]: a screen reader is on. */
internal fun offerMs(asked: Int, listens: Boolean): Long = (if (listens) maxOf(asked, HEARD_MS) else asked).toLong()

internal fun offerMs(ctx: Context): Long = ctx.getSystemService(AccessibilityManager::class.java).let {
    offerMs(it.getRecommendedTimeoutMillis(OFFER_MS, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS), it.isTouchExplorationEnabled)
}

/** Says [text] with Undo beside it, in place of an older offer. True when it was taken. */
internal suspend fun SnackbarHostState.offerUndo(ctx: Context, text: String): Boolean {
    currentSnackbarData?.dismiss()
    return withTimeoutOrNull(offerMs(ctx)) { showSnackbar(text, "Undo", duration = SnackbarDuration.Indefinite) == SnackbarResult.ActionPerformed } ?: false
}

/** What a screen reader says when an answer has come, or when none did. */
internal fun spokenEnd(m: Message): String =
    if (m.kind == "error") "${Fault.title(m)}. ${m.content}" else "Caboose: " + Speakable.of(m.content).take(600).ifBlank { "Done." }
