package app.caboose.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.folders.*
import app.caboose.mail.Linked
import app.caboose.mail.MailHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** Your health, for the visit of a medical bill: the folder and the day of each of its appointments, as written. */
internal data class HealthLink(val folderId: Long, val appointments: List<Pair<Long, String>>)

/** What the mailboxes of Your bills are doing: the [boxes] of the phone, which are [on], how far each is read, and whether the [first] look goes on. */
internal class BillsMail(val boxes: List<Linked>, val on: Set<String>, val reach: List<BoxReach>, val first: Boolean, val status: ReadStatus?) {
    val failing get() = status?.state in setOf(ReadState.SOME_FAILING, ReadState.ALL_FAILING_SAME, ReadState.ALL_FAILING_DIFFERENT)
    fun named(id: String) = boxes.firstOrNull { it.id == id }?.named(boxes).orEmpty()
}

/** Your bills as its page draws it. [mail] is null until it is read, and the page draws its bills before that. */
internal class BillsView(val cases: List<BillCase>, val maybes: List<BillsPage.Maybe>, val mail: BillsMail?, /** The papers of each bill, see [BillCases.papers]. */ val papers: Map<Long, Set<Long>> = emptyMap(), /** The invoices that the person sent. */ val sent: List<BillsPage.Sent> = emptyList()) {
    val first get() = mail?.first == true
    val face get() = if (mail == null && cases.isEmpty() && maybes.isEmpty() && sent.isEmpty()) null else BillsPage.face(cases.isNotEmpty() || maybes.isNotEmpty() || sent.isNotEmpty(), mail?.on?.isNotEmpty() == true, first, mail?.failing == true)
}

/** Where the person is inside a folder that has pages of its own. */
internal open class PageNav(private val steps: MutableState<String>) {
    val path: String get() = steps.value
    val at: String get() = path.substringAfterLast('/')
    fun go(to: String) { steps.value = if (path.isEmpty()) to else "$path/$to" }
    fun back() { steps.value = path.substringBeforeLast('/', "") }
    fun home() { steps.value = "" }
}

/** Where the person is inside Your bills, and what they answered while the page is open. It outlives a paper that is opened over it. */
internal class BillsNav(path: MutableState<String>) : PageNav(path) {
    /** How many rows of a list are shown, by its name, once "3 more" was tapped. */
    val shown = mutableStateMapOf<String, Int>()
    class Answer(val asked: BillsPage.Maybe, val yes: Boolean, val undo: FolderWork.Answered)
    val asked = mutableStateListOf<BillsPage.Maybe>(); val answers = mutableStateMapOf<String, Answer>()
    /** The first look ended and this visit shows it. */
    var done by mutableStateOf(false)
}

/** Your bills as they follow from what the folder holds. All of it is of one reading, so no row is drawn before it is known whether it is under the lock. */
internal class BillsWork(val mails: List<FolderMail>, val entriesRead: List<FolderEntry>, val files: List<FolderFile>, zone: ZoneId, today: LocalDate, /** The [PrivatePapers.turn] that [say] is of. */ val turn: Int = 0, told: FolderTold = FolderTold(), say: (FolderState) -> Map<Long, Boolean> = { emptyMap() }) {
    val entries = FolderPapers.counted(mails, entriesRead); val state = FolderState(mails, entries, zone)
    val cases = BillCases.of(state, zone, today, told.autoPayMerchants.toSet(), told.autoPayBills.toSet(), told.autoPayOffMerchants.toSet(), told.autoPayOffBills.toSet())
    /** The rows under the lock, each with the name that it shows, see [PrivatePapers.covered]. */
    val medical = say(state).let { said -> PaperLock.rows(state, BillCases.medical(state, files, zone, today, said, cases), said) }
    /** What a word on the page of each bill is about, see [BillCases.papers]. */
    val ofBill = BillCases.papers(state, files, cases, BillCases.sent(state, zone, today))
    val maybes = BillsPage.maybes(mails)
    val sent = BillsPage.sent(state, zone, today)
    /** Its conversations, those of [threads] with the mails that wait for the person, and its papers. */
    val inside = Conversations.of(state.inside); val threads = Conversations.of(state.inside + state.waiting.filter { !it.isPaper }); val papers = FolderPapers.groups(state.papers, files)
    init { state.unknownBills }
}

/** Null until the folder is read and worked out, which is not done on the thread that draws. */
@Composable
internal fun rememberBillsWork(id: Long, mails: List<FolderMail>?, entries: List<FolderEntry>?, files: List<FolderFile>?, told: FolderTold = FolderTold()): BillsWork? {
    val ctx = LocalContext.current; val turn = PrivatePapers.turn
    val work by key(id) { produceState<BillsWork?>(null, mails, entries, files, turn, told) {
        if (mails != null && entries != null && files != null) value = withContext(Dispatchers.Default) { BillsWork(mails, entries, files, ZoneId.systemDefault(), app.caboose.agent.TripBuild.today(), turn, told) { PrivatePapers.said(ctx, it, files) } }
    } }
    return work
}

