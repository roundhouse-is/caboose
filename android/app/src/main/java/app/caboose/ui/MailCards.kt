package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.cards.FactRow
import app.caboose.docs.ChatMail
import app.caboose.folders.BillsPage
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderState
import app.caboose.folders.MailAdd
import app.caboose.folders.MailsAdded
import app.caboose.mail.MailFound
import app.caboose.mail.MailHub
import app.caboose.mail.MailToolException
import app.caboose.mail.PickFor
import app.caboose.net.told
import app.caboose.mail.PickRow
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val shape = RoundedCornerShape(14.dp)

/** The mails of a message, one card each, or a single one from the fourth on. [onRemove] is there before it is sent. [locked] shows no word of them. */
@Composable
internal fun MailCards(cards: List<ChatMail.Card>, modifier: Modifier = Modifier, locked: Boolean = false, onOpen: (ChatMail.Card) -> Unit, onRemove: ((ChatMail.Card) -> Unit)? = null) {
    if (cards.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (cards.size <= ChatMail.CARDS) cards.forEach { MailCardRow(it, locked, onOpen, onRemove) }
        else { val (title, who) = ChatMail.many(cards); Framed("$title. $who", "see them", { all = true }) { Text(title, style = T.bold, color = C.text); Text(who, style = T.small, color = C.text2, maxLines = 3, overflow = TextOverflow.Ellipsis) } }
    }
    if (all && cards.isNotEmpty()) PickSheet(ChatMail.many(cards).first, { all = false }) { cards.forEach { c -> MailCardRow(c, locked, { all = false; onOpen(it) }, onRemove) } }
}

@Composable
private fun MailCardRow(c: ChatMail.Card, locked: Boolean, onOpen: (ChatMail.Card) -> Unit, onRemove: ((ChatMail.Card) -> Unit)?) {
    if (locked) { Framed("A mail, locked", "unlock and open", { onOpen(c) }) { Text("Mail", style = T.bold, color = C.text); Text(PrivateWords.PRIVATE, style = T.small, color = C.text2) }; return }
    val with = ChatMail.with(c.files)
    Framed(listOf("Mail from ${c.sender}", c.subject, with, if (c.long) ChatMail.LONG else "").filter { it.isNotEmpty() }.joinToString(". "), "read it", { onOpen(c) }, onRemove?.let { r -> "Remove the mail ${c.subject}" to { r(c) } }) {
        Text(c.sender, style = T.bold, color = C.text, maxLines = upTo(1), overflow = TextOverflow.Ellipsis)
        Text(c.subject, style = T.body, color = C.text, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
        if (with.isNotEmpty()) Text(with, style = T.small, color = C.text2, maxLines = upTo(2), overflow = TextOverflow.Ellipsis)
        if (c.long) Text(ChatMail.LONG, style = T.small, color = C.text2)
    }
}

@Composable
private fun Framed(spoken: String, say: String, onOpen: () -> Unit, remove: Pair<String, () -> Unit>? = null, words: @Composable ColumnScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().clip(shape).background(C.surface).border(2.dp, C.line, shape), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).focusRing(shape).clickable(onClickLabel = say, role = Role.Button, onClick = onOpen).semantics(mergeDescendants = true) { contentDescription = spoken }.heightIn(min = 48.dp).padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(rememberVectorPainter(Ic.Mail), null, colorFilter = ColorFilter.tint(C.accentText), modifier = Modifier.size(iconSize(22)))
            Column(Modifier.weight(1f), content = words)
            if (remove == null) Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(iconSize(18)))
        }
        if (remove != null) IconBtn(Ic.Close, remove.first, C.text2, onClick = remove.second)
    }

/** True with a mailbox that Caboose may read, also when it needs a new sign-in. */
@Composable
internal fun rememberHasMail(): Boolean {
    val ctx = LocalContext.current
    return produceState(false, ctx) { withContext(Dispatchers.IO) { MailHub.accounts(ctx) }.flow.collect { l -> value = l.any { it.store.value.read } } }.value
}

/** The mails of a message that is being written, each by its line "Id: 1-a57". */
private fun List<Attachment>.mails(): Set<String> = filterIsInstance<Attachment.Doc>().filter { it.text.mail == ChatMail.MAIL }.mapNotNull { d -> d.text.pages.firstOrNull()?.lineSequence()?.firstOrNull { it.startsWith("Id: ") } }.toSet()

/** The page to pick mails for the message that is being written in [chat]. */
@Composable
internal fun ChatMailPick(chat: ChatVm, words: String = "", /** Goes to the chat that gets the mails, before they are added. */ onBegin: () -> Unit = {}, onBack: () -> Unit) {
    val attached by chat.attached
    val had = remember(attached) { attached.mails() }
    val ask = remember { PickAsk(PickFor.CHAT, words = words, room = (PickFor.CHAT.most - had.size).coerceAtLeast(0)) }
    val pick: MailPickVm = androidx.lifecycle.viewmodel.compose.viewModel(key = "mail-pick")
    FullScreenDialog(C.bg, { pick.leave(); onBack() }) { MailPickPage(ask, here = { r -> if ("Id: ${r.box}-a${r.header.uid}" in had || chat.hasMail(r)) "In your message" else null }, known = emptyList(), onSignIn = { Links.wanted.value = Place.Mail(it) },
        onAdd = { l, skip, _ -> onBegin(); chat.addMails(l, skip) }, vm = pick, onBack = onBack) }
}

