package app.caboose.shop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.actions.ActionsStore
import app.caboose.calendar.CalendarAccess
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.folders.FolderWatch
import app.caboose.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The sheet of calendars for birthdays, from the gift offer or Settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GiftCalendarHost() {
    val open by GiftDesk.calendarSheet.collectAsStateWithLifecycle()
    if (!open) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    var calendars by remember { mutableStateOf<List<GiftCalendarInfo>?>(null) }
    var picked by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var denied by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        val seed = ShopBuild.giftCalendars(ctx)
        if (seed == null && !CalendarAccess.has(ctx)) denied = !CalendarAccess.ensure(ctx, attended = true)
        val list = if (seed != null || CalendarAccess.has(ctx)) GiftDesk.calendarList(ctx) else emptyList()
        calendars = list
        picked = if (settings.giftCalendars.isNotEmpty()) settings.giftCalendars.filter { id -> list.any { it.id == id } }.toSet()
        else list.filter { it.ticked }.map { it.id }.toSet()
    }
    ModalBottomSheet(onDismissRequest = { GiftDesk.calendarSheet.value = false }, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Display("Birthdays and the end of the year", 28)
                Text("Which calendars hold the birthdays?", style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text)
                Text("Contacts are never read.", style = T.small, color = C.text2)
                val list = calendars
                when {
                    list == null -> TaskLine("Reading your calendars")
                    list.isEmpty() -> Text(if (denied) "Caboose cannot read your calendars. Allow calendar access in Tools." else "No calendars on this phone.", style = T.body, color = C.text)
                    else -> Column {
                        list.forEachIndexed { i, cal ->
                            if (i > 0) Rule()
                            val on = cal.id in picked
                            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Checkbox) { picked = if (on) picked - cal.id else picked + cal.id }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = C.text, checkmarkColor = C.bg, uncheckedColor = C.edge))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(cal.name.ifBlank { "Calendar" }, style = T.bold, color = C.text)
                                    if (cal.account.isNotBlank() && '@' !in cal.account) Text(cal.account, style = T.small, color = C.text2)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                ButtonPair {
                    OutlineButton("Cancel", onClick = { GiftDesk.calendarSheet.value = false })
                    PrimaryButton("Done", onClick = {
                        scope.launch(Dispatchers.IO) {
                            Prefs.get(ctx).update { it.copy(shopGifts = true, giftCalendars = picked) }
                            ActionsStore.bump()
                            FolderWatch.refresh(ctx)
                        }
                        GiftDesk.calendarSheet.value = false
                    })
                }
            }
        }
    }
}

/** The Gift lists part of Your shopping, after Watching. */
@Composable
internal fun ShopGiftsPart(id: Long, closed: Boolean, gifts: List<ShopGift>, snack: SnackbarHostState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    val blocks = remember(gifts) { GiftListRules.blocks(gifts) }
    Part("Gift lists") {
        Column {
            if (blocks.isEmpty()) {
                Text("No gift ideas yet.", style = T.body, color = C.text2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
            }
            blocks.forEachIndexed { bi, block ->
                if (bi > 0) Rule()
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(block.heading, style = T.bold, color = C.text)
                    block.rows.forEach { gift ->
                        val menu = remember(gift.id) { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(gift.idea, style = T.body, color = C.text)
                                val price = gift.price.trim()
                                val state = GiftListRules.stateLabel(gift.state)
                                if (price.isNotEmpty() || state.isNotBlank()) {
                                    if (bigText()) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        if (price.isNotEmpty()) Text(price, style = T.small, color = C.text2)
                                        Text(state, style = T.small, color = C.text2)
                                    } else Text(if (price.isEmpty()) state else "$price\u00A0· $state", style = T.small, color = C.text2)
                                }
                            }
                            if (!closed) MoreMenu(listOf(
                                MsgAction("Watch its price") { menu.value = false; ShopDesk.watchSheet.value = ShopDesk.WatchSheet(id, link = gift.link, giftId = gift.id) },
                                MsgAction("Bought it") { menu.value = false; scope.launch(Dispatchers.IO) {
                                    val old = gift.state
                                    GiftDesk.setState(ctx, gift.id, ShopGift.BOUGHT)
                                    if (snack.offerUndo(ctx, "Marked bought")) GiftDesk.setState(ctx, gift.id, old)
                                } },
                                MsgAction("Given") { menu.value = false; scope.launch(Dispatchers.IO) {
                                    val old = gift.state
                                    GiftDesk.setState(ctx, gift.id, ShopGift.GIVEN)
                                    if (snack.offerUndo(ctx, "Marked given")) GiftDesk.setState(ctx, gift.id, old)
                                } },
                                MsgAction("Take it out", danger = true) { menu.value = false; scope.launch(Dispatchers.IO) {
                                    val old = GiftDesk.delete(ctx, gift.id)
                                    if (old != null && snack.offerUndo(ctx, "Idea taken out")) GiftDesk.restore(ctx, old)
                                } },
                            ), C.text2, "More for ${gift.idea}", menu)
                        }
                    }
                }
            }
            if (!closed) {
                if (blocks.isNotEmpty()) Rule()
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    OutlineButton("Add an idea", Modifier.fillMaxWidth()) { adding = true }
                }
            }
        }
    }
    if (adding) GiftAddSheet(id, onClose = { adding = false }, snack = snack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GiftAddSheet(folderId: Long, onClose: () -> Unit, snack: SnackbarHostState) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var who by rememberSaveable { mutableStateOf("") }
    var idea by rememberSaveable { mutableStateOf("") }
    var price by rememberSaveable { mutableStateOf("") }
    var link by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Display("Add an idea", 28)
                Text("Who it is for", style = T.small, color = C.text2)
                Field(who, "Mia", label = "Who it is for") { who = it }
                Text("Gift idea", style = T.small, color = C.text2)
                Field(idea, "Blue enamel moka pot", label = "Gift idea") { idea = it }
                Text("Price, if you know it", style = T.small, color = C.text2)
                Field(price, "30 €", label = "Price") { price = it }
                Text("Link, if there is one", style = T.small, color = C.text2)
                Field(link, "https://shop.example/item", label = "Link") { link = it }
                Spacer(Modifier.height(4.dp))
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                ButtonPair {
                    OutlineButton("Cancel", onClick = onClose)
                    PrimaryButton("Add the idea", enabled = who.isNotBlank() && idea.isNotBlank()) {
                        scope.launch { addByHand(ctx, folderId, who, idea, price, link, onClose, snack) }
                    }
                }
            }
        }
    }
}