@Composable
internal fun rememberBillsView(f: Folder?, work: BillsWork?): BillsView? {
    if (f == null || f.kind != Folder.BILLS) return null
    val ctx = LocalContext.current; val cases = work?.cases.orEmpty(); val maybes = work?.maybes.orEmpty()
    val all by FolderReadStatus.flow.collectAsStateWithLifecycle(); val status = all[f.id]
    val accounts by produceState<List<Linked>?>(null, ctx) { val a = withContext(Dispatchers.IO) { MailHub.accounts(ctx) }; a.flow.collect { value = withContext(Dispatchers.IO) { MailHub.linkedAll(ctx).filter { it.store.value.read } } } }
    val far by produceState<Pair<List<BoxReach>, Boolean>?>(null, f.boxes, status, accounts) { value = withContext(Dispatchers.IO) { FolderDesk.work(ctx).let { w -> w.reach(f.id).filter { it.boxId in f.boxIds() } to w.firstLook(f) } } }
    val boxes = accounts; val reach = far
    return BillsView(cases, maybes, if (work == null || boxes == null || reach == null) null else BillsMail(boxes, f.boxIds().filter { id -> boxes.any { it.id == id } }.toSet(), reach.first, reach.second, status), work?.ofBill.orEmpty(), work?.sent.orEmpty())
}

/**
 * A folder drawn by its kept recipe, block by block, see docs/design/generated-folders.md; the page of Your bills is in
 * docs/design/bills-folder.md, that of Your people in docs/design/your-people.md. Gives false when the recipe is missing, fails, or leaves nothing to draw: then the general folder is drawn.
 */
