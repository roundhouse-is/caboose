package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.caboose.agent.ImageChange
import app.caboose.agent.Source
import app.caboose.data.Message

/** What Make a picture starts from, above the text box: the attached photo if there is one, else the image it would change. */
@Composable
fun ImageStart(vm: ChatVm, messages: List<Message>, photos: Int, sees: Boolean) {
    if (photos > 0) {
        var edits by remember { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(Unit) { edits = vm.editsPhotos() }
        ImageChange.photoNote(photos, edits, sees)?.let { Text(it, style = T.small, color = C.text2, modifier = Modifier.padding(top = 6.dp)) }
    } else vm.changing(messages)?.let { ChangeChip(it, vm::dropChange) }
}

@Composable
private fun ChangeChip(s: Source, onDrop: () -> Unit) {
    Row(Modifier.padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).border(2.dp, C.line, RoundedCornerShape(14.dp)).background(C.surface).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(10.dp))) { FileImage(s.path, Modifier.fillMaxSize(), 160, desc = s.prompt, fill = true) }
        Text(s.take?.let { "Change image ${it + 1}" } ?: "Change this image", style = T.small, color = C.text)
        IconBtn(Ic.Close, "Do not change this image", C.text2, onDrop)
    }
}

/** Where a changed image came from, as a link to it, what the server could not do with a photo and where to change that, and the way out when the words may not have been a change. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MadeLine(m: Message, canDraw: Boolean, onSource: (Long) -> Unit, onModels: () -> Unit, onNew: () -> Unit) {
    val made = remember(m.made) { ImageChange.decode(m.made) }
    val label = ImageChange.label(made)
    val note = ImageChange.note(made)
    if (label == null && note == null) return
    note?.let { Text(it, style = T.small, color = C.text2) }
    FlowRow(verticalArrangement = Arrangement.Center) {
        label?.let { TextAction(it, C.text2) { onSource(made!!.from) } }
        if (note != null) TextAction("Use another server", onClick = onModels)
        if (made!!.unsure && canDraw) TextAction("New picture", onClick = onNew)
    }
}
