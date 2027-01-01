package app.caboose.folders

import android.content.Context
import app.caboose.agent.*
import app.caboose.data.AppDb
import app.caboose.data.PersonLanguage
import app.caboose.data.Prefs
import app.caboose.mail.Fault
import app.caboose.mail.Faults
import app.caboose.mail.Full
import app.caboose.mail.MailException
import app.caboose.mail.MailHub
import app.caboose.mail.MailName
import app.caboose.mail.MailRoute
import app.caboose.mail.MailToolException
import app.caboose.ui.FolderReadStatus
import app.caboose.ui.ReadStatus
import app.caboose.net.Decide
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import app.caboose.net.told
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the app does for a folder right now. [fault] is why it stopped before the end, and [mail] says that a mailbox is the reason. */
data class FolderBusy(val done: Int = 0, val of: Int = 0, val fault: String = "", val looking: Boolean = false, val mail: Boolean = false, /** What is done with the papers now. */ val papers: String = "") { val running get() = fault.isEmpty() }

/** The search that began at an open mail: what it does now, then the [card] or why there is none. */
data class FolderFound(val line: String = "", val card: String = "", val fault: String = "")

/**
 * The guided start of a folder while it is under way, see "Three steps" in `docs/design/folder-many.md`. It outlives the screen, so that the
 * person can connect a mailbox and come back to the same step. [off] are the mailboxes switched off, [months] is 0 for any time and null
 * until the person picks one, [line] is what gathering says now, and [made] the folder once it is there. [bring] goes into it once it is.
 */
data class FolderStart(val step: Int = 1, val about: String = "", val boxes: Set<String> = emptySet(), val photos: Boolean = false, val months: Int? = null,
    val line: String = "", val fault: String = "", val made: Long = 0, val bring: FolderThing? = null,
    /** The start card of Your health is open on step 1. */
    val healthCard: Boolean = false,
    /** Health start card step: 1 = intro card, 2 = mail search step. */
    val healthStep: Int = 1,
    /** Someone else's health start card is open (asks "Whose health is it?"). */
    val healthSomeone: Boolean = false,
    /** Patient name entered on the someone-else start card. */
    val healthPatient: String = "",
    /** The person tapped A trip on step 1. */
    val trip: Boolean = false,
    /** Where to? of a trip whose line names no place: the person's answer, blank for Not sure yet. */
    val place: String = "",
    /** Your calendar on step 2 of a trip. */
    val calendar: Boolean = false,
    /** The person tapped Your bills on step 1 with at least one mailbox connected. */
    val bills: Boolean = false) {
    /** What the person set on the steps, for the trip of the new folder. */
    val setup: TripData get() = TripData(stops = listOfNotNull(place.trim().takeIf { it.isNotEmpty() }?.let { TripStated(it, source = TripStated.MINE) }), calendar = calendar)
}

/** The folders of the app: their work goes on when the page is closed. */
object FolderDesk {
    /** Whether a word is a town, region or country: the phone's geocoder. A test puts its own. */
    @Volatile var places: suspend (Context, String) -> Boolean = { c, w -> app.caboose.place.Position.isPlace(c, w) }
    /** A test puts its own mailboxes and model here. */
    @Volatile var workFor: ((Context) -> FolderWork)? = null
    val busy = MutableStateFlow<Map<Long, FolderBusy>>(emptyMap())
    private val turns = java.util.concurrent.ConcurrentHashMap<Long, Mutex>()
    private const val OFFER_MS = 86_400_000L
    const val WAIT_MS = 8_000L
    /** The same for somebody who waits for a voice. */
    const val WAIT_LIVE_MS = 3_000L
    /** For the questions of a look that nobody waits for. A server at home may need longer for many senders. */
    private const val LOOK_WAIT_MS = 60_000L

    fun dao(ctx: Context) = AppDb.get(ctx).folders()