@Composable
internal fun RecipePage(
    f: Folder, view: BillsView?, nav: BillsNav, state: FolderState, files: List<FolderFile>, today: LocalDate, closed: Boolean, snack: SnackbarHostState,
    /** Of the folder page, which stays when a page in it closes, so that an Undo still works then. */ scope: CoroutineScope,
    onAdd: () -> Unit, onWhere: () -> Unit, /** The rows under the lock, see [PrivatePapers.covered]. */ covered: Set<Long>, onOpenPaper: (paper: Long) -> Unit, /** The last one is true for a medical bill whose paper asks here, so that it asks in the chat too. */ onPay: (File?, String, BillsPage.Said, Boolean) -> Unit,
    papers: @Composable () -> Unit, mails: @Composable () -> Unit, work: @Composable () -> Unit = {},
    health: HealthLink? = null, onOpenFolder: (Long) -> Unit = {}, onAgain: (FolderMail) -> Unit = {}, onNotThis: (FolderMail) -> Unit = {}, locked: Map<Long, String> = emptyMap(),
    startCase: Long? = null, startCancel: Boolean = false, /** Your people, for a folder of that kind. */ people: PeopleView? = null,
): Boolean {
    val ctx = LocalContext.current
    val recipe = remember(f.recipe) { Recipes.of(f.recipe) } ?: return false
    if (people != null) {
        PeopleBody(remember(recipe, people.book) { RecipeParts.people(recipe, people.book) }, people); work()
        return true
    }
    val cases = view?.cases.orEmpty(); val senders = view?.maybes.orEmpty().size; val first = view?.first == true
    val sent = view?.sent.orEmpty()
    val told = remember(f.told) { FolderTold.of(f) }
    val series = remember(cases, today, told.splitFromSeries, told.notRecurring, told.autoPayMerchants, told.autoPayBills, told.autoPayOffMerchants, told.autoPayOffBills) {
        BillSeries.of(cases, today, told.splitFromSeries.toSet(), told.notRecurring.toSet(), told.autoPayMerchants.toSet(), told.autoPayBills.toSet(), told.autoPayOffMerchants.toSet(), told.autoPayOffBills.toSet())
    }
    val parts = remember(recipe, cases, today, senders, first, sent.size, series) { RecipeParts.of(recipe, cases, today, senders, first, sent.size, series) } ?: return false
    LaunchedEffect(startCase) { if (startCase != null && nav.at.isEmpty()) nav.go("bill:$startCase") }
    val open = { c: BillCase -> nav.go("bill:${c.id}") }
    fun paid(bills: List<BillCase>) = FolderDesk.word(ctx, f.id) { w ->
        val steps = bills.map { it.id }.toSet()
        val old = steps.filter { s -> cases.any { it.id == s && it.unknown } }.toSet()
        val ids = w.oldPaid(f.id, old) + (steps - old).mapNotNull { FolderCare(w).done(f.id, it) }
        if (ids.isNotEmpty()) scope.launch { if (snack.offerUndo(ctx, BillsPage.didPay(bills.map { it.name }))) FolderDesk.word(ctx, f.id) { it.untell(f.id, ids) } }
    }
    val mail = view?.mail; val since = remember(f.told) { FolderCheck.date(FolderTold.of(f).billsSince) }
    // The box that says that all is read shows from the visit that sees it first until the page is left.
    LaunchedEffect(mail, f.told) {
        if (mail != null && mail.on.isNotEmpty() && !mail.first && !mail.failing && mail.reach.any { it.whole } && cases.isNotEmpty() && !FolderTold.of(f).billsDone) {
            nav.done = true; FolderDesk.word(ctx, f.id) { FolderCare(it).tell(f.id) { t -> t.copy(billsDone = true) } }
        }
    }
    // Where bills stand somebody sees that one is not there. An empty page has its own way to add one.
    val missing = !closed && !first && view?.face == BillsPage.Face.BILLS
    val added = remember(state, f.told) { BillsPage.added(state, FolderTold.of(f).added) }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (added != null && !closed) AddedCard(f, added, locked, snack, scope, onNotThis)
        if (first && !closed && mail != null && !mail.failing) LookingBox(mail, today)
        else if (nav.done && mail != null) Panel(border = C.green) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(BillsPage.done(cases, today), style = T.bold, color = C.text, modifier = Told)
            Text(BillsPage.doneLine(mail.reach, mail.reach.map { mail.named(it.boxId) }.filter { it.isNotEmpty() }, since, today), style = T.small, color = C.text2)
        } }
        for (p in parts) when (p) {
            is RecipeParts.Old -> Panel(border = C.text) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(BillsPage.oldTitle(p.cases.size), style = headText(), color = C.text)
                BillsPage.oldRows(p.cases, today).forEach { r -> Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = r.spoken }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Pair2(Modifier.fillMaxWidth(), r.name, r.sum); if (r.day.isNotEmpty()) Text(days(r.day), style = T.body, color = C.text)
                } }
                BillsPage.oldMore(p.cases.size).takeIf { it.isNotEmpty() }?.let { Text(it, style = T.body, color = C.text) }
                Text(BillsPage.oldLine(p.cases, today), style = T.body, color = C.text)
                if (!closed) ButtonPair {
                    OutlineButton(BillsPage.oldPaid(p.cases.size)) { paid(p.cases) }
                    PrimaryButton(if (p.cases.size == 1) "Look at it" else "Look at them") { if (p.cases.size == 1) open(p.cases[0]) else nav.go("old") }
                }
            } }
            is RecipeParts.Due -> Titled("To pay next", if (first) "${p.cases.size} so far" else "") {
                val cards = if (p.card) 1 else 0
                p.cases.take(cards).forEach { c -> DueCard(c, today, covered, closed, onOpen = { open(c) }) { paid(listOf(c)) } }
                val rows = p.cases.drop(cards)
                if (rows.isNotEmpty() || missing) Panel {
                    if (rows.isNotEmpty()) Listed(nav, "due", rows, p.show - cards, { BillsPage.days(it, today) }) { c -> BillRow(c, today, covered) { open(c) } }
                    if (missing) { if (rows.isNotEmpty()) Rule(); GoRow(MISSING_BILL, MISSING_BILL_NOTE, "add it", onAdd) }
                }
            }
            is RecipeParts.Look -> {
                val totalLook = p.cases.size + if (p.senders > 0) 1 else 0
                Titled("Have a look", if (totalLook == 1) "1 item" else "$totalLook items") { Panel {
                    Listed(nav, "look", p.cases, BillsPage.LOOKS) { c ->
                        val isPair = c.compare?.rule == BillJoin.TWICE && c.settledByPaper
                        val displayName = if (c.compare != null) BillSections.shortDisplay(c.name).ifEmpty { c.name } else c.name
                        val title = if (isPair) "$displayName: 2 receipts?" else displayName
                        val line = if (isPair) listOf(c.amount, c.paid?.let { BillCases.short(it, today) }.orEmpty(), "Compare").filter { it.isNotEmpty() }.joinToString(" · ") else BillsPage.look(c)
                        GoRow(title, line) { open(c) }
                    }
                    if (p.senders > 0) { if (p.cases.isNotEmpty()) Rule(); GoRow(BillsPage.maybeTitle(p.senders), BillsPage.maybeLine(p.senders)) { nav.asked.clear(); nav.answers.clear(); nav.go("maybe") } }
                } }
            }
            is RecipeParts.Totals -> Titled(p.month.name) { val m = p.month; val sums = m.due.isNotEmpty() || m.settled.isNotEmpty() || m.insurerRest.isNotEmpty() || m.refundWaiting.isNotEmpty() || m.refundUnstated > 0; Panel {
                if (sums || p.notCounted.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Sums("To pay", m.due)
                    Sums(if (m.refundWaiting.isNotEmpty() || m.refundUnstated > 0) "Cash paid" else "Paid", m.settled)
                    if (m.insurerRest.isNotEmpty()) Sums("Insurer rest (excluded)", m.insurerRest, muted = true)
                    if (m.refundWaiting.isNotEmpty()) Sums("Refunds waiting (separate)", m.refundWaiting, muted = true)
                    if (m.refundUnstated > 0) Text(if (m.refundUnstated == 1) "1 refund waiting (sum not stated)" else "${m.refundUnstated} refunds waiting (sum not stated)", style = T.small, color = C.text2)
                    if (p.notCounted.isNotEmpty()) Text(p.notCounted, style = T.small, color = C.text2)
                }
                // A sum whose money nobody could read is no sum of the month. Its bill is where the person can say it.
                m.coinless.forEachIndexed { i, c -> if (i > 0 || sums || p.notCounted.isNotEmpty()) Rule(); BillTotals.coinless(c).let { (sum, whose) -> GoRow(sum, whose) { open(c) } } }
            } }
            is RecipeParts.Recurring -> Titled("Recurring", if (first) "${p.series.size + p.extraSubs.size} so far" else "${p.series.size + p.extraSubs.size}") { Panel {
                Listed(nav, "series", p.series, BillsPage.ROWS) { s ->
                    SeriesRow(s, today) { nav.go("series:${s.id}") }
                }
                p.extraSubs.forEach { s ->
                    if (p.series.isNotEmpty()) Rule()
                    MoneyRow(s.sub.name, s.sub.case.amount, s.line, s.lamp, "", "${s.sub.name}. ${BillCases.spokenAmount(s.sub.case.info).orEmpty()}. ${s.line}.") { open(s.sub.case) }
                }
            } }
            is RecipeParts.Subs -> Titled("Subscriptions", if (first) "${p.subs.size} so far" else "${p.subs.size}") { Panel {
                val costs = BillsPage.costs(p.subs)
                if (!first) costs.forEach { (month, year) -> Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(glue(month), style = T.bold, color = C.text); Text(glue(year), style = T.small, color = C.text2)
                }; Rule() }
                if (!first) BillsPage.notInCosts(p.subs).let { left -> if (left.isNotEmpty()) { Text(left, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), style = T.small, color = C.text2); Rule() } }
                Listed(nav, "subs", p.subs, BillsPage.ROWS) { s -> MoneyRow(s.sub.name, s.sub.case.amount, s.line, s.lamp, "", "${s.sub.name}. ${BillCases.spokenAmount(s.sub.case.info).orEmpty()}. ${s.line}.") { open(s.sub.case) } }
            } }
            is RecipeParts.All -> Panel { GoRow("All bills", p.line) { nav.go("all") } }
            is RecipeParts.Sent -> Panel { GoRow("Invoices you sent", p.line) { nav.go("sent") } }
            RecipeParts.Empty -> when (view?.face) {
                BillsPage.Face.LOOKING, BillsPage.Face.WAITING -> Say("No bill yet", "Bills show here as they are found. The first ones often take a few minutes.".takeIf { view.first && !closed && mail?.failing != true } ?: "Bills show here as they are found.")
                BillsPage.Face.NOTHING -> if (closed) Say("No bills yet", "") else NothingFound(mail!!, since, today, onAdd, onWhere)
                BillsPage.Face.NO_MAIL -> if (closed) Say("No bills yet", "") else NoMailbox(f, mail!!, onAdd)
                else -> {}
            }
            // What was asked comes before the papers, as on every folder page.
            RecipeParts.Papers -> { work(); papers() }
            RecipeParts.Mails -> mails()
            // Of Your people, which [PeopleBody] draws.
            is RecipeParts.Coming, is RecipeParts.Everybody -> {}
        }
        if (RecipeParts.Papers !in parts) work()
        if (missing && parts.none { it is RecipeParts.Due }) Panel { GoRow(MISSING_BILL, MISSING_BILL_NOTE, "add it", onAdd) }
        if (view != null && mail != null && !closed && mail.on.isNotEmpty() && !first && !mail.failing && view.face == BillsPage.Face.BILLS) FootLine(f, mail, today, onWhere)
    }
    val at = nav.at
    val showing = at.removePrefix("bill:").takeIf { it != at }?.toLongOrNull()?.let { BillCases.with(it, cases) }
    when {
        showing != null && BillsPage.asks(showing) && !closed -> MissingPage(f, showing, cases, state, files, covered, today, onPaper = onOpenPaper, snack = snack, scope = scope) { nav.back() }
        showing != null -> {
            val step = state.bills.firstOrNull { it.first.id == showing.id }?.first
            val paper = step?.let { e -> state.mails.firstOrNull { it.id == e.sourceId } }
            BillPage(f, showing, BillsPage.taken(cases, today).firstOrNull { it.sub.id == showing.id }, step, paper, state, files, covered, view?.papers?.get(showing.id).orEmpty(), today, closed, health, onOpenFolder, startCancel = startCancel && startCase == showing.id, snack = snack, scope = scope, onAddContract = onAdd,
                onOlder = { nav.go("older:${showing.id}") }, onPaper = onOpenPaper, onPay = {
                    val file = paper?.takeIf { it.isPaper }?.let { p -> files.firstOrNull { it.id == p.file && p.file != 0L } }?.let { FolderFiles.file(ctx, it) }
                    onPay(file?.takeIf { it.isFile }, paper?.text.orEmpty(), BillsPage.said(showing).copy(folder = f.id), showing.medical && paper?.id in covered)
                }) { nav.back() }
        }
        at.startsWith("series:") -> series.firstOrNull { "series:${it.id}" == at }?.let { s ->
            SeriesPage(f, s, today, covered, closed, snack, scope, onAdd = onAdd, onOpenBill = open) { nav.back() }
        }
        at == "all" -> AllBills(f, cases, series, nav, today, covered, closed, snack, scope, open, onOpenFolder) { nav.back() }
        at == "sent" -> SentPage(f, sent, covered, closed, snack, scope, onPaper = onOpenPaper) { nav.back() }
        at == "old" -> { val old = BillsPage.old(cases); LaunchedEffect(old.isEmpty()) { if (old.isEmpty()) nav.back() }
            Shown("Older bills", { nav.back() }) {
                Text(BillsPage.oldLine(old, today), style = T.body, color = C.text)
                Panel { Listed(nav, "old", old, BillsPage.MORE) { c -> val shut = billLocked(c, covered); MoneyRow(c.name, BillsPage.sum(c), BillsPage.oldDay(c, today), Lamp.none, BillsPage.about(c, today, shut), BillsPage.spoken(c, today, shut)) { open(c) } } }
                if (!closed && old.size > 1) OutlineButton(BillsPage.oldPaid(old.size), Modifier.fillMaxWidth()) { nav.back(); paid(old) }
            } }
        at.startsWith("older:") -> BillsPage.taken(cases, today).firstOrNull { "older:${it.sub.id}" == at }?.let { t -> Shown(t.sub.name, { nav.back() }) { Panel { Listed(nav, at, t.older, BillsPage.MORE) { c -> BillRow(c, today, covered) { open(c) } } } } }
        at == "maybe" && view != null -> MaybePage(f, view, nav, state, today, locked, onOpen = { onOpenPaper(it.id) }, onFill = open) { nav.back() }
        at == "nobill" -> NoBillPage(f, state, today, locked, onOpen = { m -> onOpenPaper(m.id) }, onAgain = onAgain, onNotThis = onNotThis, snack = snack, scope = scope) { nav.back() }
    }
    return true
}

