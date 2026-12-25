package app.caboose.shop

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.data.Prefs
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.ui.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A line with the lamp that says its state, as an idea's row and its page show it. */
@Composable
internal fun GiftLampLine(text: String, lamp: GiftPage.Lamp, bold: Boolean = false) =
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (lamp != GiftPage.Lamp.NONE) Box(Modifier.padding(top = if (bigText()) 14.dp else 6.dp)) { Lamp(if (lamp == GiftPage.Lamp.GREEN) C.green else C.amber) }
        Text(text, style = if (bold) T.bold else T.small, color = if (bold) C.text else C.text2)
    }

private fun openShop(ctx: Context, p: GiftProduct) {
    if (GiftPage.web(p.url)) ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(p.url)), false)
}

/** The phone's own web search with [words]. */
private fun browserSearch(words: String) = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, words)

/** Marks an idea given, with Undo. */
internal suspend fun giftGiven(ctx: Context, id: Long, snack: SnackbarHostState) {
    val m = GiftLooks.given(ctx, id) ?: return
    if (snack.offerUndo(ctx, m.said)) m.undo()
}

internal suspend fun giftBought(ctx: Context, id: Long, p: GiftProduct?, snack: SnackbarHostState) {
    val m = GiftLooks.bought(ctx, id, p) ?: return
    if (snack.offerUndo(ctx, m.said)) m.undo()
}

/** Which product was bought. Without anything to choose from the idea is marked at once. [scope] is that of the page, since the Undo outlives this sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GiftWhichOne(g: ShopGift, watched: GiftProduct?, snack: SnackbarHostState, scope: CoroutineScope, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val choices = remember(g, watched) { GiftPage.view(g, watched, true).choices }
    fun pick(p: GiftProduct?) { onClose(); scope.launch { giftBought(ctx, g.id, p, snack) } }
    if (choices.isEmpty()) { LaunchedEffect(g.id) { pick(null) }; return }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Display("Which one did you buy?", 28)
            Panel {
                @Composable fun row(name: String, line: String, onClick: () -> Unit) =
                    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(name, style = T.bold, color = C.text)
                        Text(line, style = T.small, color = C.text2)
                    }
                choices.forEach { p -> row(p.name.ifBlank { GiftPage.shop(p) }, if (p.cents >= 0) GiftPage.priceAt(p) else GiftPage.shop(p)) { pick(p) }; Rule() }
                row("Something else", "Another product or shop") { pick(null) }
            }
        }
    }
}

/** The own page of a gift idea, over whatever is open. */
@Composable
fun GiftPageHost() {
    val open by GiftDesk.giftOpen.collectAsStateWithLifecycle()
    val id = open ?: return
    val ctx = LocalContext.current
    val dao = remember { ShopDesk.dao(ctx) }
    val row by remember(id) { dao.giftFlow(id).map { listOfNotNull(it) } }.collectAsStateWithLifecycle(null)
    val g = (row ?: return).firstOrNull()
    if (g == null) { LaunchedEffect(id) { GiftDesk.giftOpen.value = null }; return }
    GiftScreen(g) { GiftDesk.giftOpen.value = null }
}

