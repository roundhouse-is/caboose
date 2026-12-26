package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import app.caboose.docs.ChatMail
import app.caboose.mail.MailHub
import app.caboose.mail.PickFor
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.Dispatchers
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

/** The page to pick mails for the message that is being written in [chat]. */
@Composable
internal fun ChatMailPick(chat: ChatVm, words: String = "", /** Goes to the chat that gets the mails, before they are added. */ onBegin: () -> Unit = {}, onBack: () -> Unit) {
    val attached by chat.attached
    val had = remember(attached) { attached.filterIsInstance<Attachment.Doc>().filter { it.text.mail == ChatMail.MAIL }.mapNotNull { d -> d.text.pages.firstOrNull()?.lineSequence()?.firstOrNull { it.startsWith("Id: ") } }.toSet() }
    val ask = remember { PickAsk(PickFor.CHAT, words = words, room = (PickFor.CHAT.most - had.size).coerceAtLeast(0)) }
    val pick: MailPickVm = androidx.lifecycle.viewmodel.compose.viewModel(key = "mail-pick")
    FullScreenDialog(C.bg, { pick.end(); onBack() }) { MailPickPage(ask, here = { r -> if ("Id: ${r.box}-a${r.header.uid}" in had) "In your message" else null }, known = emptyList(), onSignIn = { Links.wanted.value = Place.Mail(it) },
        onAdd = { l, skip -> onBegin(); chat.addMails(l, skip) }, vm = pick, onBack = onBack) }
}