/** One visible row of All bills: a recurring series or a single (or compare-owner) bill. */
internal sealed class AllBillRow {
    data class Series(val series: BillSeries.Series) : AllBillRow()
    data class Bill(val bill: BillCase) : AllBillRow()
}

/** Collapsed rows of one shelf and how many of them are recurring series. */
internal data class AllBillShelfRows(val rows: List<AllBillRow>, val seriesCount: Int) {
    fun subtitle(extras: Int = 0): String =
        if (seriesCount > 0 && seriesCount == rows.size && extras == 0) "$seriesCount series"
        else "${rows.size + extras}"
}

/** Collapses recurring series to their first case position and drops the non-owner side of same-shelf compare pairs. */
internal fun allBillRows(shelf: BillCategories.Shelf, seriesByBillId: Map<Long, BillSeries.Series>): AllBillShelfRows {
    val pairedOthers = shelf.cases.mapNotNull { it.compare?.other }.toSet()
    val seenSeries = HashSet<String>()
    val rows = ArrayList<AllBillRow>()
    var seriesCount = 0
    for (c in shelf.cases) {
        if (c.id in pairedOthers && c.compare == null) continue
        val s = seriesByBillId[c.id]
        if (s != null) {
            if (seenSeries.add(s.id)) {
                rows += AllBillRow.Series(s)
                seriesCount++
            }
        } else {
            rows += AllBillRow.Bill(c)
        }
    }
    return AllBillShelfRows(rows, seriesCount)
}