@Composable
private fun GiftScreen(g: ShopGift, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { ShopDesk.dao(ctx) }
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val searchOn = remember(settings) { ShopTool.searchOn(ctx) }
    val looks by GiftLooks.live.collectAsStateWithLifecycle()
    val watches by remember { dao.allWatchesFlow() }.collectAsStateWithLifecycle(emptyList())
    val watched by produceState<GiftProduct?>(null, g.watchId, watches) { value = GiftLooks.watched(ctx, g) }
    val snack = remember { SnackbarHostState() }
    var again by rememberSaveable { mutableStateOf(false) }
    var linking by rememberSaveable { mutableStateOf(false) }
    var buying by rememberSaveable { mutableStateOf(false) }
    // Not bought makes an idea of it again, which may never have been looked up.
    LaunchedEffect(g.id, g.state, searchOn) { GiftLooks.open(ctx, g.id) }

    val today = java.time.LocalDate.now().toString()
    val look = remember(g.look) { GiftLook.of(g.look) }
    val view = remember(g, watched, searchOn) { GiftPage.view(g, watched, searchOn) }
    val live = looks[g.id]
    val done = view.kind == GiftPage.Kind.DONE
    val words = look.words.ifEmpty { GiftPage.words(g.idea, GiftPage.names(g)) }
    // Offered only where an app of the phone takes it.
    val toBrowser: (() -> Unit)? = remember(words) { browserSearch(words).takeIf { words.isNotEmpty() && it.resolveActivity(ctx.packageManager) != null } }?.let { i -> { ShareFiles.startOrSay(ctx, i, false) } }

    fun watch(p: GiftProduct) { scope.launch { GiftLooks.watch(ctx, g.id, p)?.let { undo -> if (snack.offerUndo(ctx, "Watching its price")) undo() } } }
    fun unwatch() { scope.launch { GiftLooks.stopWatching(ctx, g.id)?.let { if (snack.offerUndo(ctx, it.said)) it.undo() } } }

    FullScreenDialog(C.bg, onClose) {
        Box(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            Column(Modifier.fillMaxSize()) {
                ScreenBar(g.idea, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onClose) }) {
                    val menu = remember { mutableStateOf(false) }
                    MoreMenu(listOfNotNull(
                        if (g.state != ShopGift.GIVEN) MsgAction("Given") { menu.value = false; scope.launch { giftGiven(ctx, g.id, snack) } } else null,
                        MsgAction("Take it out", danger = true) { menu.value = false; scope.launch { GiftLooks.takeOut(ctx, g.id)?.let { GiftDesk.takenOut.value = it }; onClose() } },
                    ), C.text, "More for ${g.idea}", menu)
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Head(g, view, today) { if (done) scope.launch { GiftLooks.unmark(ctx, g.id) } else buying = true }
                    Rule()
                    if (done) look.bought?.let { p -> Bought(p, today) { openShop(ctx, p) } }
                    else {
                        val looking = live != null || view.kind == GiftPage.Kind.NEW
                        if (looking) Looking(live ?: GiftLooks.Live(), view.kind == GiftPage.Kind.PRODUCTS)
                        if (view.kind == GiftPage.Kind.PRODUCTS) Products(view, look, { GiftPage.ownDay(it, if (searchOn) look.at else 0, today) }, ::watch, ::unwatch) { scope.launch { giftBought(ctx, g.id, it, snack) } }
                        if (!looking) when (view.kind) {
                            GiftPage.Kind.PRODUCTS -> if (searchOn) Foot(GiftPage.lookedUp(look, today)) { again = true } else SearchOff(null, null, onClose)
                            GiftPage.Kind.BROAD -> Told("Many things would fit", "Caboose did not look in shops yet. Pick a more exact idea first, then prices can be compared.",
                                "Get gift ideas", { onClose(); GiftDesk.startIdea.value = GiftTarget(g.occasion, g.title, g.day, g.eventKey, g.person) },
                                "Look in shops anyway", { if (words.isEmpty()) again = true else GiftLooks.again(ctx, g.id, words) })
                            GiftPage.Kind.NOTHING -> Nothing(look, toBrowser) { GiftLooks.again(ctx, g.id, it) }
                            GiftPage.Kind.SILENT -> Told("The web search does not answer", "Nothing was looked up. Try again in a few minutes.", "Try again", { GiftLooks.again(ctx, g.id, words) }, "Search in the browser", toBrowser)
                            GiftPage.Kind.STOPPED -> Told("The look was cut short", "Caboose was closed before it was done.", "Try again", { GiftLooks.again(ctx, g.id, words) }, "Search in the browser", toBrowser)
                            GiftPage.Kind.OFF -> SearchOff(toBrowser, { linking = true }, onClose)
                            GiftPage.Kind.NEW, GiftPage.Kind.DONE -> Unit
                        }
                    }
                    Spacer(Modifier.height(if (snack.currentSnackbarData != null) 72.dp else 8.dp))
                }
            }
            PassingMessage(snack, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
        }
        if (again) WordsSheet(words, { again = false }) { again = false; GiftLooks.again(ctx, g.id, it) }
        if (linking) LinkSheet(g, { linking = false }) { link -> linking = false; scope.launch { GiftLooks.addLink(ctx, g.id, link) } }
        if (buying) GiftWhichOne(g, watched, snack, scope) { buying = false }
    }
}