    /** [unread] is set when the decision model gave an answer that cannot be read. */
    fun work(ctx: Context, unread: java.util.concurrent.atomic.AtomicBoolean = java.util.concurrent.atomic.AtomicBoolean()): FolderWork {
        workFor?.let { return it(ctx) }
        val down = java.util.concurrent.atomic.AtomicBoolean(false)
        val prefs = { Prefs.get(ctx).value }
        fun note(r: Scored): Scored { if (r is Scored.Silent) down.set(true); if (r is Scored.Unread) unread.set(true); return r }
        val w = FolderWork(dao(ctx), { MailHub.linkedAll(ctx) }, {
            val s = prefs(); val pick = Router.pick(Action.Background, s)
            val b = Budget.forCtx(ContextWindow.of(ctx, s.url, pick.model, Catalog.find(pick.model)))
            // The same share of the window that a file of a chat may take whole.
            FolderModel(b.part * 36 / 10) { system, user -> Rh(s).ask(pick.model, system, user, "folder", pick.intent, b.maxOut ?: 8_192, Tally(Int.MAX_VALUE)) }
        }, language = PersonLanguage.name(prefs()), cards = { app.caboose.letters.LetterKeep.told(ctx, it) },
            request = { line -> (Decide.of(prefs()).score(FolderRead.REQUEST, buildJsonObject { put("sentence", line) }, WAIT_MS, "interactive") as? Scored.Of)?.p()?.let { it >= FolderRead.REQUEST_ENOUGH } },
            mailCheck = { mail, entry -> FolderRead.reviewed(Decide.of(prefs()).scores(FolderRead.reviewQuestions(), FolderRead.reviewState(mail, entry), WAIT_MS, "background")) },
            owner = { line, task -> (Decide.of(prefs()).score(FolderRead.OWNER, FolderRead.owner(line, task), WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= FolderRead.OWNER_ENOUGH } },
            answered = { e, m -> (Decide.of(prefs()).score(FolderRead.ANSWERED_STEP, FolderRead.answeredStep(e, m), WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= FolderRead.ANSWERED_ENOUGH } },
            asks = { line -> (Decide.of(prefs()).score(FolderOwed.ASKS, buildJsonObject { put("sentence", line) }, WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= FolderOwed.ASKS_ENOUGH } },
            owes = { st -> FolderOwed.said(Decide.of(prefs()).scores(FolderOwed.questions(st), st, WAIT_MS, "background")) },
            same = { before, now -> (Decide.of(prefs()).score(FolderRead.SAME, FolderRead.same(before, now), WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= FolderRead.SAME_ENOUGH } },
            moved = { a, b -> (Decide.of(prefs()).score(FolderRead.MOVED, FolderRead.moved(a, b), WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= FolderRead.MOVED_ENOUGH } },
            where = { places(ctx, it) },
            travel = { line -> (Decide.of(prefs()).score(TripKind.ASK, buildJsonObject { put("line", line) }, WAIT_MS, "background") as? Scored.Of)?.p() },
            links = { fact, ids -> (Decide.of(prefs()).score(TermsLink.ASK, TermsLink.state(fact, ids), WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= TermsLink.ENOUGH } },
            brings = { a -> (Decide.of(prefs()).score(BringSame.BRINGS, BringSame.line(a), WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= BringSame.KEEPS } },
            sameBring = { a, b -> (Decide.of(prefs()).score(BringSame.ASK, BringSame.state(a, b), WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= BringSame.ENOUGH } },
            receipt = { q, st -> when (val s = note(Decide.of(prefs()).score(q, st, WAIT_MS, "background"))) { is Scored.Of -> s.p()?.let { it >= FolderRead.RECEIPT_ENOUGH }; else -> null } },
            section = { f -> (Decide.of(prefs()).scores(buildJsonObject { put(Decide.ONE, Decide.choice(BillSections.QUESTION, BillSections.options)) }, BillSections.state(f), WAIT_MS, "background") as? Scored.Of)?.odds() },
            creditor = { f -> BillVisit.options(f)?.let { o -> (Decide.of(prefs()).scores(buildJsonObject { put(Decide.ONE, Decide.choice(BillVisit.QUESTION, o)) }, BillVisit.state(f), WAIT_MS, "background") as? Scored.Of)?.odds() } },
            proven = { q, words -> (Decide.of(prefs()).score(q, buildJsonObject { put("words", words) }, WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= BillSide.PROVEN } == true },
            follows = { cases, info -> BillJoin.options(cases)?.let { o -> (Decide.of(prefs()).scores(buildJsonObject { put(Decide.ONE, Decide.choice(BillJoin.QUESTION, o)) }, BillJoin.state(info), WAIT_MS, "background") as? Scored.Of)?.odds() } },
            needed = { st -> (Decide.of(prefs()).score(TripNumbers.NEED, st, WAIT_MS, "background") as? Scored.Of)?.p() },
            billMail = { f ->
                val s = prefs()
                val a = Decide.of(s).scores(buildJsonObject { put(Decide.ONE, Decide.choice(BillMail.question(f), BillMail.options)) }, BillMail.state(f), LOOK_WAIT_MS, "background")
                BillMail.said(f, a) { q, st -> byWord(s, q, st) }
            },
            billSenders = { l ->
                val s = prefs()
                BillMail.sendersSaid(l, Decide.of(s).scores(BillMail.senderQuestions(l.size), BillMail.sendersState(l), LOOK_WAIT_MS, "background")) { q, st -> byWord(s, q, st) }
            },
            billHeads = AppDb.get(ctx).mailHeads(),
            generic = { st -> (Decide.of(prefs()).score(FolderRead.GENERIC, st, WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= FolderRead.GENERIC_ENOUGH } },
            personal = { st -> (Decide.of(prefs()).score(FolderRead.PERSONAL, st, WAIT_MS, "background") as? Scored.Of)?.p()?.let { it >= FolderRead.PERSONAL_ENOUGH } },
            belongs = { q, st -> when (val s = note(Decide.of(prefs()).score(q, st, WAIT_MS, "background"))) { is Scored.Of -> s.p()?.let { it >= FolderRead.TIDY_ENOUGH }; else -> null } },
            could = { q, st -> when (val s = Decide.of(prefs()).score(q, st, WAIT_MS, "background")) {
                is Scored.Of -> s.p()?.let { it >= FolderRead.COULD_BE }; Scored.Silent -> null
                Scored.Missing, Scored.Unread -> byWord(prefs(), FolderRead.BELONGS, st)?.let { it != Word.No }
            } },
            sameMatter = { q, st -> when (val s = note(Decide.of(prefs()).score(q, st, WAIT_MS, "background"))) { is Scored.Of -> s.p()?.let { it >= FolderRead.TIDY_ENOUGH }; else -> null } },
            numbersBefore = { withContext(Dispatchers.IO) { oldReads(ctx) } },
            cancelled = { a, text -> (Decide.of(prefs()).scores(buildJsonObject { put(Decide.ONE, Decide.choice(TicketCancel.QUESTION, TicketCancel.options(a))) }, TicketCancel.state(a, text), WAIT_MS, "background") as? Scored.Of)?.odds() },
            isOrder = { fid -> AppDb.get(ctx).shop().page(fid)?.role == app.caboose.shop.ShopPage.ORDER },
            isShopping = { fid -> AppDb.get(ctx).shop().page(fid)?.role == app.caboose.shop.ShopPage.SHOPPING },
            orderRead = { fid -> app.caboose.shop.ShopSpend.settle(ctx, fid) },
            isCheckedCarrier = { fid, sender, text ->
                val db = AppDb.get(ctx)
                val page = db.shop().page(fid) ?: return@FolderWork false
                val all = db.folders().mailsOnce(fid)
                val entries = FolderPapers.counted(all, db.folders().entriesOnce(fid))
                val parcel = app.caboose.shop.OrderParcel.numbers(entries).lastOrNull()?.value.orEmpty()
                if (parcel.isBlank()) false else {
                    val shop = page.shop.lowercase()
                    val domains = all.flatMap { it.hosts.split(' ') }.map { it.lowercase() }.filter { it.isNotBlank() && it != shop }.distinct()
                    val orders = listOf(app.caboose.shop.CarrierOrder(fid.toString(), parcel, domains))
                    app.caboose.shop.OrderFit.carrier(sender, text, orders) == fid.toString()
                }
            },
            cursors = AppDb.get(ctx).mailReads(),
            robots = app.caboose.shop.DbShopStore(app.caboose.shop.ShopDesk.dao(ctx)),
            copied = { f, folder, mail -> withContext(Dispatchers.IO) { FolderFiles.duplicate(ctx, f, folder, mail) } },
            fileHash = { fid -> withContext(Dispatchers.IO) { AppDb.get(ctx).folders().file(fid)?.let { f -> FolderFiles.file(ctx, f).takeIf { it.isFile }?.let { runCatching { HealthBring.sha256(it) }.getOrNull() } }.orEmpty() } },
            pdfPages = { fid -> withContext(Dispatchers.IO) {
                val f = AppDb.get(ctx).folders().file(fid)?.takeIf { it.mime == FolderFile.PDF } ?: return@withContext emptyList()
                val raw = FolderFiles.file(ctx, f).takeIf { it.isFile } ?: return@withContext emptyList()
                if (!app.caboose.docs.PdfWords.able) return@withContext emptyList()
                runCatching {
                    android.os.ParcelFileDescriptor.open(raw, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        app.caboose.docs.PdfWords.read(fd) { _, _ -> }.pages
                    }
                }.getOrDefault(emptyList())
            } })
        w.serverUnreachable = { down.get() }
        return w
    }

    /** The small chat model's word on [question] about [state]. Null when no answer came. */
    private suspend fun byWord(s: app.caboose.data.Settings, question: String, state: JsonObject): Word? =
        Decide(s.of(app.caboose.data.ModelJob.Chat), null).word(Router.pick(Action.Background, s, "").model, question, state.toString(), WORD_MS, "folder")
    private const val WORD_MS = 20_000L

    /** When this version first ran. What was read before may have the faults of an earlier version, see [FolderWork.numbersAgain]. */
    private fun oldReads(ctx: Context): Long {
        val kv = ctx.getSharedPreferences("old_reads", Context.MODE_PRIVATE)
        return kv.getLong("before", 0).takeIf { it > 0 } ?: System.currentTimeMillis().also { kv.edit().putLong("before", it).apply() }
    }

    /** The running jobs, which end when a restore puts other folders in their place. */
    @Volatile private var jobs = SupervisorJob()
    /** Waits for what runs now, so that no test leaves work to the next one. */
    internal suspend fun idle() = jobs.children.forEach { it.join() }

    /** Opens the page of a folder, or the person asks for it [now]: looks for new mails, reads them, and goes on where the app was closed. */
    fun look(ctx: Context, id: Long, now: Boolean = false): Job { val asked = Asked(); return run(ctx, id, asked) { w, said ->
        if (now) FolderFiles.clearRests(ctx, id)
        if (!ReadLine.lookRuns(MailHub.linkedAll(ctx).isNotEmpty())) { asked.mail = true; "" }
        else if (w.due(id, now)) {
            asked.mail = true
            said(FolderBusy(looking = true))
            try { w.look(id) { n, of -> FolderReadStatus.set(id, ReadStatus(ReadState.READING, count = n, of = of)) }.joinToString(" ") } catch (e: MailToolException) { e.message.orEmpty() } catch (e: MailException) { why(e) }
        } else ""
    } }

    /** Whether a run asked the mailboxes, or there is none to ask. Only then it can end or count what kept a look from them. */
    private class Asked { @Volatile var mail = false }

    /** The mailboxes that want a sign-in, by their names on the screen. */
    fun signedOut(ctx: Context): List<FolderBox> {
        val all = MailHub.linkedAll(ctx)
        return all.filter { it.trouble == MailRoute.NEEDS_SIGN_IN && it.store.value.read }.map { FolderBox(it.id, it.named(all)) }
    }

    /** Every mailbox by its name on the screen, and those [out] of them that want a sign-in. */
    data class Boxes(val all: List<FolderBox>, val out: List<FolderBox>)
    fun boxes(ctx: Context): Boxes = MailHub.linkedAll(ctx).let { l -> Boxes(l.map { FolderBox(it.id, it.named(l)) }, signedOut(ctx)) }

    /** The same, again with every change of a mailbox. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun boxesNow(ctx: Context): Flow<Boxes> = MailHub.accounts(ctx).flow
        .flatMapLatest { l -> if (l.isEmpty()) flowOf(Unit) else combine(l.map { it.store.flow }) {} }.map { boxes(ctx) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** Those of [out] that folder [f] needs. */
    fun wantedBy(f: Folder, out: List<FolderBox>): List<FolderBox> =
        if (f.state != Folder.KEPT || f.isPeople) emptyList() else if (f.asksSome) f.boxIds().let { own -> out.filter { it.id in own } } else out

    /** Keeps what stopped the run of folder [id], or that nothing did, see [LookStop]. */
    private suspend fun keepStop(ctx: Context, id: Long, looked: Boolean, fault: String, e: Throwable? = null, silent: Set<String> = emptySet()) {
        val out = dao(ctx).one(id)?.let { wantedBy(it, signedOut(ctx)).firstOrNull()?.name }
        val network = PackSky.online(ctx)
        val server = e?.let { LookStop.ofServer(it, network) }
        val why = when {
            server != null && (out == null || LookStop.ofServer(server)) -> server to ""
            out != null -> LookStop.SIGN_IN to out
            fault.isNotEmpty() && looked -> (if (network) LookStop.MAIL else LookStop.OFFLINE) to ""
            else -> null
        }
        tellStop(ctx, id) { was -> if (why != null) LookStop.after(was, why.first, why.second, System.currentTimeMillis(), if (why.first == LookStop.MAIL) silent.sorted() else emptyList()) else was?.takeIf { it.ofMail && !looked } }
    }

    private suspend fun tellStop(ctx: Context, id: Long, stop: (LookStop?) -> LookStop?) = FolderWork.writing.withLock {
        val d = dao(ctx); val t = FolderTold.of(d.one(id) ?: return@withLock); val now = stop(t.stop)
        if (now != t.stop) d.setTold(id, FolderTold.write(t.copy(stop = now)))
    }

    /** Folders whose mailbox was signed out since say so without a look, which could not be made. */
    suspend fun noteSignedOut(ctx: Context) {
        val all = signedOut(ctx); if (all.isEmpty()) return
        for (f in dao(ctx).keptOnce()) {
            val out = wantedBy(f, all).firstOrNull()?.name ?: continue
            if (FolderTold.of(f).stop?.let { it.ofServer || it.why == LookStop.SIGN_IN && it.who == out } != true) tellStop(ctx, f.id) { LookStop.after(it, LookStop.SIGN_IN, out, System.currentTimeMillis()) }
        }
    }

    /** What stopped one folder stops [others] too, so they are not tried for it. */
    internal suspend fun alsoStopped(ctx: Context, others: List<Long>, why: String) = others.forEach { id -> tellStop(ctx, id) { LookStop.after(it, why, "", System.currentTimeMillis()) } }

    /** Closes a folder and records the day it was closed. */
    suspend fun close(ctx: Context, id: Long) = FolderWork.writing.withLock {
        val d = dao(ctx)
        val f = d.one(id) ?: return@withLock
        d.setState(id, Folder.CLOSED)
        d.setTold(id, FolderTold.write(FolderTold.of(f).copy(closedOn = java.time.LocalDate.now().toString())))
    }

    /** Reopens a closed folder, clears its closed date, and looks for new mail. */
    suspend fun reopen(ctx: Context, id: Long) {
        FolderWork.writing.withLock {
            val d = dao(ctx)
            val f = d.one(id) ?: return@withLock
            d.setState(id, Folder.KEPT)
            d.setTold(id, FolderTold.write(FolderTold.of(f).copy(closedOn = "")))
        }
        look(ctx, id, now = true)
    }

    /** Reads what could not be read before, without a look at the mailbox. [first] has what the model answered for a mail of an order, by its row, when it read it first. */
    fun rest(ctx: Context, id: Long, first: Map<Long, app.caboose.shop.FirstReading> = emptyMap()): Job = run(ctx, id, first = first) { _, _ -> "" }

    /** Looks for new mails before a question is answered, but does not hold the answer up for long. Gives what the answer has to say about that. */
    suspend fun fresh(ctx: Context, id: Long, wait: Long = WAIT_MS): String {
        if (!work(ctx).due(id)) return ""
        val job = look(ctx, id)
        if (withTimeoutOrNull(wait) { job.join() } == null) return "New mails are still being looked for, so the newest may be missing."
        return busy.value[id]?.takeIf { !it.running }?.let { "${it.fault} New mails may be missing here." }.orEmpty()
    }

    /** True when a folder can be started: a mailbox can be read and the server has a model for it. */
    fun offered(ctx: Context) = MailHub.tools(ctx).any { it.name == FolderTool.NAME }

    /** Whether two bring lines ask for the same thing, by the decision model, or null without an answer. */
    suspend fun sameBring(ctx: Context, a: String, b: String): Boolean? = work(ctx).sameBring(a, b)

    /** The guided start that is open, or null. */
    val start = MutableStateFlow<FolderStart?>(null)
    /** A folder and the words for a new chat about it, which are not sent. */
    val question = MutableStateFlow<Pair<Long, String>?>(null)
    /** Where the person wanted to add a paper after gathering, by folder. */
    val addPaper = MutableStateFlow<Long?>(null)
    /** The folder whose camera opens at once, for a picture that is taken again. */
    val shoot = MutableStateFlow<Long?>(null)
    /** The paper that the picture taken by [shoot] takes the place of, 0 for none. */
    val replacing = MutableStateFlow(0L)
    /** The paper whose page opens at once, for screenshots (a debug seed). */
    val openPaper = MutableStateFlow<Long?>(null)
    /** The folder and the ticket that **Show ticket** in a notice opens full screen, once. */
    val openTicket = MutableStateFlow<Pair<Long, String>?>(null)
    /** Opens Where to look at once for a seeded folder. */
    val openWhere = MutableStateFlow<Long?>(null)
    /** Opens the statement review sheet at once for a seeded folder. */
    val openStatement = MutableStateFlow<Pair<Long, app.caboose.ui.StatementUi>?>(null)

    /** Starts Your bills, or finds it, and opens its page. Mailboxes stay off unless explicitly turned on. */
    fun startBills(ctx: Context, boxes: Set<String> = emptySet(), since: String = "", photos: Boolean = false) {
        val app = ctx.applicationContext
        start.value = (start.value ?: FolderStart()).copy(line = "Starting", fault = "")
        ContextEngine.scope.launch(jobs) {
            try {
                val allowed = MailHub.linkedAll(app).filter { it.trouble == null && it.id in boxes }.map { it.id }.toSet()
                val id = work(app).bills(allowed, since)
                if (allowed.isNotEmpty()) {
                    daoSetBoxes(app, id, allowed)
                    look(app, id, now = true)
                }
                if (photos) addPaper.value = id
                start.value = null; Links.wanted.value = Place.Folder(id)
            } catch (e: CancellationException) {
                start.update { it?.copy(line = "") }; throw e
            } catch (e: Exception) {
                start.update { it?.copy(line = "", fault = why(e)) }
            }
        }
    }

    /** Updates the one status line for Your bills from its turned-on mailboxes and cursors. Never shows an email address. */
    suspend fun syncBillsReadStatus(ctx: Context, id: Long) {
        val appCtx = ctx.applicationContext
        val f = dao(appCtx).one(id) ?: run {
            FolderReadStatus.clear(id); return
        }
        if (f.kind != Folder.BILLS) return
        if (f.state != Folder.KEPT) {
            FolderReadStatus.clear(id); return
        }
        val mails = dao(appCtx).mailsOnce(id)
        val boxes = f.boxIds()
        if (boxes.isEmpty()) {
            if (mails.any { !it.isPaper }) FolderReadStatus.set(id, ReadStatus(ReadState.NONE_ON))
            else FolderReadStatus.clear(id)
            return
        }
        val linked = MailHub.linkedAll(appCtx)
        val allNames = linked.map { MailName.Box(it.address, it.provider) }
        val active = linked.filter { it.id in boxes }
        if (active.isEmpty()) {
            FolderReadStatus.set(id, ReadStatus(ReadState.NONE_ON)); return
        }
        val cursors = AppDb.get(appCtx).mailReads().all(id).associateBy { it.boxId }
        val failing = active.mapNotNull { l ->
            val cur = cursors[l.id]
            val c = cur?.causeOrNull() ?: if (l.trouble != null) ReadCause.SIGNED_OUT else null
            c?.let { Triple(l, it, cur?.nextAt ?: 0L) }
        }
        val fmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        fun hhmm(ms: Long) = java.time.Instant.ofEpochMilli(if (ms > 0) ms else System.currentTimeMillis()).atZone(java.time.ZoneId.systemDefault()).format(fmt)
        if (failing.isEmpty()) {
            if (busy.value[id]?.looking == true) return
            // Only a span that was read to its end is said to be read.
            val w = work(appCtx)
            if (!w.through(f)) { val (n, of) = w.far(id); FolderReadStatus.set(id, ReadStatus(ReadState.READING, count = n, of = of)); return }
            FolderReadStatus.set(id, ReadStatus(ReadState.ALL_WELL, time = hhmm(f.checkedAt)))
            return
        }
        val first = failing.first()
        val firstName = MailName.of(MailName.Box(first.first.address, first.first.provider), allNames)
        val time = hhmm(first.third)
        // The mails that wait for the server's word, for the line that says that it did not answer.
        val waiting = if (failing.any { it.second == ReadCause.SERVER }) work(appCtx).far(id).let { (n, of) -> of - n } else 0
        val status = when {
            failing.size < active.size -> {
                val okNames = active.filter { l -> failing.none { it.first.id == l.id } }
                    .joinToString(", ") { MailName.of(MailName.Box(it.address, it.provider), allNames) }
                ReadStatus(ReadState.SOME_FAILING, first.second, name = firstName, time = time, others = "$okNames is read.")
            }
            failing.all { it.second == first.second } -> ReadStatus(ReadState.ALL_FAILING_SAME, first.second, time = time)
            else -> ReadStatus(ReadState.ALL_FAILING_DIFFERENT, first.second, name = firstName, time = time, more = failing.size - 1)
        }
        FolderReadStatus.set(id, status.copy(count = waiting))
    }

    /** Reads a shared bank statement once via a temporary cache file that is deleted immediately after reading. */
    suspend fun checkStatement(ctx: Context, id: Long, uri: android.net.Uri): FolderWork.StatementResult = withContext(Dispatchers.IO) {
        val appCtx = ctx.applicationContext
        val tmp = java.io.File.createTempFile("stmt-", ".tmp", appCtx.cacheDir)
        try {
            val stream = appCtx.contentResolver.openInputStream(uri) ?: return@withContext FolderWork.StatementResult(serverError = true)
            stream.use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
            val pdf = FolderFiles.kind(tmp) == FolderFile.PDF
            val words = app.caboose.scan.PaperRead.read(appCtx, tmp, pdf, Prefs.get(appCtx).value)
            if (words.text.isBlank()) FolderWork.StatementResult()
            else work(appCtx).checkStatement(id, words.text)
        } finally {
            tmp.delete()
        }
    }

    /** Starts Your health (or a separate health folder when [patient] is non-blank) and opens its page. */
    fun startHealth(ctx: Context, bring: FolderThing? = null, boxes: Set<String> = emptySet(), patient: String = "") {
        val app = ctx.applicationContext
        start.value = (start.value ?: FolderStart()).copy(line = "Starting", fault = "")
        ContextEngine.scope.launch(jobs) {
            try {
                val w = work(app); val id = w.health(patient)
                w.healthStart(id)
                if (boxes.isNotEmpty()) {
                    daoSetBoxes(app, id, boxes)
                    look(app, id, now = true)
                }
                bring?.let { t -> bring(app, id, t)?.let { told.value = id to it } }
                start.value = null; Links.wanted.value = Place.Folder(id)
            } catch (e: CancellationException) {
                start.update { it?.copy(line = "") }; throw e
            } catch (e: Exception) {
                start.update { it?.copy(line = "", fault = why(e)) }
            }
        }
    }

    /** Gathers the folder that [s] describes, from [since] on, and leaves it in [start] as made. With no line it is an empty folder. */
    fun gather(ctx: Context, s: FolderStart, since: String) {
        val app = ctx.applicationContext
        start.value = s.copy(line = "Starting", fault = "")
        ContextEngine.scope.launch(jobs) {
            try {
                val w = work(app)
                val boxes = MailHub.linkedAll(app).filter { it.trouble == null && it.id in s.boxes }.map { it.id }.toSet()
                val id = if (s.about.isBlank() || boxes.isEmpty() || !offered(app)) w.empty(s.about.trim().replaceFirstChar { it.uppercase() }).also { w.kind(it, s.about, "", s.trip, s.setup) }
                    else w.begin(s.about, FolderWork.Reach(boxes, since), s.trip, s.setup) { l -> start.update { it?.copy(line = l) } }
                if (boxes.isNotEmpty()) daoSetBoxes(app, id, boxes)
                s.bring?.let { t -> bring(app, id, t)?.let { told.value = id to it } }
                if (s.photos) addPaper.value = id
                start.value = null; Links.wanted.value = Place.Folder(id)
            }
            catch (e: CancellationException) { start.update { it?.copy(line = "") }; throw e }
            catch (e: Exception) { start.update { it?.copy(line = "", fault = why(e)) } }
        }
    }

    private suspend fun daoSetBoxes(ctx: Context, id: Long, boxes: Set<String>) = dao(ctx).setBoxes(id, boxes.joinToString(","))

    /** What the person set of the trip of folder [id]. Gives what was there, for Undo. The packing list has its own way in, [pack], so an older [trip] never takes a tick back. */
    suspend fun setTrip(ctx: Context, id: Long, trip: TripData): TripData = FolderWork.writing.withLock {
        val old = TripData.of(dao(ctx).one(id)?.trip.orEmpty())
        dao(ctx).setTrip(id, trip.copy(pack = old.pack).text)
        old
    }
    /** Changes the packing list of the trip [id]. Gives what was there, for Undo, or null when the folder is gone. */
    suspend fun pack(ctx: Context, id: Long, change: (PackData) -> PackData): PackData? = FolderWork.writing.withLock {
        val old = TripData.of(dao(ctx).one(id)?.trip ?: return@withLock null); val new = change(old.pack)
        if (new != old.pack) dao(ctx).setTrip(id, old.copy(pack = new).text)
        old.pack
    }

    /** After a restore without folders: what is ticked goes along to the things of About me that have the same words as those of [before]. */
    suspend fun repack(ctx: Context, before: List<app.caboose.data.Memory>): Unit = FolderWork.writing.withLock {
        fun packing(l: List<app.caboose.data.Memory>) = l.filter { app.caboose.agent.AboutMe.packs(it) }
        val was = packing(before).associate { it.id to app.caboose.agent.AboutMe.flat(it.text) }; val now = packing(AppDb.get(ctx).dao().memoriesOnce()).associate { app.caboose.agent.AboutMe.flat(it.text) to it.id }
        for (f in dao(ctx).allOnce()) { val t = TripData.of(f.trip); val p = t.pack.renumbered({ it }) { was[it]?.let(now::get) }; if (p != t.pack) dao(ctx).setTrip(f.id, t.copy(pack = p).text) }
    }

    /** Why something that the guided start was to bring could not go into the folder, for its page. */
    val told = MutableStateFlow<Pair<Long, String>?>(null)

    /** Puts a copy of [t] into the folder [id]. Gives why it could not, or null. */
    suspend fun bring(ctx: Context, id: Long, t: FolderThing): String? = try {
        if (t.from.isNotEmpty()) withContext(Dispatchers.IO) { java.io.File(t.from).takeIf { it.isFile }?.let { PrivatePapers.copied(ctx, PrivatePapers.key(it), if (t.path.isNotEmpty()) PrivatePapers.key(java.io.File(t.path)) else PrivatePapers.key(app.caboose.mail.MailText.clean(t.text))) } }
        if (t.path.isNotEmpty()) FolderFiles.add(ctx, id, FolderMail.SHARED, listOf(android.net.Uri.fromFile(java.io.File(t.path))), t.name)
        else FolderFiles.add(ctx, id, FolderMail.DOC, t.name, t.text)
        null
    } catch (e: CancellationException) { throw e } catch (e: Exception) { e.told("It could not go into the folder.") }

    /** Puts a [mail] into the folder [id]. Gives what to tell the person. */
    suspend fun put(ctx: Context, id: Long, account: String, mail: Full): String = try {
        val f = dao(ctx).one(id); if (work(ctx).put(id, account, mail)) { rest(ctx, id); "Kept in ${f?.shown}" } else "It is in ${f?.shown} already"
    } catch (e: CancellationException) { throw e } catch (e: Exception) { why(e) }

    /** The mails that **Keep track of this** was tapped on, by their Message-ID or number. */
    val found = MutableStateFlow<Map<String, FolderFound>>(emptyMap())
    /** Looks for the matter of [mail] and leaves a card for it in [found] under [key]. */
    fun keepTrack(ctx: Context, key: String, account: String, mail: Full) {
        if (found.value[key]?.line?.isNotEmpty() == true) return
        val app = ctx.applicationContext
        fun now(f: FolderFound) = found.update { it + (key to f) }
        now(FolderFound(line = "Reading the mail"))
        ContextEngine.scope.launch(jobs) {
            try {
                val id = work(app).from(account, mail) { now(FolderFound(line = it)) }; val f = id?.let { dao(app).one(it) }
                now(if (f == null) FolderFound(fault = "No folder could be made from this mail.") else FolderFound(card = FolderTool.card(f)))
            }
            catch (e: CancellationException) { now(FolderFound()); throw e }
            catch (e: Exception) { now(FolderFound(fault = why(e))) }
        }
    }
    /** What to tell the person when a search for a folder failed. */
    fun why(e: Exception) = if (e is MailException && e.fault == Fault.Offline && e.message != Faults.NO_NETWORK) "Your mailbox could not be reached." else if (e is MailException || e is MailToolException) e.message.orEmpty() else e.told("The folder could not be made.")

    /** The person gives the folder [name], or [null] for Caboose's own name. Gives what `given` was, for Undo. */
    suspend fun rename(ctx: Context, id: Long, name: String?): String? = work(ctx).rename(id, name)
    suspend fun restoreGiven(ctx: Context, id: Long, given: String) = work(ctx).restoreGiven(id, given)

    /** Does [word], a decision of the person, at once, and then reads what it brought in. */
    fun word(ctx: Context, id: Long, word: suspend (FolderWork) -> Unit) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch(jobs) { word(work(app)); run(app, id) { _, _ -> busy.value[id]?.takeIf { it.mail }?.fault.orEmpty() } }
    }

    /** Does [step], which gives what kept it from the mailbox, and then reads what is not read yet. One at a time for each folder. */
    private fun run(ctx: Context, id: Long, asked: Asked = Asked(), first: Map<Long, app.caboose.shop.FirstReading> = emptyMap(), step: suspend (FolderWork, (FolderBusy) -> Unit) -> String): Job {
        val app = ctx.applicationContext
        fun said(b: FolderBusy?) = busy.update { if (b == null) it - id else it + (id to b) }
        return ContextEngine.scope.launch(jobs) {
            turns.getOrPut(id) { Mutex() }.withLock {
                try {
                    val w = work(app); spoken(app, w); val fault = step(w, ::said)
                    FolderFiles.codes(app, id)
                    // A server that is away does not keep the papers from the phone.
                    val lost = try { w.read(id, first) { done, of -> said(FolderBusy(done, of)) }; null } catch (e: RhException) { e }
                    FolderFiles.keep(app, id) { said(FolderBusy(papers = it)) }
                    if (lost != null) throw lost
                    w.read(id, first) { done, of -> said(FolderBusy(done, of)) }
                    FolderFiles.passes(app, id)
                    RentalDesk.look(app, w, id)
                    FolderFiling.soon(app)
                    if (dao(app).one(id)?.kind == Folder.BILLS) syncBillsReadStatus(app, id)
                    keepStop(app, id, asked.mail, fault, silent = w.silent)
                    said(if (fault.isEmpty()) null else FolderBusy(fault = fault, mail = true))
                }
                catch (e: CancellationException) { said(null); throw e }
                catch (e: Exception) { keepStop(app, id, asked.mail, "", e); said(FolderBusy(fault = e.told("The mails could not be read."))) }
                // An error of the app is no reason to end it. The mail that caused it is marked, see FolderWork.read.
                catch (e: Throwable) { keepStop(app, id, asked.mail, "", e); said(FolderBusy(fault = "The mails could not be read.")) }
            }
        }
    }

    /** Once the person's language changed, the sentences on top are written again in it. */
    private suspend fun spoken(ctx: Context, w: FolderWork) {
        val prefs = Prefs.get(ctx); val now = PersonLanguage.name(prefs.value)
        if (prefs.value.saidIn != now) { w.unsay(); prefs.update { it.copy(saidIn = now) } }
    }

    /** **Add a medicine** from a picture: reading, then the paper it became, or why it could not. */
    data class MedRead(val reading: Boolean = false, val paper: Long = 0L, val fault: String = "")
    val medRead = MutableStateFlow<Map<Long, MedRead>>(emptyMap())

    /** Puts a picture or file into the health folder [id] and gives its paper's id. Throws [PaperFault] with what to tell the person. */
    fun interface MedReader { suspend fun read(ctx: Context, id: Long, how: String, uri: android.net.Uri, name: String): Long }

    /** The paper is kept like any other, read at once, and read for medicines with the numbers read twice when the server read a picture. */
    val medReader = MedReader { ctx, id, how, uri, name ->
        val dao = dao(ctx)
        turns.getOrPut(id) { Mutex() }.withLock {
            val before = dao.mailsOnce(id).map { it.id }.toSet()
            FolderFiles.add(ctx, id, how, listOf(uri), name)
            val p = dao.mailsOnce(id).firstOrNull { it.id !in before && it.isPaper } ?: throw PaperFault(HealthWords.MED_NOT_KEPT)
            FolderFiles.readOne(ctx, dao, id, p.id)
            val read = dao.mailsOnce(id).first { it.id == p.id }
            val phone = when (read.reader) {
                app.caboose.scan.Reader.SERVER -> mapOf(p.id to phoneWords(ctx, dao, read))
                app.caboose.scan.Reader.PHONE, app.caboose.scan.Reader.POOR -> mapOf(p.id to "")
                else -> emptyMap()
            }
            val w = work(ctx); spoken(ctx, w)
            w.healthRead(id, onlyIds = setOf(p.id), phone = phone)
            p.id
        }
    }

    /** The words this phone reads in the picture of [paper] by itself, the second reading of its numbers. Empty when it reads nothing well. */
    private suspend fun phoneWords(ctx: Context, dao: FolderDao, paper: FolderMail): String = withContext(Dispatchers.IO) {
        val f = dao.allFiles().firstOrNull { it.id == paper.file } ?: return@withContext ""
        try {
            app.caboose.scan.PaperRead.words(app.caboose.scan.PaperPages.read(ctx, FolderFiles.file(ctx, f), f.mime == FolderFile.PDF)) { app.caboose.mail.MailText.clean(it).trim() }
                .takeIf { it.by != app.caboose.scan.Reader.POOR }?.text.orEmpty()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { "" }
    }

    /** Reads [uri] for medicines with [reader]. Outlives the sheet: what is found waits in **Check these** when the sheet was closed. */
    fun readMedicines(ctx: Context, id: Long, how: String, uri: android.net.Uri, name: String, reader: MedReader = medReader) {
        val app = ctx.applicationContext
        medRead.update { it + (id to MedRead(reading = true)) }
        ContextEngine.scope.launch(jobs) {
            val got = try { MedRead(paper = reader.read(app, id, how, uri, name)) }
                catch (e: CancellationException) { medRead.update { it - id }; throw e }
                catch (e: Exception) { MedRead(fault = e.told(HealthWords.MED_NOT_READ)) }
            medRead.update { it + (id to got) }
        }
    }

    /** Live progress or end summary for **Bring in papers** on a health folder. */
    data class BringState(val reading: Int = 0, val total: Int = 0, val endLine: String = "") {
        val active: Boolean get() = total > 0 && reading > 0
    }
    val bringState = MutableStateFlow<Map<Long, BringState>>(emptyMap())

    /** Copies unique picked files into [id] (SHA-256 dedupe) and reads each one in order. Outlives the screen. */
    fun bringPapers(ctx: Context, id: Long, uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        val app = ctx.applicationContext
        ContextEngine.scope.launch(jobs) {
            turns.getOrPut(id) { Mutex() }.withLock {
                val dao = dao(app)
                val existingFiles = dao.allFiles().filter { it.folderId == id }
                val existingHashes = withContext(Dispatchers.IO) {
                    existingFiles.mapNotNull { f ->
                        val file = FolderFiles.file(app, f)
                        if (file.isFile) runCatching { HealthBring.sha256(file) }.getOrNull() else null
                    }.toSet()
                }
                val incoming = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        runCatching {
                            app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        }.getOrNull()?.let { bytes -> uri to HealthBring.sha256(bytes) }
                    }
                }
                val dedupe = HealthBring.dedupe(existingHashes, incoming.map { it.second })
                val addedIds = ArrayList<Long>()
                for (idx in dedupe.kept) {
                    val uri = incoming[idx].first
                    val name = runCatching {
                        app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                    }.getOrNull().orEmpty()
                    val before = dao.mailsOnce(id).map { it.id }.toSet()
                    val ok = runCatching { FolderFiles.add(app, id, FolderMail.SHARED, listOf(uri), name) }.isSuccess
                    if (ok) {
                        dao.mailsOnce(id).firstOrNull { it.id !in before && it.isPaper }?.let { addedIds += it.id }
                    }
                }
                val total = addedIds.size
                val w = work(app)
                spoken(app, w)
                addedIds.forEachIndexed { i, pid ->
                    bringState.update { it + (id to BringState(reading = i + 1, total = total)) }
                    runCatching { FolderFiles.readOne(app, dao, id, pid) }
                    runCatching { w.healthRead(id, onlyIds = setOf(pid)) }
                }
                bringState.update { it + (id to BringState(endLine = HealthWords.broughtIn(total, dedupe.skipped))) }
            }
        }
    }

    /** Resumes reading unread health papers (those not yet in [FolderTold.health]) when a health folder opens. */
    fun resumeUnreadHealthPapers(ctx: Context, id: Long) {
        if (bringState.value[id]?.active == true) return
        val app = ctx.applicationContext
        ContextEngine.scope.launch(jobs) {
            val f = dao(app).one(id)?.takeIf { it.state == Folder.KEPT && it.kind == Folder.HEALTH } ?: return@launch
            val told = FolderTold.of(f).health.toSet()
            val unread = HealthBring.unreadPaperIds(dao(app).mailsOnce(id), told)
            if (unread.isEmpty()) return@launch
            turns.getOrPut(id) { Mutex() }.withLock {
                val dao = dao(app)
                val w = work(app)
                spoken(app, w)
                val total = unread.size
                unread.forEachIndexed { i, pid ->
                    bringState.update { it + (id to BringState(reading = i + 1, total = total)) }
                    val mail = dao.mailsOnce(id).firstOrNull { it.id == pid } ?: return@forEachIndexed
                    if (mail.text.isBlank()) runCatching { FolderFiles.readOne(app, dao, id, pid) }
                    runCatching { w.healthRead(id, onlyIds = setOf(pid)) }
                }
                bringState.update { it + (id to BringState(endLine = "")) }
            }
        }
    }

    /** [c] without the ticks of what it does not hold. Another thing may get that number here. */
    private suspend fun packed(ctx: Context, c: FolderCopy): FolderCopy {
        val entries = c.entries.map { it.id }.toSet(); val things = AppDb.get(ctx).dao().memoriesOnce().map { it.id }.toSet()
        return FolderCopy(c.folders.map { f -> val t = TripData.of(f.trip); val p = t.pack.renumbered({ n -> n.takeIf { it in entries } }) { n -> n.takeIf { it in things } }; if (p == t.pack) f else f.copy(trip = t.copy(pack = p).text) }, c.mails, c.entries, c.files, c.links)
    }
    /** The folders of a backup in place of those on the phone. The things of About me come before them. */
    suspend fun replace(ctx: Context, c: FolderCopy) { jobs.cancel(); jobs = SupervisorJob(); busy.value = emptyMap(); found.value = emptyMap(); bringState.value = emptyMap(); FolderWork.replace(dao(ctx), packed(ctx, c)); FolderFiles.restored(ctx, java.io.File(ctx.filesDir, "media"), c.files); FolderFiles.tidy(ctx); FolderFiling.soon(ctx) }

    private suspend fun folderHashes(ctx: Context, dao: FolderDao, ids: Set<Long>): Set<String> {
        if (ids.isEmpty()) return emptySet()
        val files = dao.allFiles().filter { it.folderId in ids }.map { FolderFiles.file(ctx, it) }
        val texts = dao.allMails().filter { it.folderId in ids && it.isPaper }.map { it.text }
        return PrivatePapers.hashesOf(ctx, files, texts)
    }

    /** The page was left, so what could be undone on it is over. */
    fun purge(ctx: Context, id: Long) { ContextEngine.scope.launch {
        val dao = dao(ctx)
        val candidates = if (dao.one(id)?.state == Folder.REMOVED) folderHashes(ctx, dao, setOf(id)) else emptySet()
        dao.purge(id); PrivateNotes.sweep(ctx); FolderFiles.tidy(ctx, left = true); PrivatePapers.prune(ctx, candidates); FolderFiling.soon(ctx)
    } }
    fun sweep(ctx: Context) { ContextEngine.scope.launch {
        val now = System.currentTimeMillis(); val before = now - OFFER_MS; val dao = dao(ctx)
        FolderFiles.adoptOld(ctx); PrivatePapers.settle(ctx)
        val gone = dao.allOnce().filter { it.state == Folder.REMOVED || (it.state == Folder.OFFER && it.createdAt < before) }.map { it.id }.toSet()
        val candidates = folderHashes(ctx, dao, gone)
        dao.sweep(before); PrivateNotes.sweep(ctx); FolderFiles.tidy(ctx, left = true)
        PrivatePapers.prune(ctx, candidates); PrivatePapers.prune(ctx, before = now - app.caboose.data.ChatFiles.DAY_MS)
        FolderFiling.soon(ctx)
    } }
    // MARK: Practice search and page

    suspend fun findPractice(ctx: Context, name: String, town: String? = null): List<HealthRead.PracticeHit> =
        withContext(Dispatchers.IO) { work(ctx).findPractice(name, town, PersonLanguage.name(Prefs.get(ctx).value)) }

    suspend fun previewPractice(ctx: Context, hit: HealthRead.PracticeHit): HealthPage.Preview =
        withContext(Dispatchers.IO) { work(ctx).previewPractice(hit, PersonLanguage.name(Prefs.get(ctx).value)) }

    /** Confirms the page and its order sentence in one tap, then reads it now. */
    suspend fun usePracticePage(ctx: Context, id: Long, name: String, phone: String, old: PracticeInfo, hit: HealthRead.PracticeHit, preview: HealthPage.Preview) {
        val typed = phone.trim()
        val usePagePhone = typed.isEmpty() && preview.phone.isNotBlank()
        val info = PracticeInfo(
            phone = if (usePagePhone) preview.phone else typed,
            phoneFromPage = old.phoneFromPage || usePagePhone,
            page = preview.page, site = hit.site, title = preview.title, minute = HealthPage.minuteFor(),
            ways = preview.ways, way_quote = preview.wayQuote, mail = preview.mail,
        )
        withContext(Dispatchers.IO) {
            val w = work(ctx)
            w.savePracticeInfo(id, name, info)
            w.readPracticePage(id, force = true, language = PersonLanguage.name(Prefs.get(ctx).value))
        }
    }

    /** Reads the practice page when due, on opening the folder or after confirming a page. */
    fun readPractice(ctx: Context, id: Long, force: Boolean = false): Job = ContextEngine.scope.launch(jobs) {
        withContext(Dispatchers.IO) {
            runCatching { work(ctx).readPracticePage(id, force = force, region = HealthOrders.region()) }
        }
    }

    /** Daily worker: reads every kept practice page that is due. */
    suspend fun runPracticePages(ctx: Context): String = withContext(Dispatchers.IO) {
        var fault = ""
        for (f in dao(ctx).allOnce()) {
            if (f.state != Folder.KEPT || f.kind != Folder.HEALTH) continue
            val mails = dao(ctx).mailsOnce(f.id)
            val p = FolderPapers.counted(mails, dao(ctx).entriesOnce(f.id)).firstOrNull { it.kind == "person" && it.label == "practice" && !it.gone } ?: continue
            val info = HealthOrders.parsePractice(p)
            if (info.page.isBlank()) continue
            runCatching { work(ctx).readPracticePage(f.id, force = false, region = HealthOrders.region()) }.onSuccess { if (it.isNotEmpty()) fault = it }
        }
        fault
    }

}