@Composable
private fun SeriesRow(s: BillSeries.Series, today: LocalDate, onOpen: () -> Unit) {
    val line = BillSeries.rowLine(s, today)
    val spoken = "${s.name}. ${s.amountLine}. ${s.rangeLine}. $line."
    MoneyRow(s.name, s.amountLine, line, if (s.largeJump) Lamp.amber else Lamp.none, if (s.drift) s.rangeLine else "", spoken, onOpen)
}

@Composable
private fun AllBillItemRow(
    row: AllBillRow,
    f: Folder,
    shelfKey: String,
    cases: List<BillCase>,
    today: LocalDate,
    covered: Set<Long>,
    closed: Boolean,
    snack: SnackbarHostState,
    scope: CoroutineScope,
    nav: BillsNav,
    open: (BillCase) -> Unit,
) {
    val ctx = LocalContext.current
    when (row) {
        is AllBillRow.Series -> SeriesRow(row.series, today) { nav.go("series:${row.series.id}") }
        is AllBillRow.Bill -> {
            val c = row.bill
            Column(Modifier.fillMaxWidth()) {
                if (c.compare != null) {
                    val shut = billLocked(c, covered)
                    val shortName = BillSections.shortDisplay(c.name).ifEmpty { c.name }
                    val spoken = BillsPage.spoken(c, today, shut).let { if (shortName != c.name && it.startsWith("${c.name}.")) shortName + it.removePrefix(c.name) else it }
                    MoneyRow(shortName, BillsPage.sum(c), "2 receipts? Check", Lamp.amber, "", spoken) { open(c) }
                } else {
                    BillRow(c, today, covered, about = true) { open(c) }
                }
                if (!closed && shelfKey == BillCategories.UNCATEGORISED && !BillCategories.isDelicate(c)) {
                    Box(Modifier.padding(start = 6.dp, bottom = 6.dp)) {
                        TextAction("Look up", C.text) {
                            scope.launch {
                                when (val r = MerchantLookup.runForBill(ctx, f.id, c, cases, userTapped = true)) {
                                    is MerchantLookup.Outcome.Found -> snack.showSnackbar("${c.name}: ${BillCategories.heading(r.key)} (${r.source})")
                                    MerchantLookup.Outcome.DelicateBlocked -> snack.showSnackbar("Kept on this phone.")
                                    else -> snack.showSnackbar("Could not identify ${c.name}.")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Every bill by section, the open ones first. Sections with few bills in a year are one row until they are tapped. */
@Composable
private fun AllBills(f: Folder, cases: List<BillCase>, series: List<BillSeries.Series>, nav: BillsNav, today: LocalDate, covered: Set<Long>, closed: Boolean, snack: SnackbarHostState, scope: CoroutineScope, open: (BillCase) -> Unit, onOpenFolder: (Long) -> Unit = {}, onBack: () -> Unit) = Shown("All bills", onBack) {
    val ctx = LocalContext.current
    val told = remember(f.told) { FolderTold.of(f) }
    val settings by app.caboose.data.Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    // Auto-resolve unknown non-delicate merchants once when enabled in Settings.
    LaunchedEffect(cases, settings.resolveMerchantsAuto, closed) {
        if (closed || !settings.resolveMerchantsAuto) return@LaunchedEffect
        val pending = cases.filter { c ->
            val mk = BillSections.merchantKey(c.read)
            val res = BillCategories.resolve(c, told.categoryOverrides, told.merchantCategories)
            mk.isNotEmpty() && mk !in told.merchantCategories && res.key == BillCategories.UNCATEGORISED && !res.delicate
        }.distinctBy { BillSections.merchantKey(it.read) }
        for (c in pending) MerchantLookup.runForBill(ctx, f.id, c, cases, userTapped = false)
    }
    val unpaidOrders by produceState(emptyList<app.caboose.shop.ShopOrders.UnpaidOrderLink>(), ctx) {
        value = withContext(Dispatchers.IO) {
            val shopDao = app.caboose.shop.ShopDesk.dao(ctx)
            val shopping = shopDao.shoppingOnce() ?: return@withContext emptyList()
            val orders = shopDao.ordersOnce(shopping.id)
            val fDao = FolderDesk.dao(ctx)
            val folders = orders.mapNotNull { o -> fDao.one(o.folderId)?.let { o.folderId to it } }.toMap()
            val entries = orders.associate { o -> o.folderId to fDao.entriesOnce(o.folderId) }
            app.caboose.shop.ShopOrders.unpaidOrderLinks(orders, folders, entries)
        }
    }
    val seriesByBillId = remember(series) {
        buildMap<Long, BillSeries.Series> { for (s in series) for (c in s.cases) put(c.id, s) }
    }
    val shelves = remember(cases, told.categoryOverrides, told.merchantCategories) {
        BillCategories.shelves(cases, told.categoryOverrides, told.merchantCategories)
    }
    val hasOneOffShelf = shelves.any { it.key == BillCategories.ONE_OFF }
    for (s in shelves.filter { !it.folded }) {
        val built = allBillRows(s, seriesByBillId)
        val extras = if (s.key == BillCategories.ONE_OFF) unpaidOrders else emptyList()
        Titled(s.heading, built.subtitle(extras.size)) {
            Panel {
                Listed(nav, "all ${s.key}", built.rows, BillsPage.ROWS) { row ->
                    AllBillItemRow(row, f, s.key, cases, today, covered, closed, snack, scope, nav, open)
                }
                extras.forEach { link ->
                    Rule()
                    GoRow("Unpaid order invoice · ${link.title}", link.amount) { onOpenFolder(link.folderId) }
                }
            }
        }
    }
    if (!hasOneOffShelf && unpaidOrders.isNotEmpty()) Titled("One-off bills", "${unpaidOrders.size}") {
        Panel {
            unpaidOrders.forEachIndexed { idx, link ->
                if (idx > 0) Rule()
                GoRow("Unpaid order invoice · ${link.title}", link.amount) { onOpenFolder(link.folderId) }
            }
        }
    }
    val folded = shelves.filter { it.folded }
    val (shut, unfolded) = folded.partition { "all ${it.key}" !in nav.shown }
    for (s in unfolded) {
        val built = allBillRows(s, seriesByBillId)
        Titled(s.heading, built.subtitle()) {
            Panel {
                Listed(nav, "all ${s.key}", built.rows, BillsPage.MORE) { row ->
                    AllBillItemRow(row, f, s.key, cases, today, covered, closed, snack, scope, nav, open)
                }
            }
        }
    }
    if (shut.isNotEmpty()) Panel {
        shut.forEachIndexed { i, s ->
            if (i > 0) Rule()
            val built = allBillRows(s, seriesByBillId)
            GoRow(s.heading, BillsPage.bills(built.rows.size)) { nav.shown["all ${s.key}"] = BillsPage.MORE }
        }
    }
}

/** The first look through the mailboxes, with how far it is. */
@Composable
private fun LookingBox(mail: BillsMail, today: LocalDate) = Panel(border = C.amber) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text("Looking through your mail", style = T.bold, color = C.text, modifier = Told)
    val of = mail.reach.sumOf { it.of }; val part = if (of == 0) 0f else (mail.reach.sumOf { it.judged }.toFloat() / of).coerceIn(0f, 1f)
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.line).clearAndSetSemantics { }) { Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(C.amber)) }
    Text(BillsPage.progress(mail.reach, ZoneId.systemDefault(), today), style = T.body, color = C.text)
    Text("You can leave this page. It goes on by itself.", style = T.small, color = C.text2)
} }

@Composable
private fun Say(title: String, line: String) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(title, style = headText(), color = C.text); if (line.isNotEmpty()) Text(line, style = T.body, color = C.text) }

@Composable
private fun NothingFound(mail: BillsMail, since: LocalDate?, today: LocalDate, onAdd: () -> Unit, onWhere: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Say("No bills in your mail", BillsPage.nothing(since, today))
    if (mail.reach.isNotEmpty()) Panel { mail.reach.forEachIndexed { i, r -> if (i > 0) Rule(); Pair2(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp), mail.named(r.boxId), BillsPage.mails(r.of)) } }
    Text("Do your bills go to another mailbox, or come on paper?", style = T.body, color = C.text)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { PrimaryButton("Add a bill", Modifier.fillMaxWidth(), onClick = onAdd); OutlineButton("Where to look", Modifier.fillMaxWidth(), onClick = onWhere) }
    Text("New bills show here when they come.", style = T.small, color = C.text2)
}

@Composable
private fun NoMailbox(f: Folder, mail: BillsMail, onAdd: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    if (mail.boxes.isEmpty()) {
        Say("Find your bills in your mail", "Connect the mailbox your bills come to. Then Caboose can look back 12 months.")
        PrimaryButton("Connect mail", Modifier.fillMaxWidth()) { app.caboose.surfaces.Links.wanted.value = app.caboose.surfaces.Place.Mail() }
    } else {
        Say("Find your bills in your mail", "Turn on the mailbox your bills come to. Caboose starts right away and looks back 12 months.")
        // Read before a mailbox can be turned on.
        Text(BILLS_MAIL, style = T.small, color = C.text2)
        Panel { MailboxRows(mail.boxes, mail.on, onChange = { id, on -> scope.launch { turnMailbox(ctx, f, id, on) } }) }
    }
    Titled("Or without mail") { OutlineButton("Add a bill", Modifier.fillMaxWidth(), onClick = onAdd) }
}

/** What an ordinary day says about the mailboxes, small and last. It opens Where to look. */
@Composable
private fun FootLine(f: Folder, mail: BillsMail, today: LocalDate, onWhere: () -> Unit) {
    val looking = mail.status?.state == ReadState.READING
    if (!looking && f.checkedAt <= 0) return
    Box(Modifier.heightIn(min = 48.dp).clickable(onClickLabel = "open where to look", role = Role.Button, onClick = onWhere), contentAlignment = Alignment.CenterStart) {
        Text(if (looking) "Looking for new mails" else "Mail checked ${BillsPage.checked(f.checkedAt, ZoneId.systemDefault(), today)}", style = T.small.copy(textDecoration = TextDecoration.Underline), color = C.text2)
    }
}

// The rows of the page

/** The soonest bill, which stands out with what to do about it. Pay opens the bill with its ways to pay and pays nothing. */
@Composable
private fun DueCard(c: BillCase, today: LocalDate, covered: Set<Long>, closed: Boolean, onOpen: () -> Unit, onPaid: () -> Unit) = Panel(border = C.text) { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val shut = billLocked(c, covered); val about = BillsPage.note(c, today, shut)
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "open the bill", role = Role.Button, onClick = onOpen).semantics(mergeDescendants = true) { contentDescription = BillsPage.spoken(c, today, shut) }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(c.name, style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp), color = C.text)
        BigMoney(c)
        LampLine(BillsPage.line(c) + if (about.isEmpty()) "" else ". $about", BillsPage.lamp(c))
    }
    if (!closed) ButtonPair { OutlineButton(if (c.info.isSplitShare) "I paid ${glue(c.amount)}" else "I paid it", spoken = "I paid it: ${c.name}", onClick = onPaid); if (c.held == null) PrimaryButton("Pay", spoken = "Pay ${c.name}", onClick = onOpen) else PrimaryButton("Look at it", spoken = "Look at the bill of ${c.name}", onClick = onOpen) }
} }

