package app.caboose.ui

import android.graphics.Rect as AndroidRect
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.caboose.calendar.CalendarText

/** An answer whose words can be held to select, and whose chips copy with a tap. [onAsk] gets the part to ask about. */
@Composable
fun AnswerText(text: String, files: () -> java.io.File? = { null }, search: ((String) -> Unit)? = null, onAsk: (String) -> Unit) {
    val shown = remember(text) { CalendarText.shown(text) }
    Selectable(remember(shown) { parseBlocks(shown) }, "Ask about this", files, onAsk) { CompositionLocalProvider(LocalWebSearch provides search) { Markdown(shown) } }
}

/** What a part of a text can be handed to, under the name [label]. */
internal class AskPart(val label: String, val ask: (String) -> Unit)
internal val LocalAskPart = staticCompositionLocalOf<AskPart?> { null }

/** Words are selected by holding and dragging, which a screen reader has no way for. It finds the same among the actions of each part. */
@Composable
internal fun Modifier.askable(words: String, more: List<CustomAccessibilityAction> = emptyList()): Modifier {
    val to = LocalAskPart.current
    val all = listOfNotNull(to?.let { CustomAccessibilityAction(it.label) { it.ask(words); true } }) + more
    return if (all.isEmpty()) this else semantics { customActions = all }
}

/** [content] draws [blocks]. [ask] is the entry that hands the selected part to [onAsk]. */
@Composable
internal fun Selectable(blocks: List<Block>, ask: String, files: () -> java.io.File?, onAsk: (String) -> Unit, content: @Composable () -> Unit) {
    val view = LocalView.current
    val real = LocalClipboardManager.current
    val go by rememberUpdatedState(onAsk)
    val bar = remember(view, ask) { SelectBar(view, ask) }
    val listed = remember(blocks) { ListedTables() }
    val clip = remember(real, blocks, bar) { SelectClip(real, blocks, listed, bar) { go(it) } }
    val part = remember(ask) { AskPart(ask) { go(it) } }
    DisposableEffect(bar) { onDispose { bar.hide() } }
    CompositionLocalProvider(LocalTextToolbar provides bar, LocalClipboardManager provides clip, LocalChartFiles provides files, LocalAskPart provides part, LocalListed provides listed) { SelectionContainer(Modifier.stayPut()) { content() } }
}

/**
 * Holding a word gives the whole answer the focus, and the list would then scroll to show all of it, away from the finger. An answer
 * that can be seen is told to be where it is. A link inside it that gets the focus is still scrolled to.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.stayPut(): Modifier {
    val here = remember { object { var at: LayoutCoordinates? = null } }
    val responder = remember {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect {
                val c = here.at?.takeIf { it.isAttached } ?: return localRect
                if (localRect.height < c.size.height) return localRect
                val seen = c.boundsInWindow()
                return if (seen.isEmpty) localRect else Rect(c.windowToLocal(seen.center), 0f)
            }
            override suspend fun bringChildIntoView(localRect: () -> Rect?) {}
        }
    }
    return onGloballyPositioned { here.at = it }.bringIntoViewResponder(responder)
}

/** Takes what the selection copies. Compose gives the selected words to nothing but the clipboard, so a question about them comes this way too. */
private class SelectClip(private val real: ClipboardManager, private val answer: List<Block>, private val listed: ListedTables, private val bar: SelectBar, private val onAsk: (String) -> Unit) : ClipboardManager by real {
    override fun setText(annotatedString: AnnotatedString) {
        val t = rejoin(unpadded(annotatedString.text, answer), pieces(answer, listed.tables))
        if (bar.asking) onAsk(t) else real.setText(AnnotatedString(t))
    }
}

/** The selected words without the room that [CHIP_PAD] makes in a chip, unless the answer has that space of its own. */
internal fun unpadded(selected: String, answer: List<Block>): String =
    if (CHIP_PAD !in selected || pieces(answer).any { CHIP_PAD in it.text }) selected else selected.replace(CHIP_PAD.toString(), "")

/** The bar over a selection: Copy, Ask about this, Select all. It is the bar of Android itself, with one entry more than Compose gives it. */
private class SelectBar(private val view: View, private val label: String) : TextToolbar {
    /** True while the words are fetched for a question and not for the clipboard. */
    var asking = false; private set
    private var mode: ActionMode? = null
    private var rect = Rect.Zero
    private var copy: (() -> Unit)? = null
    private var all: (() -> Unit)? = null
    override var status = TextToolbarStatus.Hidden; private set

    override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
        val sameEntries = (all == null) == (onSelectAllRequested == null)
        this.rect = rect; copy = onCopyRequested; all = onSelectAllRequested
        status = TextToolbarStatus.Shown
        val m = mode
        if (m == null) mode = view.startActionMode(callback, ActionMode.TYPE_FLOATING) else { if (!sameEntries) m.invalidate(); m.invalidateContentRect() }
    }

    override fun hide() { status = TextToolbarStatus.Hidden; mode?.finish(); mode = null }

    private val callback = object : ActionMode.Callback2() {
        private fun fill(menu: Menu) {
            menu.clear()
            menu.add(0, COPY, 0, "Copy"); menu.add(0, ASK, 1, label)
            if (all != null) menu.add(0, ALL, 2, "Select all")
            for (i in 0 until menu.size()) menu.getItem(i).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean { fill(menu); return true }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean { fill(menu); return true }
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (item.itemId) {
                COPY -> copy?.invoke()
                ASK -> { asking = true; try { copy?.invoke() } finally { asking = false } }
                // The bar stays for what is selected next.
                ALL -> { all?.invoke(); return true }
            }
            mode.finish()
            return true
        }
        override fun onDestroyActionMode(mode: ActionMode) { if (this@SelectBar.mode === mode) this@SelectBar.mode = null; status = TextToolbarStatus.Hidden }
        override fun onGetContentRect(mode: ActionMode, view: View, out: AndroidRect) = out.set(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
    }

    private companion object { const val COPY = 1; const val ASK = 2; const val ALL = 3 }
}

/** The bar that marks words as quoted, on the side where reading starts. */
@Composable
internal fun Modifier.quoteBar(color: Color): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return drawBehind { val w = 3.dp.toPx(); drawRect(color, Offset(if (rtl) size.width - w else 0f, 0f), Size(w, size.height)) }.padding(start = 12.dp)
}

/** A quote on a few lines, whatever breaks it has. */
private fun flat(quote: String) = quote.replace(Regex("\\s+"), " ")

/** Above the text box: the part of an answer that goes with the next message. */
@Composable
fun QuoteStrip(quote: String, onRemove: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).quoteBar(C.accent).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Stencil("About this part")
        Text(flat(quote), style = T.small, color = C.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    IconBtn(Ic.Close, "Remove the quote", C.text2, onRemove)
}

/** What a person wrote, in the colours of their bubble, with the part it is about above it. */
@Composable
internal fun SentWords(content: String) {
    val (quote, typed) = remember(content) { Quote.split(content) }
    // A chat is gone through from one question to the next, as by its headings.
    @Composable fun words() = Text(typed, style = T.body, color = C.onInv, modifier = Modifier.semantics { heading() })
    if (quote.isEmpty()) { words(); return }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(flat(quote), style = T.small, color = C.onInv, maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.quoteBar(C.accent).semantics { contentDescription = "About this part: $quote" })
        words()
    }
}