/** Who it is for and when, the estimate while no price is exact, and where the idea stands. */
@Composable
private fun Head(g: ShopGift, view: GiftPage.View, today: String, onState: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val whom = GiftPage.forWhom(g)
    if (whom.isNotEmpty()) Text(whom, style = T.body, color = C.text)
    val about = GiftPage.estimate(g)
    if (about.isNotEmpty() && view.kind != GiftPage.Kind.DONE && listOfNotNull(view.first).plus(view.others).none { it.cents >= 0 }) Text("About $about, an estimate", style = T.small, color = C.text2)
    val done = view.kind == GiftPage.Kind.DONE
    val state = @Composable { GiftLampLine(GiftPage.stateLine(g, today), if (done) GiftPage.Lamp.GREEN else GiftPage.Lamp.NONE, bold = true) }
    val act = when (g.state) { ShopGift.BOUGHT -> "Not bought"; ShopGift.GIVEN -> "Not given"; else -> "Bought it" }
    if (bigText()) { state(); OutlineButton(act, Modifier.fillMaxWidth(), onClick = onState) }
    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { Box(Modifier.weight(1f)) { state() }; OutlineButton(act, onClick = onState) }
}

@Composable
private fun Looking(live: GiftLooks.Live, more: Boolean) {
    Column(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.amber, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Looking in shops", style = T.bold, color = C.text, modifier = Told)
        LinearProgressIndicator({ if (live.pages > 0) live.read.toFloat() / live.pages else 0f }, Modifier.fillMaxWidth().height(8.dp).clearAndSetSemantics {}, color = C.amber, trackColor = C.line, gapSize = 0.dp, drawStopIndicator = {})
        Text(if (live.pages > 0) "${live.read} of ${live.pages} shop pages read" else "Searching the web", style = T.body, color = C.text)
        if (live.words.isNotEmpty()) Text("Searching for: ${live.words}", style = T.small, color = C.text2)
    }
    if (!more) Text("You can leave this page. The prices will be here.", style = T.small, color = C.text2)
}

/** A part's heading with a quiet word at its end; one under the other in large text. */
@Composable
private fun PartHead(title: String, end: String = "") {
    if (end.isEmpty()) Section(title)
    else if (bigText()) Column { Section(title); Stencil(end) }
    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Section(title, Modifier.weight(1f)); Stencil(end) }
}

