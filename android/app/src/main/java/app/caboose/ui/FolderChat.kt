package app.caboose.ui

import app.caboose.data.Prefs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Message
import app.caboose.folders.*
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place

/** The folder that [card] names, as long as it can be opened. */
@Composable
private fun folderOf(card: String): Folder? {
    val ctx = LocalContext.current; val dao = remember { FolderDesk.dao(ctx) }
    val f by remember(card) { dao.flow(FolderTool.folder(card)) }.collectAsStateWithLifecycle(null)
    return f?.takeIf { FolderTool.of(card, it) && (it.state == Folder.KEPT || it.state == Folder.CLOSED) }
}

/** Above the text box of a chat that was begun from the page of a folder. So the next question needs no name, for the person and for the model. */
@Composable
fun FolderStrip(card: String, onRemove: () -> Unit) {
    val f = folderOf(card) ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClickLabel = "Open the folder") { Links.wanted.value = Place.Folder(f.id) }.quoteBar(C.accent), verticalArrangement = Arrangement.Center) {
            Stencil("About this folder")
            Text(f.shown, style = T.small, color = C.text, maxLines = upTo(1), overflow = TextOverflow.Ellipsis)
        }
        IconBtn(Ic.Close, "Remove the folder from this chat", C.text2, onRemove)
    }
}

/** The line under the answer [m] when [FolderOffers] found a matter in it, in place of any [other] offer. */
@Composable
fun FolderOfferLine(m: Message, onYes: (FolderOffers.Line) -> Unit, other: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val shopLines by app.caboose.shop.ShopOffer.lines.collectAsStateWithLifecycle()
    shopLines[m.conversationId]?.takeIf { it.answer == m.id }?.let { l ->
        app.caboose.shop.ShopOfferLine(m.conversationId, l)
        return
    }
    val giftLines by app.caboose.shop.GiftOffers.lines.collectAsStateWithLifecycle()
    LaunchedEffect(m.conversationId) { app.caboose.shop.GiftOffers.load(ctx, m.conversationId) }
    giftLines[m.conversationId]?.takeIf { it.answer == m.id }?.let { line ->
        SuggestionCard(
            line = "Caboose can remind you of birthdays and end-of-year gifts ahead of time, with gift ideas.",
            button = "Turn it on",
            onAccept = {
                app.caboose.shop.GiftOffers.accept(ctx, m.conversationId, line)
                app.caboose.shop.GiftDesk.calendarSheet.value = true
            },
            onDecline = { app.caboose.shop.GiftOffers.decline(ctx, m.conversationId, line) },
        )
        return
    }
    val lines by FolderOffers.lines.collectAsStateWithLifecycle()
    LaunchedEffect(m.conversationId) { FolderOffers.load(ctx, m.conversationId) }
    val line = lines[m.conversationId]?.takeIf { it.answer == m.id } ?: return other()
    SuggestionCard(
        line = "Keep track of this? Caboose can make a folder for these mails.",
        button = "Make a folder",
        onAccept = {
            Prefs.get(ctx).update { it.copy(suggestionLedger = it.suggestionLedger.accept(app.caboose.suggestions.SuggestionKind.Folder.id, System.currentTimeMillis(), m.conversationId, m.id.toString())) }
            onYes(line)
        },
        onDecline = {
            Prefs.get(ctx).update { it.copy(suggestionLedger = it.suggestionLedger.decline(app.caboose.suggestions.SuggestionKind.Folder.id, System.currentTimeMillis(), m.conversationId, m.id.toString())) }
            FolderOffers.done(ctx, m.conversationId)
        },
    )
}

/** What a talk did with a folder: what was noted, with a way back, or the place to go on by hand, since nobody picks mails by voice. [onLeave] ends the talk. */
@Composable
fun TalkFolder(card: String, onUndo: () -> Unit, onPerson: (Long) -> Unit = {}, onLeave: (Place?) -> Unit) {
    val ctx = LocalContext.current; val dao = remember { FolderDesk.dao(ctx) }
    remember(card) { app.caboose.folders.PeopleCard.of(card) }?.let { PeopleChatCard(it, onUndo, onPerson, onLeave); return }
    val id = FolderTool.folder(card); val noted = FolderTool.noted(card)
    val f = remember(card) { dao.flow(id) }.collectAsStateWithLifecycle(null).value?.takeIf { FolderTool.of(card, it) } ?: return
    if (noted.isNotEmpty()) {
        val entries = remember(card) { dao.entries(id) }.collectAsStateWithLifecycle(null).value ?: return
        NotedPanel(f, entries.filter { it.id in noted && !it.gone }.sortedBy { it.id }, onUndo, quotes = false)
        return
    }
    val plan = remember(card) { DayCard.of(card) }
    if (plan != null) {
        Text(plan.title, style = T.bold, color = C.text, textAlign = TextAlign.Center, modifier = Told)
        Text(if (plan.missing.isEmpty()) "It is on the card in the chat, with Use this plan." else plan.why, style = T.small, color = C.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        OutlineButton("End and open the chat") { onLeave(null) }
    } else if (f.state == Folder.OFFER) {
        val mails by remember(card) { dao.mails(id) }.collectAsStateWithLifecycle(emptyList())
        Text(f.shown + mails.count { it.place == FolderMail.IN }.let { if (it == 0) "" else ", " + FolderWords.mails(it) }, style = T.bold, color = C.text, textAlign = TextAlign.Center, modifier = Told)
        Text("Pick the mails on the card in the chat. Nothing is kept before that.", style = T.small, color = C.text2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
        OutlineButton("End and open the chat") { onLeave(null) }
    } else {
        Text(f.shown, style = T.bold, color = C.text, textAlign = TextAlign.Center, modifier = Told.padding(bottom = 12.dp))
        OutlineButton("End and open the folder") { onLeave(Place.Folder(f.id)) }
    }
}
