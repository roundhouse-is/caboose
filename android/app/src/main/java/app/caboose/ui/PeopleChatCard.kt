package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.AppLock
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderTool
import app.caboose.folders.People
import app.caboose.folders.PeopleCard
import app.caboose.folders.PeopleNote
import app.caboose.folders.PrivateNotes
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import java.time.LocalDate

/** What a chat noted about somebody of Your people, with Undo and the way to their page, or the one question that is open before it is noted. */
@Composable
internal fun PeopleChatCard(card: PeopleCard, onUndo: () -> Unit, onPerson: (Long) -> Unit, onOpen: (Place) -> Unit = { Links.wanted.value = it }) {
    val ctx = LocalContext.current; val dao = remember { FolderDesk.dao(ctx) }
    val f = remember(card.folder) { dao.flow(card.folder) }.collectAsStateWithLifecycle(null).value
    val held = remember(card.folder) { dao.entries(card.folder) }.collectAsStateWithLifecycle(null).value ?: return
    val today = LocalDate.now(); val book = remember(held, today) { People.Book(held, today) }
    val there = f != null && f.createdAt == card.createdAt && f.state == Folder.KEPT
    // One tap writes, and the card says so when it is written.
    var tapped by remember(card) { mutableStateOf(false) }
    val applies = AppLock.revision.let { AppLock.applies(ctx) }
    val at = if (card.secret) "private" else "person"
    fun pick(id: Long) { if (!tapped) { tapped = true; onPerson(id) } }
    val lines: @Composable () -> Unit = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { card.notes.forEach { n -> val s = n.line(today)
        Column(Modifier.clearAndSetSemantics { contentDescription = "${n.head}: $s" }) { Text(n.head, style = T.small, color = C.text2); Text(s, style = T.body, color = C.text) } } } }
    Panel {
        val asks = card.state in ASKS; val opens = card.state == PeopleCard.KEPT || card.stay.isNotEmpty()
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = if (!opens) 14.dp else 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(PeopleCard.title(card), style = if (card.state == PeopleCard.UNDONE) T.small else T.bold, color = if (card.state == PeopleCard.UNDONE) C.text2 else C.text, modifier = Told.semantics { heading() })
            if (card.state != PeopleCard.UNDONE && card.notes.isNotEmpty()) lines()
            if (card.stay.isNotEmpty()) Text(card.stay, style = T.body, color = C.text)
            when {
                card.state == PeopleCard.KEPT -> Row(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (there) TextAction("Undo", C.text, "Undo, take this back from ${card.name}", onUndo)
                    if (there && book.person(card.person) != null) TextAction("Open", C.accentText, "Open the page of ${card.name}") { onOpen(Place.Folder(card.folder, "$at:${card.person}")) }
                }
                card.stay.isNotEmpty() && there && book.person(card.person) != null -> Box(Modifier.offset(x = (-8).dp)) { TextAction("Open", C.accentText, "Open the page of ${card.name}") { onOpen(Place.Folder(card.folder, "$at:${card.person}")) } }
                asks && !there -> Text("${People.NAME} is no longer open.", style = T.small, color = C.text2)
                card.state == PeopleNote.WHICH -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (card.secret) Text("It becomes a private note. ${PrivateNotes.where(applies)}", style = T.small, color = C.text2)
                    card.options.mapNotNull(book::person).forEach { p -> OutlineButton(p.name, Modifier.fillMaxWidth(), spoken = "Note it for ${p.name}") { pick(p.id) } }
                    if (card.name.isNotEmpty()) OutlineButton("Someone else", Modifier.fillMaxWidth(), spoken = "Add another ${card.name}") { pick(0) }
                }
                card.secret && (card.state == PeopleNote.NEW || card.state == PeopleNote.ASK) -> {
                    Text(PrivateNotes.where(applies) + if (card.state == PeopleNote.NEW) " ${card.name} comes to ${People.NAME}." else "", style = T.small, color = C.text2)
                    PrimaryButton("Keep as a private note", Modifier.fillMaxWidth()) { pick(card.person) }
                }
                card.state == PeopleNote.NEW -> PrimaryButton("Add ${card.name}", Modifier.fillMaxWidth()) { pick(0) }
                card.state == PeopleNote.ASK -> PrimaryButton("Keep it", Modifier.fillMaxWidth()) { pick(card.person) }
            }
        }
    }
}
private val ASKS = setOf(PeopleNote.WHICH, PeopleNote.NEW, PeopleNote.ASK)
