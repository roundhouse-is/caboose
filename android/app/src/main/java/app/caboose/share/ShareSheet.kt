package app.caboose.share

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.TempResidue
import app.caboose.cards.CardsAside
import app.caboose.data.Message
import app.caboose.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

private const val ONE = "This answer"
private const val ALL = "Whole chat"

internal fun restoreTempSaid(s: Said, restore: (String) -> String): Said = s.copy(
    text = restore(s.text),
    quote = restore(s.quote),
    note = restore(s.note),
)

/** Takes the answer [m], or its whole chat, out of the app. A temporary chat saves nothing, so there a file is only handed on. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareSheet(m: Message, vm: ChatVm, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val title by vm.title.collectAsStateWithLifecycle()
    val temporary by vm.temporary.collectAsStateWithLifecycle()
    var what by remember { mutableStateOf(ONE) }
    val look = remember { CardsAside.look(ctx) }
    var busy by remember { mutableStateOf("") }
    var kept by remember { mutableStateOf<Kept?>(null) }
    var fault by remember { mutableStateOf("") }

    /** Runs [make] away from the screen. Closing the sheet stops it. */
    fun work(say: String, why: String, make: suspend (alive: () -> Unit) -> Unit) {
        if (busy.isNotEmpty()) return
        busy = say; fault = ""; kept = null
        scope.launch {
            try { withContext(Dispatchers.IO) { val c = coroutineContext; make { c.ensureActive() } } }
            catch (e: CancellationException) { throw e } catch (_: Exception) { fault = why } finally { busy = "" }
        }
    }
    fun go(i: android.content.Intent, choose: Boolean, why: String) { if (!ShareFiles.start(ctx, i, choose)) fault = why }

    fun requestExport(run: () -> Unit) {
        if (busy.isNotEmpty()) return
        TempResidue.requestCopyShareWarning(TempResidue.ExportKind.SHARE, temporary, run)
    }

    fun file(mime: String) {
        val whole = what == ALL; val dir = vm.sharing()
        val restore: (String) -> String = { text -> if (temporary) vm.restoreTempDisplayText(text) else text }
        val shownTitle = restore(title)
        val write: (() -> Unit) -> (OutputStream) -> Unit = { alive -> { out ->
            if (mime == ShareFiles.PDF) {
                val said = if (whole) ChatText.of(messages, look) else listOf(ChatText.answer(m, look))
                val shown = if (temporary) said.map { restoreTempSaid(it, restore) } else said
                ChatPdf(alive).write(if (whole) shownTitle else "", shown, out)
            } else {
                val raw = if (whole) ChatText.markdown(shownTitle, ChatText.of(messages, look)) else ChatText.words(m, look) + "\n"
                out.write(restore(raw).toByteArray())
            }
        } }
        requestExport {
            work(if (mime == ShareFiles.PDF) "Making the PDF" else "Making the file", if (temporary) "Could not make the file." else "Could not save it. Is there room left on this phone?") { alive ->
                val name = ChatText.fileName(shownTitle, restore(m.content).takeIf { !whole })
                if (temporary) { val k = ShareFiles.pass(ctx, ShareFiles.folder(ctx, dir), name, mime, write(alive)); withContext(Dispatchers.Main) { go(ShareFiles.send(ctx, k), true, ShareFiles.NO_APP) } }
                else { val k = ShareFiles.download(ctx, name, mime, write(alive)); withContext(Dispatchers.Main) { kept = k } }
            }
        }
    }
    fun words() {
        val restore: (String) -> String = { text -> if (temporary) vm.restoreTempDisplayText(text) else text }
        val shownTitle = restore(title)
        requestExport {
            work("Getting it ready", "Could not share it.") {
                val raw = if (what == ALL) ChatText.plain(shownTitle, ChatText.of(messages, look)) else ChatText.words(m, look, md = false)
                val t = restore(raw)
                val i = if (t.length <= ShareFiles.WORDS) ShareFiles.words(t, shownTitle)
                    else ShareFiles.send(ctx, ShareFiles.pass(ctx, ShareFiles.folder(ctx, vm.sharing()), ChatText.fileName(shownTitle), "text/plain") { it.write(t.toByteArray()) })
                withContext(Dispatchers.Main) { go(i, true, ShareFiles.NO_APP) }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Display("Share or save", 28)
            Segmented(listOf(ONE, ALL), what) { if (busy.isEmpty()) { what = it; kept = null; fault = "" } }
            Panel {
                ShareRow("Share as text", "To a message, a mail or notes", busy.isEmpty(), ::words); Rule()
                ShareRow(if (temporary) "Share as PDF" else "Save as PDF", "To print or to send on", busy.isEmpty()) { file(ShareFiles.PDF) }; Rule()
                ShareRow(if (temporary) "Share as a text file" else "Save as a text file", "Keeps headings and tables (Markdown)", busy.isEmpty()) { file(ShareFiles.MARKDOWN) }
            }
            // There before it says anything, so that a screen reader hears the change.
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                val k = kept
                when {
                    busy.isNotEmpty() -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.amber, pulse = true); Text(busy, style = T.small, color = C.text) }
                    fault.isNotEmpty() -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.accent); Text(fault, style = T.small, color = C.text) }
                    k != null -> Panel(border = C.green, fill = C.greenBg) {
                        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Lamp(C.green); Text("Saved to Downloads", style = T.bold, color = C.text) }
                            Text(k.name, style = T.small, color = C.text2)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextAction("Open") { go(ShareFiles.view(k), false, "${ShareFiles.NO_APP} It is in Downloads.") }
                                TextAction("Share") { go(ShareFiles.send(ctx, k), true, ShareFiles.NO_APP) }
                            }
                        }
                    }
                }
            }
            Text("Tool steps and attached files are left out." + if (temporary) " A temporary chat saves nothing on this phone." else "", style = T.small, color = C.text2)
        }
    }
}

@Composable
private fun ShareRow(title: String, detail: String, on: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).focusRing(CardShape).clickable(enabled = on, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TitleAndDetail(title, detail, Modifier.weight(1f), strong = true)
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text3), modifier = Modifier.size(18.dp))
    }