@Composable
private fun Products(v: GiftPage.View, look: GiftLook, day: (GiftProduct) -> String, onWatch: (GiftProduct) -> Unit, onUnwatch: () -> Unit, onBought: (GiftProduct) -> Unit) {
    val ctx = LocalContext.current
    @Composable fun rows(list: List<GiftProduct>) = Panel {
        list.forEachIndexed { i, p -> if (i > 0) Rule(); ProductRow(p, day(p), { openShop(ctx, p) }, { onWatch(p) }, { onBought(p) }) }
    }
    v.first?.let { p ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (v.firstIs) {
                GiftPage.First.WATCHED -> PartHead("Watched")
                GiftPage.First.KEPT -> PartHead("The page you kept")
                else -> PartHead("In shops", if (v.others.isNotEmpty()) "Cheapest first" else "")
            }
            Column(Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(3.dp, C.text, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(p.name.ifBlank { GiftPage.shop(p) }, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text, modifier = Modifier.semantics { heading() })
                if (p.cents >= 0) {
                    // The sum is big and its currency small.
                    val price = GiftPage.price(p); val sum = price.takeWhile { !it.isWhitespace() }
                    Text(buildAnnotatedString { append(sum); withStyle(SpanStyle(fontSize = 18.sp)) { append(price.drop(sum.length)) } }, style = T.bold.copy(fontSize = 34.sp, lineHeight = 40.sp), color = C.text)
                    Text(GiftPage.shopLine(p), style = T.body, color = C.text)
                    day(p).let { if (it.isNotEmpty()) Text(it, style = T.small, color = C.text2) }
                } else {
                    Text(GiftPage.shop(p), style = T.body, color = C.text)
                    Text(WatchFaults.link(look.keptFault), style = T.small, color = C.text2)
                }
                val on = v.firstIs == GiftPage.First.WATCHED
                if (on) GiftLampLine("Checked once a day. You hear when it gets cheaper.", GiftPage.Lamp.AMBER)
                val open = @Composable { PrimaryButton("Open the shop", if (p.cents < 0) Modifier.fillMaxWidth() else Modifier) { openShop(ctx, p) } }
                if (p.cents < 0 && !on) open() else ButtonPair {
                    OutlineButton(if (on) "Stop watching" else "Watch its price") { if (on) onUnwatch() else onWatch(p) }
                    open()
                }
            }
        }
        if (v.others.isNotEmpty()) {
            if (v.firstIs == GiftPage.First.CHEAPEST) rows(v.others)
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { PartHead("In other shops", "Cheapest first"); rows(v.others) }
        }
    }
    if (v.doubts.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { PartHead("Not sure these fit"); rows(v.doubts) }
}

@Composable
private fun ProductRow(p: GiftProduct, day: String, onOpen: () -> Unit, onWatch: () -> Unit, onBought: () -> Unit) {
    val menu = remember(p.url) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "open the shop", role = Role.Button, onClick = onOpen).padding(start = 14.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.name.ifBlank { GiftPage.shop(p) }, style = T.body, color = C.text)
            Text(if (p.cents >= 0) GiftPage.priceAt(p) else GiftPage.shop(p), style = T.bold, color = C.text)
            if (p.cents >= 0) Text(GiftPage.delivery(p), style = T.small, color = C.text2)
            if (p.cents >= 0 && day.isNotEmpty()) Text(day, style = T.small, color = C.text2)
        }
        MoreMenu(listOfNotNull(
            if (p.cents >= 0) MsgAction("Watch its price") { menu.value = false; onWatch() } else null,
            MsgAction("Bought this one") { menu.value = false; onBought() },
        ), C.text2, "More for ${p.name}", menu)
    }
}

@Composable
private fun Foot(line: String, onAgain: () -> Unit) {
    val act = @Composable {
        Box(Modifier.heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClick = onAgain), contentAlignment = Alignment.CenterStart) {
            Text("Look again", style = T.bold, color = C.text, textDecoration = TextDecoration.Underline)
        }
    }
    if (bigText()) Column { Text(line, style = T.small, color = C.text2); act() }
    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text(line, style = T.small, color = C.text2, modifier = Modifier.weight(1f)); act() }
}

@Composable
private fun Title(text: String) = Text(text, style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp), color = C.text, modifier = Told.semantics { heading() })

/** What stands where products would: a title, what it means, the main action and one other. */
@Composable
private fun Told(title: String, line: String, main: String, onMain: () -> Unit, other: String, onOther: (() -> Unit)?) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Title(title)
    Text(line, style = T.body, color = C.text)
    PrimaryButton(main, Modifier.fillMaxWidth(), onClick = onMain)
    if (onOther != null) OutlineButton(other, Modifier.fillMaxWidth(), onClick = onOther)
}

