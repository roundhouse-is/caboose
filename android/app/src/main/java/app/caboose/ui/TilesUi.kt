package app.caboose.ui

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
import androidx.compose.ui.unit.sp
import app.caboose.agent.SendQueue
import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import app.caboose.data.Message

/** Which images the viewer shows and where it starts. */
data class Viewing(val paths: List<String>, val at: Int = 0)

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
                            Tile.READY -> FileImage(t.path, Modifier.fillMaxSize(), 600, desc = "Image ${i + 1} of ${tiles.size}. ${m.content}") { onOpen(Viewing(ready, ready.indexOf(t.path).coerceAtLeast(0))) }
                            Tile.MAKING -> Row(Modifier.align(Alignment.Center).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.amber, pulse = true); Stencil(Tiles.label(i, tiles.size), C.text) }
                            else -> Column(Modifier.align(Alignment.Center).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.accent); Stencil("Fault", C.accentText) }
                                if (t.why.isNotBlank()) Text(t.why, style = T.small.copy(fontSize = 12.sp), color = C.text2, maxLines = 2)
                                if (!active) TextAction("Retry") { onRetry(i) }
                            }
                        }
                        if (t.state == Tile.READY) Box(Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(4.dp)).background(Coal950.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp)) { Stencil("${i + 1}", Color.White) }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** How many to draw, with what it costs in time. */
@Composable
fun ImageCount(n: Int, onPick: (Int) -> Unit) {
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Stencil("Images")
        for (i in 1..Tiles.MAX) Chip("$i", n == i, Modifier.semantics { contentDescription = if (i == 1) "1 image" else "$i images" }) { onPick(i) }
    }
    Tiles.cost(n)?.let { Text(it, style = T.small, color = C.text2, modifier = Modifier.padding(top = 4.dp)) }
}

/** The line under the composer row for a mode that cannot run right now. */
@Composable
fun NeedsGateway() = Text(SendQueue.NEEDS, style = T.small, color = C.accentText, modifier = Modifier.padding(top = 6.dp))

/** The full-screen viewer. Swipes between takes of one request; Share and Save act on the one shown. */
@Composable
fun ImageViewer(v: Viewing, canSave: Boolean = true, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pager = rememberPagerState(initialPage = v.at) { v.paths.size }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Coal950).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                IconBtn(Ic.Close, "Close", Color.White, onClose)
                if (v.paths.size > 1) Stencil("${pager.currentPage + 1} of ${v.paths.size}", Color.White)
                Row {
                    val path = v.paths.getOrNull(pager.currentPage)
                    if (path != null) TextAction("Share", Color.White) { shareImage(ctx, path) }
                    if (path != null && canSave) TextAction("Save", Color.White) { saveImage(ctx, path) }
                }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { i ->
                Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) { FileImage(v.paths[i], Modifier.fillMaxWidth(), 2048) }
            }
        }
    }
}