/** "25.00 EUR" with the sum large (owner share for partial share, cash paid for refund cases). [per] is " a month" of a subscription. */
@Composable
internal fun BigMoney(c: BillCase, per: String = "") {
    val big = bigText()
    val amt = c.info.payableAmount
    val cur = c.info.payableCurrency
    Text(buildAnnotatedString {
        withStyle(SpanStyle(fontSize = if (big) 24.sp else 32.sp, fontWeight = FontWeight.ExtraBold)) { append(BillTotals.shown(amt, "")) }
        withStyle(SpanStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold)) { append((if (cur.isEmpty()) "" else (if (big) " " else " ") + cur) + per) }
    }, style = T.bold.copy(fontSize = 17.sp, lineHeight = if (big) 30.sp else 38.sp), color = C.text)
}

/** One bill of a list, read as one sentence. */
@Composable
internal fun BillRow(c: BillCase, today: LocalDate, covered: Set<Long>, about: Boolean = false, onOpen: () -> Unit) {
    val shut = billLocked(c, covered)
    MoneyRow(c.name, BillsPage.sum(c), BillsPage.line(c), BillsPage.lamp(c), if (about || c.info.isSplitShare || c.info.isRefundCase) BillsPage.note(c, today, shut) else if (c.open) c.part else "", BillsPage.spoken(c, today, shut), onOpen)
}

