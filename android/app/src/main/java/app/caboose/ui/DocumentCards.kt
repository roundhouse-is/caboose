package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Document
import app.caboose.data.Message
import app.caboose.documents.DocCard
import app.caboose.documents.DocKind
import app.caboose.documents.DocWeb
import app.caboose.documents.DocLive
import kotlinx.coroutines.launch

/** The words on the cards of documents. */
object DocWords {
    /** Characters of a printed page. */
    private const val PAGE = 2_500
    fun pages(chars: Int): String = if (chars < PAGE * 3 / 4) "" else ((chars + PAGE / 2) / PAGE).coerceAtLeast(1).let { if (it == 1) "about 1 page" else "about $it pages" }
    /** The tags and styles of a web page are no text to read. */
    fun length(kind: String, text: String) = if (kind == DocKind.WEB) DocWeb.words(text).length else text.length
    fun line(d: DocLive): String = when (d.state) {
        DocLive.State.Writing -> pages(length(d.kind, d.text)).let { if (it.isEmpty()) "Writing" else "Writing, $it" }
        DocLive.State.Changing -> "Changing"
        DocLive.State.Done -> line(d.about, d.version, true)
        DocLive.State.Cut -> line(d.about, d.version, false)
    }
    fun line(about: String, version: Int, whole: Boolean): String =
        listOfNotNull("Version $version".takeIf { version > 1 }, "Not finished".takeIf { !whole }, about.takeIf { it.isNotBlank() }).joinToString(". ")
    /** The line for a chat or a document that was deleted, with the [documents] that go with it. */
    fun deleted(title: String, documents: Int = 0) = "Deleted: " + app.caboose.agent.shorten(title, 40) + when (documents) { 0 -> ""; 1 -> ", with 1 document"; else -> ", with $documents documents" }
    fun spoken(name: String, line: String) = listOf("Document", name, line).filter { it.isNotBlank() }.joinToString(". ")
}

/** A document that an answer wrote or changed. [there] is false once it was deleted. */
@Composable
fun DocumentRow(m: Message, there: Boolean, onOpen: (Long) -> Unit) {
    val c = remember(m.content) { DocCard.of(m) } ?: return
    Row(Modifier.fillMaxWidth().padding(start = gutter())) {
        DocumentCard(c.name, if (there) DocWords.line(c.about, c.version, c.whole) else "No longer here", onClick = if (there) ({ onOpen(c.doc) }) else null)
    }
}

/** A report from before reports were documents. Its message stays as it was and this stands in its place. */
@Composable
fun ReportRow(d: Document, onOpen: (Long) -> Unit) = Row(Modifier.fillMaxWidth().padding(start = gutter())) { DocumentCard(d.name, d.about) { onOpen(d.id) } }

@Composable
fun DocumentCard(name: String, line: String, modifier: Modifier = Modifier, busy: Boolean = false, icon: androidx.compose.ui.graphics.vector.ImageVector = Ic.Doc, /** What is new in it, with a mark. */ news: String = "", onClick: (() -> Unit)?) =
    Row(modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape)
        .then(if (onClick == null) Modifier else Modifier.focusRing(CardShape).clickable(role = Role.Button, onClickLabel = "open", onClick = onClick))
        .semantics(mergeDescendants = true) { contentDescription = if (icon == Ic.Doc) DocWords.spoken(name, line) else listOf(name, line, news).filter { it.isNotEmpty() }.joinToString(". ") }.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Image(rememberVectorPainter(icon), null, colorFilter = ColorFilter.tint(if (onClick == null) C.text3 else C.text), modifier = Modifier.size(iconSize()))
        // The description above says both, so the words are not read a second time.
        Column(Modifier.weight(1f).clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = T.bold, color = if (onClick == null) C.text2 else C.text)
            if (line.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) Lamp(C.amber, pulse = true)
                Text(line, style = T.small, color = C.text2)
            }
            if (news.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.accent); Text(news, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text) }
        }
        if (onClick != null) Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
    }

/** "Deleted: Balcony plants" with Undo. The document goes when the offer ends, or when this screen does. */
@Composable
fun DocumentUndo(desk: DocDesk, snack: SnackbarHostState) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(desk) {
        desk.removed.collect { d ->
            launch {
                var undo = false
                try { undo = snack.offerUndo(ctx, DocWords.deleted(d.name)) }
                finally { desk.settle(d, undo) }
            }
        }
    }
}
