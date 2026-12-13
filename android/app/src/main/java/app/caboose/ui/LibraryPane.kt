package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.caboose.data.MediaItem
import app.caboose.data.humanSize

val MediaSaver: Saver<MediaItem?, Any> = listSaver(
    save = { m -> if (m == null) emptyList() else listOf(m.key, m.path, m.name, m.mime, m.size, m.createdAt, m.caption) },
    restore = { l -> if (l.isEmpty()) null else MediaItem(l[0] as String, l[1] as String, l[2] as String, l[3] as String, l[4] as Long, l[5] as Long, l[6] as String) })

/** An image picked in Library, beside the list. [onFull] opens the full-screen view, where it is shared and saved. */
@Composable
fun MediaPane(m: MediaItem, onFull: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Image") { TextAction("Open", onClick = onFull); IconBtn(Ic.Close, "Close image", onClick = onClose) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FileImage(m.path, Modifier.fillMaxWidth(), desc = m.caption.ifBlank { m.name }, maxHeight = 560.dp, onClick = onFull)
            if (m.caption.isNotBlank()) Text(m.caption, style = T.body, color = C.text)
            Text(humanSize(m.size), style = T.mono, color = C.text3)
        }
    }
}