/** A name with its sum at the end, the state with its lamp, and one more line. At the largest text the sum goes under the name. */
@Composable
internal fun MoneyRow(name: String, amount: String, line: String, lamp: Lamp, third: String, spoken: String, onOpen: () -> Unit) =
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "open the bill", role = Role.Button, onClick = onOpen).semantics(mergeDescendants = true) { contentDescription = spoken }
        .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Pair2(Modifier.fillMaxWidth(), name, amount)
        if (line.isNotEmpty()) LampLine(line, lamp)
        if (third.isNotEmpty()) Text(third, style = T.small, color = C.text2)
    }

@Composable
private fun Pair2(modifier: Modifier, left: String, right: String) = if (bigText()) Column(modifier) { Text(left, style = T.bold, color = C.text); if (right.isNotEmpty()) Text(glue(right), style = T.bold, color = C.text) }
    else Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { Text(left, style = T.bold, color = C.text, modifier = Modifier.weight(1f)); if (right.isNotEmpty()) Text(glue(right), style = T.bold, color = C.text) }

/** The words of a state with their lamp before them. One without a lamp has no dot. */
@Composable
internal fun LampLine(text: String, lamp: Lamp) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    lampColor(lamp)?.let { Box(Modifier.padding(top = if (bigText()) 12.dp else 7.dp)) { Lamp(it, 10.dp) } }
    Text(days(text), style = T.body, color = C.text)
}

