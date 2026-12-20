package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.folders.FolderDesk
import app.caboose.folders.ReadCause
import app.caboose.folders.ReadLine
import app.caboose.folders.ReadState
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.flow.MutableStateFlow

/** What drives the one status line at the top of a folder, before it becomes words. */
data class ReadStatus(
    val state: ReadState,
    val cause: ReadCause? = null,
    val name: String = "Gmail",
    val time: String = "",
    val count: Int = 0,
    val of: Int = 0,
    val others: String = "",
    val more: Int = 0,
)

/** The status of each folder that has one. Reading, retrying and the page all write it here. */
object FolderReadStatus {
    val flow = MutableStateFlow<Map<Long, ReadStatus>>(emptyMap())

    fun set(id: Long, status: ReadStatus) { flow.value = flow.value + (id to status) }
    fun update(id: Long, f: (ReadStatus) -> ReadStatus) { flow.value[id]?.let { set(id, f(it)) } }
    fun clear(id: Long) { flow.value = flow.value - id }
    fun clear() { flow.value = emptyMap() }
    fun one(id: Long): ReadStatus? = flow.value[id]
}

/** The one status line under the title of a folder: at most two short lines and one button. */
@Composable
fun FolderReadLine(id: Long, onWhere: () -> Unit = {}) {
    val all by FolderReadStatus.flow.collectAsStateWithLifecycle()
    val s = all[id] ?: return
    val words = ReadLine.of(s.state, cause = s.cause, name = s.name, time = s.time, count = s.count, of = s.of, others = s.others, more = s.more)
    val ctx = LocalContext.current
    FolderReadLineView(s, words, onOpen = onWhere, onAction = { label ->
        when (label) {
            "Try now" -> FolderDesk.look(ctx, id, now = true)
            "Look further back" -> app.caboose.shop.ShopFind.find(ctx, id, days = 730, max = 600)
            "Sign in again" -> Links.wanted.value = Place.Mail("")
            "Connections" -> Links.wanted.value = Place.Connections("")
            "Where to look" -> onWhere()
        }
    })
}

@Composable
internal fun FolderReadLineView(s: ReadStatus, words: ReadLine, onOpen: (() -> Unit)? = null, onAction: (String) -> Unit) {
    val stacked = bigText()
    val cardMod = Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape)
        .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = "open where to look", onClick = onOpen) else Modifier)
        .padding(12.dp)
    Column(cardMod, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(end = 2.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            when (words.lamp) {
                "amber" -> Box(Modifier.padding(top = 6.dp)) { Lamp(C.amber, pulse = s.state == ReadState.READING) }
                "green" -> Box(Modifier.padding(top = 6.dp)) { Lamp(C.green) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(words.line, style = T.bold, color = C.text)
                if (words.second.isNotEmpty()) Text(words.second, style = T.small, color = C.text2)
            }
        }
        if (s.state == ReadState.READING) {
            val fraction = if (s.of > 0) (s.count.toFloat() / s.of).coerceIn(0f, 1f) else 0f
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.line)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(C.amber))
            }
        }
        if (words.button.isNotEmpty()) {
            if (stacked) OutlineButton(words.button, Modifier.fillMaxWidth()) { onAction(words.button) }
            else OutlineButton(words.button) { onAction(words.button) }
        }
    }
}
