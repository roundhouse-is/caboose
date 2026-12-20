package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.data.Memory
import java.text.SimpleDateFormat
import java.util.*

internal fun whenLabel(t: Long): String {
    val now = Calendar.getInstance(); val c = Calendar.getInstance().apply { timeInMillis = t }
    return when {
        now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR) && now.get(Calendar.YEAR) == c.get(Calendar.YEAR) -> SimpleDateFormat("HH:mm", Locale.ENGLISH).format(Date(t))
        else -> SimpleDateFormat("EEE d MMM", Locale.ENGLISH).format(Date(t))
    }
}

/** A date for a file, never a clock time, with no break inside it so the year does not stand alone on a line. */
internal fun dateLabel(t: Long): String = SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date(t)).replace(' ', '\u00A0')

@Composable
internal fun MemoryRow(m: Memory, onPin: () -> Unit, onForget: () -> Unit, onSave: (String) -> Unit) {
    var editing by remember(m.id) { mutableStateOf(false) }
    val big = bigText()
    val which = app.caboose.agent.shorten(m.text, 40)
    val actions: @Composable RowScope.() -> Unit = {
        IconBtn(Ic.Pin, "${if (m.pinned) "Unpin" else "Pin"} memory: $which", if (m.pinned) C.accentText else C.text3, onPin)
        IconBtn(Ic.Trash, "Forget memory: $which", C.text3, onForget)
    }
    val words: @Composable (Modifier) -> Unit = { mod ->
        // One group, or a screen reader says the date after the buttons.
        Column(mod.semantics { isTraversalGroup = true }.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(m.text, style = T.body, color = C.text, modifier = Modifier.clickable(onClickLabel = "Edit this memory") { editing = true })
            Text((if (m.source == "you") "you added" else "learned") + " ${SimpleDateFormat("d MMM", Locale.ENGLISH).format(Date(m.createdAt))}" + if (m.pinned) " · pinned" else "", style = T.small, color = C.text3)
        }
    }
    val ground = Modifier.fillMaxWidth().clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp)).background(C.surface).drawBehind { drawRect(if (m.pinned) androidx.compose.ui.graphics.Color(0xFFE23A22) else androidx.compose.ui.graphics.Color(0xFF8B8B7F).copy(alpha = 0.4f), size = androidx.compose.ui.geometry.Size(4.dp.toPx(), size.height)) }
    // Large text gives the words the whole width and puts the two buttons under them.
    if (big) Column(ground.padding(start = 14.dp, top = 6.dp, bottom = 2.dp, end = 4.dp)) {
        words(Modifier.fillMaxWidth())
        Row(Modifier.align(Alignment.End), content = actions)
    } else Row(ground.padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        words(Modifier.weight(1f))
        actions()
    }
    if (editing) WriteDialog("Edit memory", "What to remember", m.text, onClose = { editing = false }) { if (it.isNotBlank()) onSave(it.trim()); editing = false }
}

@Composable
fun Empty(title: String, body: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ArchMark(48.dp)
        Display(title, 28, modifier = Modifier.padding(top = 6.dp), align = TextAlign.Center)
        Text(body, style = T.small, color = C.text2, textAlign = TextAlign.Center)
    }
}