@Composable
internal fun lampColor(l: Lamp): Color? = when (l) { Lamp.red -> C.accent; Lamp.amber -> C.amber; Lamp.green -> C.green; Lamp.none -> null }

/** A row that opens something: what it is, one more line, and the arrow. */
@Composable
internal fun GoRow(title: String, line: String = "", say: String = "open", onOpen: () -> Unit) =
    Row(Modifier.opens(say, onOpen).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(title, style = T.bold, color = C.text); if (line.isNotEmpty()) Text(glue(line), style = T.small, color = C.text2) }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(C.text2), modifier = Modifier.size(iconSize(20)))
    }

/** Stands in the place of papers of a bill that are under the lock. It opens the lock, or with [onOpen] the paper after it. */
@Composable
internal fun UnlockRow(title: String, onOpen: () -> Unit = {}) { val ctx = LocalContext.current
    Row(Modifier.opens("unlock") { AppLockUi.unlocked(ctx, true, PrivateWords.UNLOCK, onOpen) }.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        androidx.compose.material3.Icon(Ic.Lock, null, tint = C.text, modifier = Modifier.size(iconSize(24)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) { Text(title, style = T.bold, color = C.text); Text(PrivateWords.PRIVATE, style = T.small, color = C.text2) }
    }
}

/** The first [most] of [all] and a row "3 more" that shows the next ones. [says] is what its second line tells of them. */
@Composable
private fun <X> Listed(nav: BillsNav, name: String, all: List<X>, most: Int, says: (List<X>) -> String = { "" }, row: @Composable (X) -> Unit) {
    val n = nav.shown[name] ?: most.coerceAtLeast(0)
    // One row is not worth a tap to see it.
    val shown = if (all.size - n <= 1) all.size else n
    all.take(shown).forEachIndexed { i, x -> if (i > 0) Rule(); row(x) }
    if (shown < all.size) { if (shown > 0) Rule(); GoRow("${all.size - shown} more", says(all.drop(shown)), "show them") { nav.shown[name] = shown + BillsPage.MORE } }
}

/** One label with a sum for each currency, one under the other. */
@Composable
private fun Sums(label: String, sums: List<BillTotals.Money>, muted: Boolean = false) {
    if (sums.isEmpty()) return
    val words = sums.map { glue(BillTotals.text(it)) }
    val valueColor = if (muted) C.text2 else C.text
    val valueStyle = if (muted) T.body else T.bold
    if (bigText()) Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) { Text(label, style = if (muted) T.small else T.body, color = C.text2); words.forEach { Text(it, style = valueStyle, color = valueColor) } }
    else Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        Text(label, Modifier.weight(1f), style = if (muted) T.small else T.body, color = C.text2)
        Column(horizontalAlignment = Alignment.End) { words.forEach { Text(it, style = valueStyle, color = valueColor, textAlign = TextAlign.End) } }
    }
}

/** A heading with what stands at the end of its line, over a part of the page. */
@Composable
internal fun Titled(title: String, end: String = "", content: @Composable ColumnScope.() -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (end.isEmpty()) Section(title) else if (bigText() && end.length > 3) Column { Section(title); Stencil(end) }
    else Row(Modifier.fillMaxWidth()) { Section(title, Modifier.weight(1f)); Stencil(end) }
    content()
}

@Composable
internal fun headText() = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp)

/** A page of Your bills over the folder. */
@Composable
internal fun Shown(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, scroll: androidx.compose.foundation.ScrollState = rememberScrollState(), snack: SnackbarHostState? = null, content: @Composable ColumnScope.() -> Unit) = FullScreenDialog(C.bg, onBack) {
    Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
        ScreenBar(title, calm = true, leading = { IconBtn(Ic.Back, "Back to Your bills", onClick = onBack) }, actions = actions)
        UnderMessage(Modifier.weight(1f).imePadding(), message = { snack?.let { PassingMessage(it, Modifier.fillMaxWidth()) } }) { room ->
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp).padding(bottom = room), verticalArrangement = Arrangement.spacedBy(18.dp), content = content)
        }
    }
}

/** Keeps a number with its currency and a sum's plus with the number before it, so that a line never breaks inside them. */
internal fun glue(s: String) = s.replace(Regex("(\\d) ([A-Z]{3})\\b"), "$1 $2").replace(" + ", " + ")

/** Keeps a day in one piece: "Mon 28 Dec". */
internal fun days(s: String) = s.replace(Regex("\\b(Mon|Tue|Wed|Thu|Fri|Sat|Sun) (\\d{1,2}) ([A-Z][a-z]{2})\\b"), "$1 $2 $3")

/** True while the lock hides the treatment and the visit of [c], see [BillCases.hidden]. It follows the lock and the setting that turns it off. */
@Composable
internal fun billLocked(c: BillCase, covered: Set<Long>): Boolean = lockHides(BillCases.hidden(c, covered))
/** True while the lock hides what is [under] it. */
@Composable
internal fun lockHides(under: Boolean): Boolean {
    val on by app.caboose.data.Prefs.get(LocalContext.current).flow.collectAsState()
    return AppLockUi.hides(under) && on.lockOn
}
