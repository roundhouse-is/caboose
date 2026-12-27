package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.drive.DriveApi
import app.caboose.drive.DriveStore
import app.caboose.folders.*
import kotlinx.coroutines.launch

/** The words about copies in the person's drive. Pure, so that each case can be tested. */
internal object FilingWords {
    private fun count(papers: Int, mails: Int) = listOfNotNull(if (papers == 0) null else if (papers == 1) "1 paper" else "$papers papers", if (mails == 0) null else if (mails == 1) "1 mail" else "$mails mails").joinToString(" and ")
    /** What is not in [place] yet, or that all of it is. */
    fun state(wanted: List<FolderMail>, filed: Set<Long>, place: String): String {
        val (there, not) = wanted.partition { it.id in filed }; val n = not.size
        return if (n > 0) "${count(not.count { it.isPaper }, not.count { !it.isPaper })} ${if (n == 1) "is" else "are"} not in $place yet." else if (there.isEmpty()) "" else "Everything is in $place."
    }
    fun copies(n: Int) = if (n == 1) "1 copy" else "$n copies"
    /** The drive or folder of [c], also when it is not the one for backups any more. */
    fun place(c: List<Filed>) = if (c.any { it.place.startsWith("drive:") }) "Google Drive" else "the folder \"${FilingPlace.folder(c.firstOrNull()?.place.orEmpty().removePrefix("folder:"))}\""
}

/** Offers once to keep the papers in the person's drive too. After that there is one switch for each folder. */
@Composable
internal fun FilingPart(f: Folder, state: FolderState, copies: List<Filed>, ready: Boolean) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val dao = remember { FolderDesk.dao(ctx) }; val prefs = remember { Prefs.get(ctx) }
    val s by prefs.flow.collectAsStateWithLifecycle(); val drive by remember { DriveStore.get(ctx) }.view.collectAsStateWithLifecycle(); val fault by FolderFiling.fault.collectAsStateWithLifecycle()
    val place = FilingPlace.of(s, drive) ?: return; val wanted = remember(state) { FolderFiler.wanted(state) }
    fun set(on: Boolean) { prefs.update { it.copy(filingAsked = true) }; scope.launch { dao.setPlace(f.id, if (on) place.id else Folder.NOT_FILED); FolderFiling.soon(ctx) } }
    if (!s.filingAsked && f.filed.isEmpty()) {
        if (ready && wanted.isNotEmpty() && f.state == Folder.KEPT) Panel { Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (place.drive) "Keep the papers in your Drive too?" else "Keep the papers in your folder too?", style = T.bold, color = C.text)
            Text(if (place.drive) "The papers and mails of this folder then go to your Google Drive as files that you can open on a computer. They are not locked like a backup, so Google can read them." else "The papers and mails of this folder then go to ${place.name} as files that you can open on a computer. They are not locked like a backup, so whoever can open that folder can read them.", style = T.body, color = C.text2)
            ButtonPair { OutlineButton("No, thanks") { set(false) }; OutlineButton("Keep them there too") { set(true) } }
        } }
        return
    }
    val on = f.filed == place.id; val mine = copies.filter { it.place == place.id && !it.gone && it.source != Filed.DIR }; val ids = wanted.map { it.id }.toSet()
    /** Copies of what was taken out here, or of everything once the switch is off. Those at a place from before count once this place has none. */
    val left = mine.filter { if (on) it.source != Filed.PAGE && it.source !in ids else true }.ifEmpty { copies.filter { !it.gone && it.source != Filed.DIR && it.place != place.id } }; val going = copies.count { it.gone && it.source != Filed.DIR }
    Panel { Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
        SwitchRow("Papers in ${place.name} too", on, if (on) listOf(FilingWords.state(wanted, mine.map { it.source }.toSet(), place.name), "Look there for \"${DriveApi.PAPERS}\".").filter { it.isNotEmpty() }.joinToString(" ") else "They stay on this phone only.".takeIf { left.isEmpty() && going == 0 }.orEmpty(), strong = true, onChange = ::set)
        if (on && fault.isNotEmpty() && ids.any { i -> mine.none { it.source == i } }) Text(fault, style = T.small, color = C.amberText, modifier = Modifier.padding(bottom = 8.dp))
        if (going > 0) Text("${FilingWords.copies(going)} will be deleted there as soon as possible.", style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 8.dp))
        if (left.isNotEmpty() && ready) {
            Text("${FilingWords.copies(left.size)}${if (on && left[0].place == place.id) " of what you took out" else ""} ${if (left.size == 1) "is" else "are"} still in ${FilingWords.place(left)}.", style = T.small, color = C.text2)
            Box(Modifier.offset(x = (-8).dp)) { TextAction("Delete ${if (left.size == 1) "it" else "them"} there", C.text) { scope.launch { dao.setGone(left.map { it.id }, true); FolderFiling.soon(ctx) } } }
        }
    } }
}

/** Asks what happens to the copies in the drive. Without any there is nothing to ask. */
@Composable
internal fun DeleteFolder(name: String, copies: List<Filed>, onClose: () -> Unit, onDelete: (there: Boolean) -> Unit) {
    val l = copies.filter { !it.gone && it.source != Filed.DIR }; val where = FilingWords.place(l)
    AlertDialog(onDismissRequest = onClose, containerColor = C.surface, title = { Text("Delete \u201c$name\u201d?", style = T.bold, color = C.text) },
        text = { Text("${FilingWords.copies(l.size).replaceFirstChar { it.uppercase() }} of its papers and mails ${if (l.size == 1) "is" else "are"} in $where.", style = T.body, color = C.text2) },
        confirmButton = { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton("Delete here and there", Modifier.fillMaxWidth()) { onDelete(true) }
            OutlineButton("Delete only here", Modifier.fillMaxWidth()) { onDelete(false) }
            TextAction("Cancel", C.text2, onClick = onClose)
        } })
}