@Composable
private fun Nothing(look: GiftLook, toBrowser: (() -> Unit)?, onAgain: (String) -> Unit) {
    var words by rememberSaveable(look.tried) { mutableStateOf(look.words) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Title("No shop with a price found")
        Text((if (look.read == 1) "Caboose read 1 shop page. " else if (look.read > 1) "Caboose read ${look.read} shop pages. " else "") + "Other words may help.", style = T.body, color = C.text)
        Text("Words for the search", style = T.bold, color = C.text)
        Field(words, "glass teapot with a warmer", label = "Words for the search") { words = it }
        PrimaryButton("Look again", Modifier.fillMaxWidth(), enabled = words.isNotBlank()) { onAgain(words) }
        if (toBrowser != null) OutlineButton("Search in the browser", Modifier.fillMaxWidth(), onClick = toBrowser)
    }
}

/** Without web search the page offers only what works without it. With products above, it says why there is no Look again. */
@Composable
private fun SearchOff(toBrowser: (() -> Unit)?, onLink: (() -> Unit)?, onClose: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(if (onLink != null) "Web search is off, so Caboose cannot look for prices." else "Web search is off, so Caboose cannot look in other shops.", style = if (onLink != null) T.body else T.small, color = if (onLink != null) C.text else C.text2)
    if (toBrowser != null) PrimaryButton("Search in the browser", Modifier.fillMaxWidth(), onClick = toBrowser)
    if (onLink != null) {
        if (toBrowser != null) OutlineButton("Add a link", Modifier.fillMaxWidth(), onClick = onLink) else PrimaryButton("Add a link", Modifier.fillMaxWidth(), onClick = onLink)
        Text("With the link of a shop page, Caboose reads its price.", style = T.small, color = C.text2)
    }
    Panel {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onClose(); Links.wanted.value = Place.Connections("search") }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Turn on web search", style = T.bold, color = C.text, modifier = Modifier.weight(1f))
            Go()
        }
    }
}

@Composable
private fun Go() = Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text), modifier = Modifier.size(iconSize(20)))

@Composable
private fun Bought(p: GiftProduct, today: String, onOpen: () -> Unit) = Part("You bought") {
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "open the shop", role = Role.Button, onClick = onOpen).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.name.ifBlank { GiftPage.shop(p) }, style = T.bold, color = C.text)
            Text(GiftPage.shop(p), style = T.body, color = C.text)
            if (p.cents >= 0) Text("It was ${GiftPage.price(p)}" + if (p.at > 0) " ${GiftPage.time(p.at, today)}" else "", style = T.small, color = C.text2)
        }
        Go()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OneFieldSheet(title: String, label: String, hint: String, note: String, start: String, main: String, onClose: () -> Unit, fault: (String) -> String?, onDone: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(start) }
    var said by rememberSaveable { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Display(title, 28)
                Text(label, style = T.bold, color = C.text)
                Field(value, hint, label = label) { value = it; said = "" }
                if (said.isNotEmpty()) Text(said, style = T.body, color = C.text, modifier = Told)
                Text(note, style = T.small, color = C.text2)
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                ButtonPair {
                    OutlineButton("Cancel", onClick = onClose)
                    PrimaryButton(main, enabled = value.isNotBlank()) { fault(value)?.let { said = it } ?: onDone(value) }
                }
            }
        }
    }
}

@Composable
private fun WordsSheet(words: String, onClose: () -> Unit, onLook: (String) -> Unit) =
    OneFieldSheet("Look again", "Words for the search", "glass teapot with a warmer", "Only these words go to the web search.", words, "Look again", onClose, { null }, onLook)

@Composable
private fun LinkSheet(g: ShopGift, onClose: () -> Unit, onLink: (String) -> Unit) =
    OneFieldSheet("Add a link", "Link of the shop page", "https://shop.example/item", "Caboose reads the price on this page.", GiftPage.link(g), "Read the page", onClose,
        { if (GiftPage.web(ShopLinks.one(it).ifEmpty { it.trim() })) null else "This is not a web link. It starts with https://." }, onLink)
