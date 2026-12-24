package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.caboose.docs.Reading

/** A name without one is that of a pasted text, or of a file that is read as text. */
private val ending = Regex("\\.([A-Za-z0-9]{1,5})$")
private val DocShape = RoundedCornerShape(10.dp)

/** A file with what was read of it, so nobody has to guess how much the model gets to see. */
@Composable
internal fun DocCard(name: String, status: String, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null, /** Private, and the lock is shut. */ locked: Boolean = false, onRemove: (() -> Unit)? = null) {
    Row(modifier.clip(DocShape).background(C.surface).border(2.dp, C.line, DocShape), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f, fill = false).then(if (onOpen == null) Modifier else Modifier.focusRing(DocShape).clickable(onClickLabel = if (locked) "unlock and open" else "Read it", role = Role.Button, onClick = onOpen)).heightIn(min = 48.dp).padding(start = 10.dp, end = if (onRemove == null) 10.dp else 2.dp, top = 8.dp, bottom = 8.dp).then(if (locked) Modifier.semantics(mergeDescendants = true) { contentDescription = PrivateWords.locked(name) } else Modifier.semantics(mergeDescendants = true) {}),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val kind = ending.find(name)?.groupValues?.get(1)?.uppercase()?.take(4) ?: "TEXT"
            if (locked) androidx.compose.material3.Icon(Ic.Lock, null, tint = C.text, modifier = Modifier.size(iconSize(24)))
            else Box(Modifier.clip(RoundedCornerShape(4.dp)).background(C.accentFill).padding(horizontal = 6.dp, vertical = 5.dp).clearAndSetSemantics {}) { Text(kind, style = T.label, color = C.onAccent, maxLines = 1) }
            Column(Modifier.weight(1f, fill = false)) {
                if (locked) { Text(name, style = T.bold, color = C.text, modifier = Modifier.clearAndSetSemantics {}); Text(status, style = T.small, color = C.text2, modifier = Modifier.clearAndSetSemantics {}); return@Column }
                Text(name, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text, maxLines = upTo(1), overflow = TextOverflow.Ellipsis)
                if (status.isNotBlank()) Text(status, style = T.small, color = C.text2, maxLines = upTo(4), overflow = TextOverflow.Ellipsis)
            }
        }
        if (onRemove != null) IconBtn(Ic.Close, "Remove $name", C.text2, onClick = onRemove)
    }
}

/** Shown while a file is read. Closing it stops the reading. */
@Composable
internal fun ReadingLine(r: Reading, onStop: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp).clearAndSetSemantics {}, color = C.accent, strokeWidth = 2.dp)
        // The name is said once. The count changes too fast to be read out.
        Text(r.line, style = T.small, color = C.text, maxLines = upTo(2), overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).clearAndSetSemantics { liveRegion = LiveRegionMode.Polite; this[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription] = listOf("Reading ${r.name}") })
        IconBtn(Ic.Close, "Stop reading ${r.name}", C.text2, onClick = onStop)
    }
}
