package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.folders.PrivatePapers
import java.io.File

/** A text too long to be read in a bubble rides in the message as a card with its first words as the name. */
object Paste {
    /** About one and a half screens of a phone. Past that a person scrolls over a bubble and does not read it. */
    private const val LINES = 50
    private const val WIDTH = 38
    private const val NAME = 40

    fun long(text: String): Boolean = text.length > LINES * WIDTH || text.lineSequence().sumOf { it.length / WIDTH + 1 } > LINES

    class Put(val rest: String, val text: String)
    /** What came into the text box at once between [before] and [now], when it is long. Typing never is. */
    fun of(before: String, now: String): Put? {
        if (!long(now)) return null
        val head = before.commonPrefixWith(now); val tail = before.substring(head.length).commonSuffixWith(now.substring(head.length))
        val text = now.substring(head.length, now.length - tail.length)
        return if (long(text)) Put(head + tail, text) else null
    }

    fun card(text: String, taken: Collection<String>): Attachment.Doc = Attachment.Doc(DocMessage.unused(name(text), taken), doc(text))
    fun doc(text: String): DocText = DocText.ofLines(text).let { DocText(it.unit, it.pages, it.total, pasted = true) }
    fun text(d: DocText): String = d.pages.joinToString("\n")

    private fun name(text: String): String {
        val line = DocMessage.name(text.lineSequence().firstOrNull { l -> l.any(Char::isLetterOrDigit) }.orEmpty().take(NAME * 4))
        return if (line.length <= NAME) line else line.take(NAME).let { it.substringBeforeLast(' ', it) }.trimEnd(',', ';', ':', '.', ' ') + "…"
    }
}

/** The pasted text over the whole screen, to read and to change before it is sent. */
@Composable
internal fun PasteEditor(text: String, onText: (String) -> Unit, onDone: () -> Unit) {
    FullScreenDialog(C.bg, onDone) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Pasted text", style = T.bold, color = C.text, modifier = Modifier.weight(1f).semantics { heading() })
                TextAction("Done", onClick = onDone)
            }
            BasicTextField(text, onText, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent),
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).semantics { contentDescription = "Pasted text" })
        }
    }
}

/** The words of a file that was sent, as the app keeps them. */
@Composable
internal fun SentFile(name: String, path: File, onClose: () -> Unit) = FullScreenDialog(C.bg, onClose) {
    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ic.Close, "Close", C.text, onClose)
            Text(name, style = T.bold, color = C.text, modifier = Modifier.weight(1f).semantics { heading() })
            LocalPrivacy.current?.let { p -> PrivatePapers.kept(path).let { f -> p.action(asks(f), onClose) { listOf(PrivatePapers.key(f)) } } }?.let { MoreMenu(listOf(it), C.text, "More for $name") }
        }
        FileWords(path.path, Modifier.weight(1f).fillMaxWidth())
    }
}

/** The words of a mail that still waits beside the text box. */
@Composable
internal fun SentText(name: String, text: app.caboose.docs.DocText, onClose: () -> Unit) = FullScreenDialog(C.bg, onClose) {
    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Ic.Close, "Close", C.text, onClose)
            Text(name, style = T.bold, color = C.text, modifier = Modifier.weight(1f).semantics { heading() })
        }
        androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            items(text.pages.size) { i -> androidx.compose.foundation.text.selection.SelectionContainer { Text(app.caboose.docs.ChatMail.shown(text, i), style = T.body, color = C.text) } }
        }
    }
}