private suspend fun addByHand(ctx: android.content.Context, folderId: Long, who: String, idea: String, price: String, link: String, onClose: () -> Unit, snack: SnackbarHostState) {
    val id = GiftDesk.addByHand(ctx, who, idea, price, link)
    onClose()
    if (snack.offerUndo(ctx, "Idea added")) GiftDesk.delete(ctx, id)
}

/** The gift ideas card under an answer: model prices from a web search, labelled as such, and Keep. */
@Composable
internal fun ShopIdeasCardRow(m: Message) {
    val initial = remember(m.content) { ShopIdeasNote.of(m.content) } ?: return
    var note by remember(m.content) { mutableStateOf(initial) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val listed = note.ideas.any { !it.kept }
    fun save(next: ShopIdeasNote) {
        note = next
        scope.launch(Dispatchers.IO) { AppDb.get(ctx).dao().update(m.copy(content = next.encode())) }
    }
    fun keep(index: Int) {
        val it = note.ideas.getOrNull(index) ?: return
        scope.launch(Dispatchers.IO) {
            val id = GiftDesk.addIdea(ctx, note.target(), note.forWhom, it.idea, it.price, it.link)
            val next = note.copy(ideas = note.ideas.mapIndexed { i, x -> if (i == index) x.copy(kept = true, giftId = id.toString()) else x })
            withContextMain { save(next) }
        }
    }
    fun undo(index: Int) {
        val it = note.ideas.getOrNull(index) ?: return
        val id = it.giftId.toLongOrNull() ?: return
        scope.launch(Dispatchers.IO) {
            GiftDesk.delete(ctx, id)
            val next = note.copy(ideas = note.ideas.mapIndexed { i, x -> if (i == index) x.copy(kept = false, giftId = "") else x })
            withContextMain { save(next) }
        }
    }
    Column(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.line, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Stencil(if (note.forWhom.isBlank()) "Gift ideas" else "Gift ideas for ${note.forWhom}", C.text2)
        note.ideas.forEachIndexed { idx, it ->
            if (idx > 0) Rule()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(it.idea, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
                val open: (() -> Unit)? = it.link.takeIf { l -> l.startsWith("http://") || l.startsWith("https://") }?.let { l ->
                    { app.caboose.share.ShareFiles.startOrSay(ctx, android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(l)), false) }
                }
                if (it.price.isNotBlank()) Text(
                    if (open != null) "${it.price} from a web search" else "${it.price}, a web search estimate with no link",
                    style = T.small, color = C.text2,
                )
                if (it.kept) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Kept", style = T.bold, color = C.text, modifier = Modifier.weight(1f))
                        TextAction("Undo", C.accentText) { undo(idx) }
                    }
                } else if (open != null) {
                    ButtonPair {
                        OutlineButton("Open", onClick = open)
                        PrimaryButton("Keep") { keep(idx) }
                    }
                } else {
                    PrimaryButton("Keep", Modifier.fillMaxWidth()) { keep(idx) }
                }
            }
        }
        if (listed && note.forWhom.isNotBlank()) {
            // The heading already names who it is for. A short note keeps the kind of price clear.
        }
    }
}

private suspend fun withContextMain(block: () -> Unit) = kotlinx.coroutines.withContext(Dispatchers.Main) { block() }