/** The mails that a search found, those first that the answer names. A tap opens one. */
@Composable
internal fun FoundMails(c: FactCard, acts: CardActs) {
    val ctx = LocalContext.current; val today = rememberClock(c).toLocalDate()
    val here = produceState(emptySet<String>(), c) { value = withContext(Dispatchers.IO) { c.rows.map { it.ref }.filter { MailFound.here(ctx, it) }.toSet() } }.value
    Few(c, remember(c, acts.said) { FactCards.ordered(c, acts.said) }) { _, r -> CardRow("", r.text, FactCards.byline(r, today), onClick = acts.mail?.takeIf { r.ref in here }?.let { f -> { f(r) } }) }
}

/** One mail that a search found, to read, to ask about in [chat] and to keep in a folder. */
@Composable
internal fun FoundMailPage(row: FactRow, chat: ChatVm, onBack: () -> Unit) = FullScreenDialog(C.bg, onBack) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var mail by remember { mutableStateOf<PickRow?>(null) }; var fault by remember { mutableStateOf("") }; var turn by remember { mutableIntStateOf(0) }
    LaunchedEffect(turn) { fault = ""; try { mail = withContext(Dispatchers.IO) { MailFound.open(ctx, row.ref) } ?: throw MailToolException("This mail is not in your mailbox any more.") } catch (e: CancellationException) { throw e } catch (e: Exception) { fault = e.told("The mail could not be loaded.") } }
    val folders = openFolders().orEmpty(); var picking by remember { mutableStateOf(false) }; var said by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }; var kept by remember { mutableStateOf<Pair<Folder, MailsAdded>?>(null) }
    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
        ScreenBar("Mail", calm = true, leading = { IconBtn(Ic.Back, "Back to the chat", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val m = mail
            if (m != null) MailToRead(m) else { Text(row.text, style = headText(), color = C.text)
                if (fault.isEmpty()) TaskLine("Getting the mail") else { Text(fault, style = T.body, color = C.text, modifier = Told); OutlineButton("Try again") { turn++ } } }
        }
        mail?.let { m -> Rule(thick = true); Column(Modifier.fillMaxWidth().padding(if (bigText()) 12.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (busy) TaskLine("Adding the mail")
            val k = kept
            if (said.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) { Text(said, style = T.body, color = C.text, modifier = Told); k?.let { (f, a) -> cameOf(f, a) }?.takeIf { it.isNotEmpty() }?.let { Text(it, style = T.small, color = C.text2, modifier = Told) } }
                if (k != null) OutlineButton("Undo") { kept = null; said = "Taken out of ${k.first.shown}"; FolderDesk.word(ctx, k.first.id) { MailAdd.undo(ctx, k.second, it) } }
            }
            val buttons = @Composable { w: Modifier ->
                PrimaryButton("Ask about it", w) { if ("Id: ${m.box}-a${m.header.uid}" !in chat.attached.value.mails() && !chat.hasMail(m)) chat.addMails(listOf(m to m.mail)); ComposerFocus.wanted.value = true; onBack() }
                if (folders.isNotEmpty()) OutlineButton("Add to a folder", w) { picking = true }
            }
            if (bigText()) buttons(Modifier.fillMaxWidth()) else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons(Modifier.weight(1f)) }
        } }
    }
    if (picking) FolderSheet(folders, { picking = false }) { f -> if (!busy) { busy = true; said = ""; kept = null; scope.launch { mail?.let { m -> try {
        val a = withContext(Dispatchers.IO) { MailAdd.into(ctx, f.id, listOf(m.box to m.mail)).also { if (it.any) MailAdd.follow(ctx, f.id, it) } }
        said = (if (a.any) "Kept in ${f.shown}" else "It is in ${f.shown} already") + if (a.note.isEmpty()) "" else ". ${a.note}"; if (a.any) kept = f to a
    } catch (e: CancellationException) { throw e } catch (e: Exception) { said = e.told("The mail was not added.") } finally { busy = false } } } } }
}

/** What came of a mail that was put into Your bills, while it is read and after. Empty for another folder. */
@Composable
private fun cameOf(f: Folder, a: MailsAdded): String {
    if (f.kind != Folder.BILLS) return ""
    val ctx = LocalContext.current; val dao = remember { FolderDesk.dao(ctx) }
    val mails by remember(f.id) { dao.mails(f.id) }.collectAsStateWithLifecycle(emptyList()); val entries by remember(f.id) { dao.entries(f.id) }.collectAsStateWithLifecycle(emptyList())
    return remember(mails, entries, a) { BillsPage.added(FolderState(mails, entries), MailAdd.came(f.id, a))?.title.orEmpty() }
}
