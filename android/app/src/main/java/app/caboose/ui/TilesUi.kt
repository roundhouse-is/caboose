package app.caboose.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.agent.SendQueue
import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import app.caboose.data.Message
import app.caboose.folders.PrivatePapers
import java.io.File

/** Which images the viewer shows and where it starts. */
data class Viewing(val paths: List<String>, val at: Int = 0, /** A photo of the person, and none that a model made. */ val own: Boolean = false)

/** Two to four takes of one prompt, two to a row. [active] is whether they are being made right now. */
@Composable
fun TileGrid(m: Message, active: Boolean, onRetry: (Int) -> Unit, onOpen: (Viewing) -> Unit) {
    val tiles = remember(m.tiles, active) { Tiles.decode(m.tiles).let { if (active) it else Tiles.settle(it) } }
    val ready = tiles.filter { it.state == Tile.READY }.map { it.path }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.withIndex().chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (i, t) ->
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(CardShape).background(C.surface2).border(2.dp, if (t.state == Tile.FAILED) C.accent else C.line, CardShape)) {
                        when (t.state) {
                            Tile.READY -> FileImage(t.path, Modifier.fillMaxSize(), 600, desc = "Image ${i + 1} of ${tiles.size}. ${m.content}", fill = true) { onOpen(Viewing(ready, ready.indexOf(t.path).coerceAtLeast(0))) }
                            Tile.DELETED -> Text("Picture deleted", style = T.small, color = C.text2, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(8.dp))
                            Tile.MAKING -> Row(Modifier.align(Alignment.Center).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.amber, pulse = true); Stencil(Tiles.label(i, tiles.size), C.text) }
                            else -> Column(Modifier.align(Alignment.Center).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.accent); Stencil("Fault", C.accentText) }
                                if (t.why.isNotBlank()) Text(t.why, style = T.small, color = C.text2, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
                                if (!active) TextAction("Retry") { onRetry(i) }
                            }
                        }
                        if (t.state == Tile.READY) Box(Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(4.dp)).background(Coal950).padding(horizontal = 6.dp, vertical = 2.dp)) { Stencil("${i + 1}", Color.White) }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** The line above the text box for a pick that cannot run right now. */
@Composable
fun NeedsGateway(text: String = SendQueue.NEEDS) = Text(text, style = T.small, color = C.accentText, modifier = Modifier.padding(vertical = 4.dp))

/** The full-screen viewer. Swipes between takes of one request; Share and Save act on the one shown. */
@Composable
fun ImageViewer(v: Viewing, canSave: Boolean = true, onChange: ((String) -> Unit)? = null, tempShareDir: java.io.File? = null, onClose: () -> Unit) = AppLockUi.UnderLock(v.paths.any { asks(File(it)) }, onClose) {
    val ctx = LocalContext.current
    val pager = rememberPagerState(initialPage = v.at) { v.paths.size }
    FullScreenDialog(Coal950, onClose) {
        Column(Modifier.fillMaxSize().background(Coal950).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                IconBtn(Ic.Close, "Close", Color.White, onClose)
                if (v.paths.size > 1) Stencil("${pager.currentPage + 1} of ${v.paths.size}", Color.White)
                Row {
                    val path = v.paths.getOrNull(pager.currentPage)
                    if (path != null && onChange != null) TextAction("Change", Color.White) { onChange(path); onClose() }
                    val mark = if (path != null && v.own) LocalPrivacy.current?.action(asks(File(path)), onClose) { listOf(PrivatePapers.key(File(path))) } else null
                    // At the largest text a third thing has no room beside the two.
                    val inside = mark != null && bigText()
                    if (path != null && !inside) TextAction("Share", Color.White) { shareImage(ctx, path, tempShareDir) }
                    if (path != null && canSave && !inside) TextAction("Save", Color.White) { saveImage(ctx, path) }
                    if (path != null && mark != null) MoreMenu(listOfNotNull(mark, MsgAction("Share") { shareImage(ctx, path, tempShareDir) }.takeIf { inside }, MsgAction("Save") { saveImage(ctx, path) }.takeIf { inside && canSave }), Color.White, "More for this photo")
                }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { i ->
                Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) { FileImage(v.paths[i], Modifier.fillMaxWidth(), 2048) }
            }
        }
        CopyShareWarningDialog()
    }
}
