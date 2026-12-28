package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.caboose.agent.ImageChange
import app.caboose.agent.Role
import app.caboose.agent.Source
import app.caboose.data.Message

/** What Make a picture starts from, above the text box: the attached photo if there is one, else the image it would change. */
@Composable
fun ImageStart(vm: ChatVm, messages: List<Message>, photos: Int, /** Whether the server changes photos, null while nobody knows. */ edits: Boolean?, sees: Boolean) {
    if (photos > 0) {
        ImageChange.photoNote(photos, edits, sees)?.let { Text(it, style = T.small, color = C.text2, modifier = Modifier.padding(top = 6.dp)) }
    } else vm.changing(messages)?.let { ChangeChip(it, vm::dropChange) }
}

/**
 * Several pictures for one change, each with a name that says what happens to it. A tap makes it the one that is changed, and the cross
 * takes it away. [made] is the picture of the chat, which is null for both calls. In large text they stand one under the other.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PictureRoles(made: Source?, photos: List<Attachment.Image>, most: Int, stacked: Boolean, hint: Boolean, onTurn: (Int?) -> Unit, onDrop: (Int?) -> Unit) {
    val roles = Role.of(made != null, photos.size, photos.indexOfFirst { it.turned }.takeIf { it >= 0 }, most)
    val all = (if (made != null) listOf<Int?>(null) else emptyList()) + photos.indices
    @Composable fun one(at: Int?, role: Role) {
        val what = if (at == null) "Image of this chat: ${made!!.prompt.take(120)}" else if (photos.size == 1) "Your photo" else "Your photo ${at + 1}"
        val drop = if (at == null) "Do not use this image" else if (photos.size == 1) "Remove photo" else "Remove photo ${at + 1}"
        val on = role == Role.Changed
        val tap = Modifier.selectable(on, role = androidx.compose.ui.semantics.Role.RadioButton) { onTurn(at) }.clearAndSetSemantics { contentDescription = what; stateDescription = role.words }
        val picture = @Composable {
            Box(Modifier.size(84.dp).border(if (on) 3.dp else 2.dp, if (on) C.text else C.line, RoundedCornerShape(18.dp)).padding(if (on) 6.dp else 2.dp).clip(RoundedCornerShape(if (on) 12.dp else 16.dp)).background(C.surface2)) {
                if (at == null) FileImage(made!!.path, Modifier.fillMaxSize(), 256, desc = "", fill = true) else AttachThumb(photos[at].uri, Modifier.fillMaxSize())
            }
        }
        val name = @Composable { m: Modifier -> Text(role.words, style = if (on) T.small.copy(fontWeight = FontWeight.Bold) else T.small, color = if (on) C.text else C.text2, modifier = m) }
        if (stacked) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(tap.weight(1f).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { picture(); name(Modifier.weight(1f)) }
            IconBtn(Ic.Close, drop, C.text) { onDrop(at) }
        } else Box(Modifier.width(108.dp)) {
            Column(tap.padding(top = 12.dp)) { picture(); name(Modifier.padding(top = 6.dp)) }
            Box(Modifier.align(Alignment.TopEnd).size(48.dp).clip(CircleShape).clickable(onClickLabel = null, role = androidx.compose.ui.semantics.Role.Button) { onDrop(at) }.semantics { contentDescription = drop }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(26.dp).background(C.text, CircleShape), contentAlignment = Alignment.Center) { Icon(Ic.Close, null, tint = C.bg, modifier = Modifier.size(16.dp)) }
            }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        // More than two leave no room for the words, so they scroll and the third shows a part of itself.
        if (stacked) Column((if (all.size > 2) Modifier.heightIn(max = 230.dp).verticalScroll(rememberScrollState()) else Modifier).selectableGroup()) { all.forEachIndexed { i, at -> one(at, roles[i]) } }
        else FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) { all.forEachIndexed { i, at -> one(at, roles[i]) } }
        if (hint) Text(Role.hint(roles.size, most), style = T.small, color = C.text2, modifier = Modifier.padding(top = 6.dp))
    }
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
