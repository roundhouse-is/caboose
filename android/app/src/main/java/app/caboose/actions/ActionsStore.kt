package app.caboose.actions

import android.content.Context
import androidx.room.InvalidationTracker
import app.caboose.agent.CutStep
import app.caboose.agent.Gates
import app.caboose.bills.Bill
import app.caboose.bills.BillNote
import app.caboose.bills.BillSay
import app.caboose.bills.BillTold
import app.caboose.data.AppDb
import app.caboose.parcel.ParcelRows
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
import app.caboose.data.Prefs
import app.caboose.data.RunHistory
import app.caboose.data.needsYou
import app.caboose.agent.RunCheck
import app.caboose.work.RunReply
import app.caboose.folders.BillCases
import app.caboose.folders.BillPaid
import app.caboose.folders.BillSubs
import app.caboose.folders.BillTotals
import app.caboose.folders.CoverPart
import app.caboose.folders.Folder
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderRemind
import app.caboose.folders.FolderReply
import app.caboose.folders.FolderState
import app.caboose.folders.FolderSpot
import app.caboose.folders.FolderTold
import app.caboose.folders.FolderWatch
import app.caboose.folders.HealthOrders
import app.caboose.folders.HealthWords
import app.caboose.folders.Leg
import app.caboose.folders.MissingTime
import app.caboose.folders.PackDesk
import app.caboose.folders.Nudge
import app.caboose.folders.People
import app.caboose.folders.PeopleWork
import app.caboose.letters.LetterItem
import app.caboose.letters.LetterKeep
import app.caboose.letters.LetterNote
import app.caboose.letters.LetterRun
import app.caboose.letters.LetterSteps
import app.caboose.mail.MailCore
import app.caboose.mail.MailHub
import app.caboose.mail.MailNotif
import app.caboose.mail.MailText
import app.caboose.mail.Reminder
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import app.caboose.surfaces.Links
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Place
import app.caboose.surfaces.Plan
import app.caboose.surfaces.Shade
import app.caboose.widget.WidgetSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Until when Later moved a letter step, a bill or an order: "2027-01-04" for that morning, "2027-01-04T18:00" for that evening. No item words are kept. */
object LaterStore {
    private const val FILE = "action_later"
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun until(raw: String?): LocalDateTime? = raw?.let { runCatching { if ('T' in it) LocalDateTime.parse(it) else LocalDate.parse(it).atTime(MorningNotice.MORNING) }.getOrNull() }

    /** The day until which [key] is hidden, or null when it is not. What comes back this evening counts as tomorrow until then. */
    fun get(ctx: Context, key: String, today: LocalDate, clock: LocalTime = LocalTime.now()): LocalDate? {
        val raw = sp(ctx).getString(key, null) ?: return null
        val d = until(raw)
        if (d == null || d.toLocalDate() < today) {
            sp(ctx).edit().remove(key).apply()
            return null
        }
        return d.toLocalDate().takeIf { it > today } ?: today.plusDays(1).takeIf { 'T' in raw && clock < d.toLocalTime() }
    }

    /** The time of [today] at which [key] came back, or null when it did not. */
    fun back(ctx: Context, key: String, today: LocalDate, clock: LocalTime): LocalTime? = until(sp(ctx).getString(key, null))?.takeIf { it.toLocalDate() == today && it.toLocalTime() <= clock }?.toLocalTime()
    fun evening(ctx: Context, today: LocalDate): Boolean = sp(ctx).all.values.any { it == "${today.atTime(MorningNotice.EVENING)}" }

    fun set(ctx: Context, key: String, until: LocalDate?) = put(ctx, key, until?.toString())
    fun set(ctx: Context, key: String, until: LocalDateTime) = put(ctx, key, if (until.toLocalTime() == MorningNotice.MORNING) "${until.toLocalDate()}" else "$until")
    fun raw(ctx: Context, key: String): String? = sp(ctx).getString(key, null)
    fun put(ctx: Context, key: String, raw: String?) {
        sp(ctx).edit().apply { if (raw == null) remove(key) else putString(key, raw) }.apply()
        ActionsStore.bump()
    }

    fun clear(ctx: Context) {
        sp(ctx).edit().clear().apply()
        ActionsStore.bump()
    }
}

/**
 * Reads live pointers from folders, letters, bills, reminders, mail reminders, open approvals and stopped runs.
 * Stores nothing of its own and acts directly on the original record.
 */
object ActionsStore {
    /** The rows that Later moves to the evening when they end today. */
    val TO_EVENING = setOf(ActionKind.FOLDER_STEP, ActionKind.FOLDER_REPLY, ActionKind.LETTER_STEP, ActionKind.BILL)
    private val bumps = MutableStateFlow(0L)
    fun bump() { bumps.value = bumps.value + 1 }

    @OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun flow(ctx: Context): Flow<ActionBoard> {
        val app = ctx.applicationContext
        val db = AppDb.get(app)
        val dbPing = callbackFlow {
            trySend(Unit)
            val obs = object : InvalidationTracker.Observer(
                arrayOf("folders", "folder_mails", "folder_entries", "reminders", "messages", "conversations", "automations", "automation_runs", "watches", "watch_sources", "watch_events", "price_watches", "shop_watches", "shop_deals", "shop_alerts"),
            ) {
                override fun onInvalidated(tables: Set<String>) { trySend(Unit) }
            }
            db.invalidationTracker.addObserver(obs)
            awaitClose { db.invalidationTracker.removeObserver(obs) }
        }
        val mailPing = MailHub.accounts(app).flow.flatMapLatest { list ->
            if (list.isEmpty()) flowOf(Unit)
            else combine(list.map { it.store.flow }) { }
        }
        return combine(
            dbPing,
            Gates.openFlow,
            bumps,
            mailPing,
            ParcelRows.clock(),
        ) { _, gates, _, _, _ -> gates }
            .debounce(80)
            .map { gates -> withContext(Dispatchers.IO) { snapshot(app, db, ZonedDateTime.now(), gates, MailHub.accounts(app).all) } }
    }

    suspend fun snapshot(
        ctx: Context,
        db: AppDb = AppDb.get(ctx),
        now: ZonedDateTime = ZonedDateTime.now(),
        gates: List<app.caboose.agent.OpenGate> = app.caboose.agent.Gates.openFlow.value,
        mailAccounts: List<MailCore> = MailHub.accounts(ctx).all,
    ): ActionBoard {
        val inputs = collectInputs(ctx, db, now, gates, mailAccounts)
        return ActionRules.build(inputs, now.toLocalDate())
    }

    suspend fun count(ctx: Context): Pair<Int, Int> =
        snapshot(ctx).let { it.count to it.overdueCount }

    private suspend fun collectInputs(
        ctx: Context,
        db: AppDb,
        now: ZonedDateTime,
        gates: List<app.caboose.agent.OpenGate>,
        mailAccounts: List<MailCore>,
    ): List<ActionInput> {
        val today = now.toLocalDate()
        val zone = now.zone
        val out = ArrayList<ActionInput>()
        val openGateChats = gates.mapNotNull { it.chatId }.toSet()
        suspend fun health(chat: String?) = app.caboose.folders.HealthChats.healthFolder(ctx, chat)?.shown.orEmpty()

        for (g in gates) {
            val head = g.gate.summary.lineSequence().firstOrNull().orEmpty().ifBlank { g.gate.step.name }
            out += ActionInput(
                id = "gate:${g.id}",
                kind = ActionKind.APPROVAL,
                title = head,
                fromKind = if (g.isRun) "Run" else "Chat",
                fromName = if (g.temporary) "Temporary chat" else g.chatTitle.ifBlank { "Caboose" },
                at = g.at,
                target = ActionTarget.ChatGate(g.id, g.chatId, g.temporary),
                gateSummary = g.gate.summary,
                gateTool = g.gate.tool,
                gateRisk = g.gate.step.risk,
                gateYes = g.gate.yes,
                health = health(g.chatId),
            )
        }

        val autos = db.dao().automationsOnce().associateBy { it.id }
        val latestRuns = db.runs().latestPerAutomationOnce()
        for (r in latestRuns) {
            if (!r.needsYou) continue
            val asks = r.status == RunHistory.ASKS
            if (r.conversationId != null && r.conversationId in openGateChats) continue
            val a = autos[r.automationId] ?: continue
            val zdt = Instant.ofEpochMilli(r.at).atZone(zone)
            out += ActionInput(
                id = "run:${r.id}",
                kind = ActionKind.RUN,
                title = if (asks) RunCheck.title(a.name) else if (r.status == RunHistory.UNSURE) CutStep.title(a.name) else "${a.name} stopped for your OK",
                fromKind = "Run",
                fromName = a.name,
                at = r.at,
                dueDay = zdt.toLocalDate(),
                dueTime = zdt.toLocalTime().withSecond(0).withNano(0),
                primaryButton = if (asks) RunReply.LABEL else if (r.status == RunHistory.UNSURE) "Look" else "",
                target = ActionTarget.RunStop(a.id, r.conversationId, asks),
            )
        }

        val convIds = db.dao().allConversations().map { it.id }.toSet()
        val allFolders = db.folders().allOnce()
        val keptFolders = allFolders.filter { it.state == Folder.KEPT }.associateBy { it.id }
        val ownedReminders = HashSet<Long>()
        // The paper under a step, read only when a letter and a folder ask for the same thing.
        val pages = HashMap<String, () -> ActionPage>()

        for (m in db.dao().ofKind(LetterNote.KIND)) {
            val note = LetterNote.of(m) ?: continue
            note.reminders.forEach { ownedReminders += it.id }
            if (note.doneOn != null) continue
            val inKeptFolder = note.kept && note.folder in keptFolders
            val chatLive = m.conversationId in convIds
            if (!chatLive && !inKeptFolder) continue
            val folderName = if (inKeptFolder) keptFolders[note.folder]?.shown.orEmpty() else ""
            val sender = note.letter.sender.ifBlank { "Letter" }
            note.letter.items.forEachIndexed { idx, item ->
                if (!item.open || !item.sure) return@forEachIndexed
                val day = item.day ?: return@forEachIndexed
                val time = FolderCheck.time(item.value)
                val key = "letter:${m.id}:$idx"
                out += ActionInput(
                    id = key,
                    kind = ActionKind.LETTER_STEP,
                    title = item.words.ifBlank { "An appointment" },
                    fromKind = "Letter",
                    fromName = sender,
                    at = m.createdAt,
                    dueDay = day,
                    dueTime = time,
                    folderId = if (inKeptFolder) "${note.folder}" else "",
                    folderName = folderName,
                    snoozedUntil = LaterStore.get(ctx, key, today, now.toLocalTime()),
                    target = ActionTarget.LetterStep(m.id, idx, note.folder),
                    health = health(m.conversationId),
                )
                if (!inKeptFolder) pages[key] = { ActionPage(item.quote, LetterRun.words(m, note)?.pages?.joinToString("\n").orEmpty()) }
            }
        }

        val mailsByFolder = db.folders().allMails().groupBy { it.folderId }
        val entriesByFolder = db.folders().allEntries().groupBy { it.folderId }
        val away = keptFolders.values.filter { it.kind == Folder.TRIP }.mapNotNull { PackDesk.away(it, FolderState(mailsByFolder[it.id].orEmpty(), entriesByFolder[it.id].orEmpty(), zone), today) }
        val region = java.util.Locale.getDefault().country
        val books = ArrayList<BillPaid.Book>(); val drawn = HashSet<Long>()
        fun rowKey(fid: Long, entry: Long, stage: String) = "row:folder:$fid:med:$entry:$stage"
        for ((fid, f) in keptFolders) {
            val state = FolderState(mailsByFolder[fid].orEmpty(), entriesByFolder[fid].orEmpty(), zone)
            val told = FolderTold.of(f)
            if (f.isPeople) {
                val book = People.Book(state.given, today, zone)
                // The birthday itself, on the day before and on its day. Until then Your shopping asks about a gift.
                for (b in book.birthdays) if (b.day <= today.plusDays(1)) {
                    val key = birthKey(b.entry, "${b.day}")
                    out += ActionInput(id = "folder:$fid:$key", kind = ActionKind.FOLDER_STEP, title = b.title, fromKind = "Folder", fromName = b.from.ifEmpty { People.NAME }, at = b.who.at, dueDay = b.day, folderId = "$fid",
                        primaryButton = "Done", snoozedUntil = told.hidden(key, now.toLocalDateTime()), target = ActionTarget.Birthday(fid, b.entry, "${b.day}"))
                }
                for (p in book.people) for (e in p.open(p.next + p.owe)) {
                    // Without a day it waits on the page of the person.
                    val by = FolderCheck.date(e.due) ?: continue
                    out += ActionInput(id = "folder:$fid:step:${e.id}", kind = ActionKind.FOLDER_STEP, title = e.words, fromKind = "Folder", fromName = p.name, at = e.at, dueDay = by, folderId = "$fid",
                        primaryButton = "Done", snoozedUntil = told.hidden("turn:${e.id}:$by", now.toLocalDateTime()), target = ActionTarget.FolderStep(fid, e.id, people = true))
                }
                continue
            }
            val trips = if (f.kind == Folder.HEALTH && state.patient.isEmpty()) away else emptyList()
            val remind = FolderRemind(state, told, f.seenAt, now, trips = trips)

            val cases = BillCases.of(state, zone, today)
            val casesById = cases.associateBy { it.id }
            for (entry in state.openSteps) {
                drawn += entry.id
                val by = FolderCheck.date(entry.due)
                val about = if (by != null) "turn:${entry.id}:$by" else "step:${entry.id}"
                val snoozed = told.hidden(about, now.toLocalDateTime())
                val reply = FolderReply.canReply(state, entry)
                val splitCase = casesById[entry.id]?.takeIf { it.open && it.info.isSplitShare }
                out += ActionInput(
                    id = "folder:$fid:${if (reply) "reply" else "step"}:${entry.id}",
                    kind = if (reply) ActionKind.FOLDER_REPLY else ActionKind.FOLDER_STEP,
                    title = entry.words,
                    fromKind = "Folder",
                    fromName = f.shown,
                    at = entry.at,
                    dueDay = by,
                    folderId = "$fid",
                    note = splitCase?.let { "Your part of ${BillTotals.shown(it.info.wholeBill, it.info.currency)}. Insurer pays the rest." }.orEmpty(),
                    primaryButton = if (reply) "" else splitCase?.let { "I paid ${it.amount}" } ?: CoverPart.button(entry),
                    snoozedUntil = snoozed,
                    target = if (reply) ActionTarget.FolderReply(fid, entry.id) else ActionTarget.FolderStep(fid, entry.id),
                )
                state.mail(entry)?.takeIf { it.isPaper }?.let { p -> pages[out.last().id] = { ActionPage(entry.quote, p.text) } }
            }

            if (f.kind == Folder.BILLS) books += BillPaid.book(fid, true, state, entriesByFolder[fid].orEmpty(), cases)
            for (sub in BillSubs.of(cases, today)) {
                val row = BillSubs.cancelRow(sub, today, told.kept.toSet()) ?: continue
                val at = entriesByFolder[fid].orEmpty().firstOrNull { it.id == sub.id }?.at ?: f.createdAt
                out += ActionInput(
                    id = "folder:$fid:${row.id}",
                    kind = ActionKind.SUBSCRIPTION_CANCEL,
                    title = row.title,
                    fromKind = "Folder",
                    fromName = f.shown,
                    at = at,
                    dueDay = row.dueDay,
                    folderId = "$fid",
                    folderName = f.shown,
                    snoozedUntil = LaterStore.get(ctx, "folder:$fid:${row.id}", today, now.toLocalTime()),
                    target = ActionTarget.SubscriptionCancel(fid, sub.id, row.cancelBy.toString()),
                )
            }
            if (f.kind == Folder.HEALTH) {
                for (e in state.health.filter { it.kind == "medicine" && it.sure }) {
                    val info = HealthOrders.parseInfo(e)
                    val order = HealthOrders.order(e.value, info, region, HealthOrders.closed(state.health), state.patient, trips)
                    val turn = order.turn ?: continue
                    val stage = if (info.stage == "collect") "collect" else "order"
                    val key = rowKey(fid, e.id, stage)
                    val snoozed = told.hidden(key, now.toLocalDateTime())
                    out += ActionInput(
                        id = "folder:$fid:med:${e.id}:$stage",
                        kind = ActionKind.FOLDER_STEP,
                        title = turn.title,
                        fromKind = "Folder",
                        fromName = f.shown,
                        at = e.at,
                        dueDay = turn.due,
                        folderId = "$fid",
                        folderName = f.shown,
                        note = turn.line.orEmpty(),
                        primaryButton = if (stage == "collect") HealthWords.PICKED_UP else HealthWords.I_ORDERED,
                        snoozedUntil = snoozed,
                        target = ActionTarget.Medicine(fid, e.id, stage),
                    )
                }
            }

            for (e in state.asks) {
                val mine = state.against(e, told.movedSame)
                val title = if (mine != null && e.kind == Leg.KIND) MissingTime.differs(e, mine)
                else if (mine != null) {
                    "Theirs says ${e.value.ifBlank { e.words }}, you wrote ${mine.value.ifBlank { mine.words }}"
                } else {
                    "A mail says ${e.words} again"
                }
                out += ActionInput(
                    id = "folder:$fid:ask:${e.id}",
                    kind = ActionKind.FOLDER_DECIDE,
                    title = title,
                    fromKind = "Folder",
                    fromName = f.shown,
                    at = e.at,
                    folderId = "$fid",
                    target = ActionTarget.FolderDecide(fid, e.id),
                )
            }

            remind.open(Nudge.Kind.Silence)?.let { silence ->
                val snoozed = told.hidden(silence.about, now.toLocalDateTime())
                out += ActionInput(
                    id = "folder:$fid:silence",
                    kind = ActionKind.FOLDER_SILENCE,
                    title = remind.quiet(),
                    fromKind = "Folder",
                    fromName = state.other.orEmpty(),
                    at = silence.at.toInstant().toEpochMilli(),
                    dueDay = today,
                    folderId = "$fid",
                    folderName = f.shown,
                    primaryButton = FolderRemind.mailButton(remind.ready(silence)),
                    snoozedUntil = snoozed,
                    target = ActionTarget.FolderSilence(fid, silence.about),
                )
            }
        }

        books += closedBooks(allFolders, mailsByFolder, entriesByFolder, zone, today)
        val shelf = BillPaid.Shelf(books)
        for (m in db.dao().ofKind(BillNote.KIND)) {
            val note = BillNote.of(m) ?: continue
            if (note.reminder > 0L) ownedReminders += note.reminder
            if (m.conversationId !in convIds) continue
            if (note.bill.kind != Bill.PAY || covered(shelf, note, drawn)) continue
            val dueStr = note.bill.due ?: continue
            val due = runCatching { LocalDate.parse(dueStr) }.getOrNull() ?: continue
            val payee = note.bill.payee?.ifBlank { null } ?: "Bill"
            val amt = note.bill.amount?.let { runCatching { BillSay.amount(it, note.bill.currency) }.getOrNull() }
            val title = if (amt != null) "Pay $payee, $amt" else "Pay $payee"
            val key = "bill:${m.id}"
            out += ActionInput(
                id = key,
                kind = ActionKind.BILL,
                title = title,
                fromKind = "Bill",
                fromName = payee,
                at = m.createdAt,
                dueDay = due,
                snoozedUntil = LaterStore.get(ctx, key, today, now.toLocalTime()),
                target = ActionTarget.BillPay(m.id),
                health = health(m.conversationId),
            )
        }

        // Your shopping: the delivery day today, the last day to return, late and missing parcels, carrier requests and open deals.
        val shopDao = db.shop()
        val hasMailApp = app.caboose.shop.ShopOrderActions.hasMailApp(ctx)
        fun iso(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime().toString().take(16)
        fun dateOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()
        fun linksOf(mails: List<app.caboose.folders.FolderMail>) = mails.flatMap { m -> Regex("https?://[^\\s<>\"']+").findAll(m.text).map { it.value.trimEnd('.', ',', ';', ')', ']') }.toList() }
        for (page in shopDao.parcelPagesOnce()) {
            val folder = keptFolders[page.folderId] ?: continue
            if (page.parentId != 0L && keptFolders[page.parentId]?.state != Folder.KEPT) continue
            val mails = mailsByFolder[page.folderId].orEmpty()
            val entries = FolderPapers.counted(mails, entriesByFolder[page.folderId].orEmpty()).filter { !it.gone }
            val shop = app.caboose.shop.ShopOrders.shopOf(folder.name)
            val seller = shop.ifBlank { "the seller" }
            val mailById = mails.associateBy { it.id }
            fun fromOf(e: app.caboose.folders.FolderEntry): String {
                val m = mailById[e.sourceId]; val domain = m?.let { app.caboose.mail.Mime.domain(it.sender).lowercase() }.orEmpty()
                val carrierHost = app.caboose.mail.Tracking.carriers.any { c -> c.hosts.any { domain == it || domain.endsWith(".$it") } }
                return if (carrierHost || (page.shop.isNotBlank() && domain.isNotBlank() && domain != page.shop)) "carrier" else "shop"
            }
            val stageEntries = entries.filter { it.kind == "stage" }.sortedBy { it.at }
            val stages = stageEntries.map { e ->
                val amount = Regex("\\d[\\d.,]*\\s*[A-Z]{3}").find(e.quote)?.value.orEmpty()
                app.caboose.shop.OrderStep.Stage(e.value, iso(e.at), fromOf(e), e.quote, amount)
            }
            val tracking = app.caboose.shop.OrderParcel.numbers(entries).lastOrNull()
            val carrier = tracking?.who.orEmpty()
            val receivedAt = if (page.receivedAt > 0) iso(page.receivedAt) else null
            val step = app.caboose.shop.OrderStep.of(stages, receivedAt, shop, carrier)
            val orderNumber = entries.firstOrNull { it.kind == "number" && it.label == "order" }?.value.orEmpty().ifBlank { page.number }
            val senderDomains = (mails.filter { !it.failed }.map { app.caboose.mail.Mime.domain(it.sender).lowercase() } + page.shop.lowercase()).filter { it.isNotBlank() }.distinct()
            val trackingUrl = if (app.caboose.shop.OrderTrack.offered(step.step, page.receivedAt > 0L)) tracking?.let { t -> app.caboose.shop.OrderParcel.url(t, linksOf(mails), senderDomains, orderNumber) }.orEmpty() else ""
            val expected = entries.filter { it.kind == "expect" }.maxByOrNull { it.at }
            if (expected != null && page.receivedAt == 0L && app.caboose.shop.OrderTrack.offered(step.step, false)) {
                val from = app.caboose.shop.ShopText.date(expected.value); val to = app.caboose.shop.ShopText.date(expected.due.ifBlank { expected.value }) ?: from
                if (from != null && !today.isBefore(from) && !today.isAfter(to)) {
                    out += ActionInput(
                        id = "shop:parcel:${folder.id}",
                        kind = ActionKind.PARCEL_TODAY,
                        title = "Parcel from $seller today",
                        fromKind = "Order",
                        fromName = folder.shown,
                        at = expected.at,
                        dueDay = today,
                        snoozedUntil = LaterStore.get(ctx, "shop:parcel:${folder.id}", today, now.toLocalTime()),
                        target = ActionTarget.ParcelToday(folder.id, trackingUrl),
                    )
                }
            }
            val returnsEntry = entries.filter { it.kind == "returns" }.maxByOrNull { it.at }
            val returns = returnsEntry?.let { e ->
                app.caboose.shop.ReturnDay.Returns(e.value.toIntOrNull() ?: 0, if (e.label == "order") "order" else "delivery", e.label == "none")
            }
            val ordered = stageEntries.firstOrNull { it.value == "ordered" }
            val delivered = stageEntries.lastOrNull { it.value == "delivered" }
            val arrived = if (page.receivedAt > 0) dateOf(page.receivedAt) else delivered?.let { dateOf(it.at) }
            val region = java.util.Locale.getDefault().country
            val ret = app.caboose.shop.ReturnDay.of(returns, ordered?.let { dateOf(it.at) } ?: dateOf(folder.createdAt), arrived, region, today.toString(), page.keepingAt > 0, shop)
            if (ret.row) {
                val item = entries.filter { it.kind == "item" }.minByOrNull { it.id }?.words?.ifBlank { null } ?: folder.name.substringAfter(": ", folder.name)
                val returnUrl = linksOf(mails).firstOrNull { link ->
                    val host = runCatching { java.net.URI(link).host }.getOrNull()?.lowercase().orEmpty()
                    (host == page.shop.lowercase() || host.endsWith("." + page.shop.lowercase())) && link.contains("return", true)
                }.orEmpty()
                out += ActionInput(
                    id = "shop:return:${folder.id}",
                    kind = ActionKind.RETURN_DAY,
                    title = "Last day to return: $item, ${app.caboose.shop.ShopText.day(ret.lastDay)}",
                    fromKind = "Order",
                    fromName = folder.shown,
                    at = returnsEntry?.at ?: folder.createdAt,
                    dueDay = LocalDate.parse(ret.lastDay),
                    snoozedUntil = LaterStore.get(ctx, "shop:return:${folder.id}", today, now.toLocalTime()),
                    target = ActionTarget.ReturnDay(folder.id, returnUrl),
                )
            }
            val lateAt = if (page.lateAt > 0L) iso(page.lateAt) else null
            val late = app.caboose.shop.OrderLate.of(shop, expected?.value, expected?.due, stages, receivedAt, lateAt, today.toString())
            if (mailAccounts.isNotEmpty() && late.row) {
                out += ActionInput(
                    id = "shop:late:${folder.id}",
                    kind = ActionKind.ORDER_LATE,
                    title = "Ask $seller about your order",
                    fromKind = "Order",
                    fromName = folder.shown,
                    at = expected?.at ?: folder.createdAt,
                    dueDay = LocalDate.parse(late.dueDay),
                    snoozedUntil = LaterStore.get(ctx, "shop:late:${folder.id}", today, now.toLocalTime()),
                    primaryButton = if (hasMailApp) "" else "Copy the mail",
                    target = ActionTarget.OrderLate(folder.id),
                )
            }
            if (page.missingAt > 0L && page.receivedAt == 0L && page.lateAt == 0L && step.step !in setOf("cancelled", "return_sent", "refunded") && mails.none { !it.own && !it.isPaper && it.at > page.missingAt }) {
                out += ActionInput(
                    id = "shop:missing:${folder.id}",
                    kind = ActionKind.ORDER_MISSING,
                    title = "Tell $seller it did not come",
                    fromKind = "Order",
                    fromName = folder.shown,
                    at = page.missingAt,
                    dueDay = today,
                    primaryButton = if (hasMailApp) "" else "Copy the mail",
                    target = ActionTarget.OrderMissing(folder.id),
                )
            }
            val parcel = tracking?.value.orEmpty()
            val carrierDomains = mails.flatMap { it.hosts.split(' ') }.map { it.lowercase() }.filter { it.isNotBlank() && it != page.shop.lowercase() }.distinct()
            for (e in entries.filter { it.kind == "act" && it.sure }) {
                val m = mailById[e.sourceId] ?: continue
                if (m.failed || parcel.isBlank()) continue
                val order = app.caboose.shop.CarrierOrder(folder.id.toString(), parcel, carrierDomains)
                if (app.caboose.shop.OrderFit.carrier(m.sender, m.text, listOf(order)) != folder.id.toString()) continue
                if (e.value == "pickup" && !ParcelRows.old(ctx, folder.id, parcel, app.caboose.shop.ShopText.date(e.due), e.at, today)) continue
                if (entries.any { d -> d.label == app.caboose.folders.FolderEntry.DONE && d.words == app.caboose.folders.FolderState.did(e.words) && d.at >= e.at }) continue
                val carrierName = tracking?.who?.ifBlank { null } ?: m.senderName.ifBlank { null } ?: "The carrier"
                val dueDate = app.caboose.shop.ShopText.date(e.due)
                val title = when (e.value) {
                    "customs" -> "$carrierName asks for customs"
                    "pickup" -> "Pick up at the parcel shop" + (dueDate?.let { " by ${app.caboose.shop.ShopText.day(it)}" } ?: "")
                    "sign" -> "Sign for it"
                    else -> e.words.ifBlank { "A parcel needs you" }
                }
                out += ActionInput(
                    id = "shop:asks:${folder.id}:${e.id}",
                    kind = ActionKind.CARRIER_ASKS,
                    title = title,
                    fromKind = "Order",
                    fromName = folder.shown,
                    at = e.at,
                    dueDay = dueDate ?: today,
                    snoozedUntil = LaterStore.get(ctx, "shop:asks:${folder.id}:${e.id}", today, now.toLocalTime()),
                    target = ActionTarget.CarrierAsks(folder.id, e.id, trackingUrl),
                )
            }
        }
        out += ParcelRows.of(ctx)
        for ((w, drops) in app.caboose.shop.PriceWatches.told(ctx, shopDao.openDealsOnce().filter { it.laterUntil <= today.toEpochDay() })) {
            if (allFolders.firstOrNull { it.id == w.folderId }?.state != Folder.KEPT) continue
            val (d, told) = app.caboose.shop.WatchRules.biggest(drops) { it.second } ?: continue
            out += ActionInput(
                id = "shop:deal:${w.id}",
                kind = ActionKind.DEAL,
                title = app.caboose.shop.WatchRules.turnTitle(told),
                fromKind = "Watch",
                fromName = w.name,
                at = d.at,
                dueDay = today,
                target = ActionTarget.Deal(w.id, d.id),
            )
        }

        val running = shopDao.priceWatches().filter { it.state == app.caboose.shop.ShopWatch.ON && keptFolders[it.folderId]?.state == Folder.KEPT }
        val pageOf = shopDao.allWatchesOnce().associate { it.id to it.groupId }
        val still = app.caboose.shop.WatchStill.of(running.map { app.caboose.shop.WatchStill.Watch("${it.id}", "", it.name, dateOf(it.createdAt), if (it.stillAt > 0) dateOf(it.stillAt) else "") },
            shopDao.allDeals().map { d -> app.caboose.shop.WatchStill.Deal("${pageOf[d.watchId]}", dateOf(d.at)) }, today.toString())
        running.firstOrNull { still.row && "${it.id}" == still.watchId }?.let { w ->
            out += ActionInput(
                id = "shop:still:${w.id}",
                kind = ActionKind.WATCH_STILL,
                title = still.title,
                fromKind = "Watch",
                fromName = w.name,
                at = w.createdAt,
                target = ActionTarget.WatchStill(w.id),
            )
        }

        if (Prefs.get(ctx).value.shopGifts) {
            for (g in app.caboose.shop.GiftDesk.rows(ctx)) {
                val day = runCatching { LocalDate.parse(g.dueDay) }.getOrNull() ?: continue
                out += ActionInput(
                    id = "shop:gift:${g.eventKey}:${g.day}",
                    kind = ActionKind.GIFT,
                    title = g.label,
                    fromKind = "Gift",
                    fromName = "",
                    at = day.minusDays(14).atStartOfDay(zone).toInstant().toEpochMilli().coerceAtMost(System.currentTimeMillis()),
                    dueDay = day,
                    snoozedUntil = LaterStore.get(ctx, "shop:gift:${g.eventKey}:${g.day}", today, now.toLocalTime()),
                    target = ActionTarget.Gift(g.occasion, g.title, g.day, g.eventKey, g.person),
                )
            }
        }

        for (r in db.reminders().allOnce()) {
            if (r.id in ownedReminders) continue
            val zdt = Instant.ofEpochMilli(r.at).atZone(zone)
            out += ActionInput(
                id = "reminder:${r.id}",
                kind = ActionKind.REMINDER,
                title = r.text,
                fromKind = "Reminder",
                fromName = "",
                at = r.at,
                dueDay = zdt.toLocalDate(),
                dueTime = zdt.toLocalTime().withSecond(0).withNano(0),
                target = ActionTarget.Plain(r.id),
            )
        }

        for (core in mailAccounts) {
            for (r in core.store.value.reminders) {
                val zdt = Instant.ofEpochMilli(r.due).atZone(zone)
                out += ActionInput(
                    id = "mail:${core.id}:${r.id}",
                    kind = ActionKind.MAIL_REMINDER,
                    title = r.label.ifBlank { "No reply from ${r.person.substringBefore('@')}" },
                    fromKind = "Mail",
                    fromName = r.person.ifBlank { core.address.ifBlank { "Mail" } },
                    at = r.due,
                    dueDay = zdt.toLocalDate(),
                    dueTime = zdt.toLocalTime().withSecond(0).withNano(0),
                    target = ActionTarget.Mail(core.id, r.id),
                )
            }
        }

        // A draft the person asked for and did not send waits under Today for a day at most.
        for (draft in app.caboose.messages.ChatKeep.drafts(app.caboose.messages.ChatStore.get(ctx).data(now.toInstant().toEpochMilli()), now.toInstant().toEpochMilli())) {
            val zdt = Instant.ofEpochMilli(draft.at).atZone(zone)
            out += ActionInput(
                id = "draft:${draft.id}",
                kind = ActionKind.REPLY_DRAFT,
                title = "Reply to ${draft.name}",
                fromKind = app.caboose.messages.Say.app(draft.app),
                fromName = "",
                at = draft.at,
                dueDay = today,
                dueTime = zdt.toLocalTime().withSecond(0).withNano(0),
                target = ActionTarget.ReplyDraft(draft.id, draft.chatId.ifBlank { null }),
                health = health(draft.chatId),
            )
        }

        // Standing watches: ACTION, BLOCKED, and FAILED appear once in Your turn (never FYI).
        val watchDao = db.watches()
        val allWatches = watchDao.allWatches()
        val watchSourcesById = watchDao.allSources().groupBy { it.watchId }
        val openWatchActions = watchDao.openActionEvents()
        val watchesById = allWatches.associateBy { it.id }
        for (ev in openWatchActions) {
            val w = watchesById[ev.watchId] ?: continue
            if (w.state in app.caboose.watch.WatchState.terminalStates || w.state == app.caboose.watch.WatchState.PAUSED) continue
            val due = ev.dueDay.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val officialUrl = ev.url.ifBlank { watchSourcesById[w.id].orEmpty().firstOrNull { it.slot == app.caboose.watch.WatchSourceSlot.OFFICIAL }?.url.orEmpty() }
            val healthFolder = keptFolders[w.folderId]?.takeIf { it.kind == Folder.HEALTH }?.shown.orEmpty()
            out += ActionInput(
                id = "watch:action:${ev.id}",
                kind = ActionKind.WATCH_ACTION,
                title = ev.title.ifBlank { w.title },
                fromKind = "Watch",
                fromName = w.title,
                at = ev.checkedAt,
                dueDay = due ?: today,
                primaryButton = if (officialUrl.isNotBlank()) "Open page" else "Open",
                target = ActionTarget.WatchAction(w.id, ev.id, officialUrl),
                health = healthFolder,
            )
        }
        for (w in allWatches) {
            val healthFolder = keptFolders[w.folderId]?.takeIf { it.kind == Folder.HEALTH }?.shown.orEmpty()
            val officialUrl = watchSourcesById[w.id].orEmpty().firstOrNull { it.slot == app.caboose.watch.WatchSourceSlot.OFFICIAL }?.url.orEmpty()
            val hasBlockedSource = watchSourcesById[w.id].orEmpty().any { it.state == app.caboose.watch.WatchSourceState.BLOCKED }
            if (w.state == app.caboose.watch.WatchState.BLOCKED || (w.state == app.caboose.watch.WatchState.NEEDS_YOU && hasBlockedSource)) {
                out += ActionInput(
                    id = "watch:blocked:${w.id}",
                    kind = ActionKind.WATCH_BLOCKED,
                    title = "${w.title}: sign in to check",
                    fromKind = "Watch",
                    fromName = app.caboose.watch.WatchType.label(w.kind),
                    at = w.updatedAt,
                    dueDay = today,
                    primaryButton = if (officialUrl.isNotBlank()) "Open page" else "Open",
                    target = ActionTarget.WatchIssue(w.id, officialUrl),
                    health = healthFolder,
                )
            } else if (w.state == app.caboose.watch.WatchState.FAILED) {
                out += ActionInput(
                    id = "watch:failed:${w.id}",
                    kind = ActionKind.WATCH_FAILED,
                    title = "${w.title}: could not check",
                    fromKind = "Watch",
                    fromName = app.caboose.watch.WatchType.label(w.kind),
                    at = w.updatedAt,
                    dueDay = today,
                    primaryButton = "Check now",
                    target = ActionTarget.WatchIssue(w.id, officialUrl),
                    health = healthFolder,
                )
            }
        }
        // Standing-watch WatchStill check-ins (3m quiet / 6m old): calm "Still watching X?" row in To look at.
        val allWatchEvents = watchDao.allEvents()
        val checkIn = app.caboose.watch.WatchStillRules.evaluate(
            watches = allWatches.map { it.toSummary() },
            events = allWatchEvents.map { it.toSummary() },
            today = today,
            zone = zone,
        )
        if (checkIn != null) {
            val w = watchesById[checkIn.watchId]
            if (w != null) {
                val openCheckInId = allWatchEvents.firstOrNull {
                    it.watchId == w.id && it.kind == app.caboose.watch.WatchEventKind.CHECK_IN && it.doneAt == 0L
                }?.id ?: 0L
                val healthFolder = keptFolders[w.folderId]?.takeIf { it.kind == Folder.HEALTH }?.shown.orEmpty()
                out += ActionInput(
                    id = "watch:checkin:${w.id}",
                    kind = ActionKind.WATCH_CHECK_IN,
                    title = checkIn.title,
                    fromKind = "Watch",
                    fromName = app.caboose.watch.WatchType.label(w.kind),
                    at = w.createdAt,
                    note = app.caboose.watch.WatchStillRules.explanation(checkIn.why),
                    target = ActionTarget.WatchCheckIn(w.id, openCheckInId),
                    health = healthFolder,
                )
            }
        }

        return ActionRules.paged(out, pages).map { i -> if (i.health.isNotEmpty()) i else keptFolders[i.folderId.toLongOrNull()]?.takeIf { it.kind == Folder.HEALTH }?.let { i.copy(health = it.shown) } ?: i }
    }

    /** Whether anything of no folder can ring one of the next mornings. It wakes the phone once a day at most, so it need not be exact. */
    suspend fun mayRing(ctx: Context, today: LocalDate): Boolean {
        val db = AppDb.get(ctx); val from = today.minusDays(1)
        return db.dao().ofKind(LetterNote.KIND).any { m -> LetterNote.of(m)?.takeIf { it.doneOn == null }?.letter?.items?.any { i -> i.open && i.day?.let { it >= from } == true } == true } ||
            db.dao().ofKind(BillNote.KIND).any { m -> BillNote.of(m)?.takeIf { it.paidOn == null }?.bill?.due?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { it >= from } == true } ||
            db.shop().parcelPagesOnce().isNotEmpty() || Prefs.get(ctx).value.shopGifts && app.caboose.shop.GiftDesk.rows(ctx).isNotEmpty()
    }

    /** What the morning notice is made of: everything that is close or late, whether it rings or can wait. */
    suspend fun morningCandidates(
        ctx: Context,
        db: AppDb = AppDb.get(ctx),
        now: ZonedDateTime = ZonedDateTime.now(),
        mailAccounts: List<MailCore> = MailHub.accounts(ctx).all,
        /** With what a folder has said already, for a notice that is shown again. */
        restored: Boolean = false,
    ): List<MorningCandidate> {
        val today = now.toLocalDate()
        val zone = now.zone
        val out = ArrayList<MorningCandidate>()
        val locks = app.caboose.data.AppLock.applies(ctx)
        val clock = now.toLocalTime(); val early = clock < MorningNotice.MORNING
        /** A thing of no folder's own notices. Later moves it in [LaterStore], and then it rings when it comes back. */
        fun thing(id: String, label: String, place: String, day: LocalDate?, rings: Boolean, again: LocalDate? = day, link: String = "", health: String = "", ownTime: Boolean = false, /** It never rings, also not when it comes back. */ calm: Boolean = false) {
            val back = LaterStore.back(ctx, id, today, clock); val evening = back == MorningNotice.EVENING
            out += MorningCandidate(if (evening) id + MorningNotice.AT_EVENING else id, label, place, day, rings = !early && !calm && (rings || back != null), ownTime = ownTime, snoozedUntil = LaterStore.get(ctx, id, today, clock),
                again = if (back != null) today else again, evening = evening, health = health, link = link)
        }
        fun folderLink(id: Long, at: String = "") = Links.of(Place.Folder(id, at))
        /** The name of the health folder that the chat of a card is on, or that it is kept in, while the lock is on. */
        suspend fun health(chat: String?, kept: Folder? = null): String = if (!locks) "" else (app.caboose.folders.HealthChats.healthFolder(ctx, chat) ?: kept?.takeIf { it.kind == Folder.HEALTH })?.shown.orEmpty()
        val convIds = db.dao().allConversations().map { it.id }.toSet()
        val keptFolders = db.folders().keptOnce().associateBy { it.id }
        val mailsByFolder = db.folders().allMails().groupBy { it.folderId }
        val entriesByFolder = db.folders().allEntries().groupBy { it.folderId }
        val away = keptFolders.values.filter { it.kind == Folder.TRIP }.mapNotNull { PackDesk.away(it, FolderState(mailsByFolder[it.id].orEmpty(), entriesByFolder[it.id].orEmpty(), zone), today) }

        val books = ArrayList<BillPaid.Book>(); val drawn = HashSet<Long>()
        /** The steps with a day that a folder speaks for: folder, day and words. */
        val steps = HashSet<Triple<Long, LocalDate, String>>()
        for ((fid, f) in keptFolders) {
            val told = FolderTold.of(f)
            if (told.off) continue
            val state = FolderState(mailsByFolder[fid].orEmpty(), entriesByFolder[fid].orEmpty(), zone, cancels = told.cancels, owed = told.owed)
            val hides = if (f.kind == Folder.HEALTH && locks) f.shown else ""
            val cards = LetterKeep.told(ctx, fid)
            val trips = if (f.kind == Folder.HEALTH && state.patient.isEmpty()) away else emptyList()
            val r = FolderRemind(state, told, f.seenAt, now, cards, trips = trips)
            for (n in r.all) if (n.kind == Nudge.Kind.Turn) n.entry?.let { e -> drawn += e.id; r.ends(n)?.let { steps += Triple(fid, it, e.words) } }
            for (n in if (restored) r.all.filter { it.rings && it.due(now) } else r.due + r.waiting) if (n.kind == Nudge.Kind.Turn || n.kind == Nudge.Kind.Silence || n.kind == Nudge.Kind.Medicine) {
                out += MorningCandidate(
                    id = "folder:$fid:${n.key}",
                    label = r.words(n),
                    place = MailText.header(f.shown),
                    day = r.ends(n),
                    rings = n.rings,
                    evening = n.evening,
                    own = true,
                    health = hides,
                    // Two promised days that passed are one wait for one person.
                    thing = if (n.kind == Nudge.Kind.Silence) "folder:$fid:silence" else "",
                    link = folderLink(fid, FolderSpot.of(n)),
                )
            }
        }

        for ((fid, f) in keptFolders) {
            val told = FolderTold.of(f)
            if (told.off && f.kind != Folder.BILLS) continue
            val state = FolderState(mailsByFolder[fid].orEmpty(), entriesByFolder[fid].orEmpty(), zone)
            val cases = BillCases.of(state, zone, today)
            if (f.kind == Folder.BILLS) books += BillPaid.book(fid, true, state, entriesByFolder[fid].orEmpty(), cases)
            if (told.off) continue
            for (sub in BillSubs.of(cases, today)) {
                val row = BillSubs.cancelRow(sub, today, told.kept.toSet()) ?: continue
                thing("folder:$fid:${row.id}", MorningWords.cancel(row.title, row.cancelBy, today), MailText.header(f.shown), row.cancelBy, rings = row.cancelBy == today, link = folderLink(fid, FolderSpot.bill(sub.id)), health = if (f.kind == Folder.HEALTH && locks) f.shown else "")
            }
        }

        val shopMorning = db.shop()
        fun dateOfMorning(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()
        for (page in shopMorning.parcelPagesOnce()) {
            val folder = keptFolders[page.folderId] ?: continue
            if (page.parentId != 0L && keptFolders[page.parentId]?.state != Folder.KEPT) continue
            val mails = mailsByFolder[page.folderId].orEmpty()
            val entries = FolderPapers.counted(mails, entriesByFolder[page.folderId].orEmpty()).filter { !it.gone }
            val shop = app.caboose.shop.ShopOrders.shopOf(folder.name)
            val seller = shop.ifBlank { "the seller" }
            val stageEntries = entries.filter { it.kind == "stage" }.sortedBy { it.at }
            val returnsEntry = entries.filter { it.kind == "returns" }.maxByOrNull { it.at }
            val returns = returnsEntry?.let { app.caboose.shop.ReturnDay.Returns(it.value.toIntOrNull() ?: 0, if (it.label == "order") "order" else "delivery", it.label == "none") }
            val ordered = stageEntries.firstOrNull { it.value == "ordered" } ?: stageEntries.minByOrNull { it.at }
            val delivered = stageEntries.lastOrNull { it.value == "delivered" }
            val arrived = if (page.receivedAt > 0) dateOfMorning(page.receivedAt) else delivered?.let { dateOfMorning(it.at) }
            val region = java.util.Locale.getDefault().country
            val ret = app.caboose.shop.ReturnDay.of(returns, ordered?.let { dateOfMorning(it.at) } ?: dateOfMorning(folder.createdAt), arrived, region, today.toString(), page.keepingAt > 0, shop)
            if (ret.row) {
                val item = entries.filter { it.kind == "item" }.minByOrNull { it.id }?.words?.ifBlank { null } ?: folder.name.substringAfter(": ", folder.name)
                val lastDay = LocalDate.parse(ret.lastDay)
                thing("shop:return:${folder.id}", MorningWords.returns(item, lastDay, today), shop, lastDay, rings = lastDay == today, link = folderLink(folder.id))
            }
            val expected = entries.filter { it.kind == "expect" }.maxByOrNull { it.at }
            val stages = stageEntries.map { e ->
                app.caboose.shop.OrderStep.Stage(e.value, Instant.ofEpochMilli(e.at).atZone(zone).toLocalDateTime().toString().take(16), "shop", e.quote)
            }
            val receivedAt = if (page.receivedAt > 0L) dateOfMorning(page.receivedAt) else null
            val lateAt = if (page.lateAt > 0L) dateOfMorning(page.lateAt) else null
            val late = app.caboose.shop.OrderLate.of(shop, expected?.value, expected?.due, stages, receivedAt, lateAt, today.toString())
            if (mailAccounts.isNotEmpty() && late.row) {
                thing("shop:late:${folder.id}", "Ask $seller about your order", folder.shown, null, rings = false, calm = true)
            }
            if (page.missingAt > 0L && page.receivedAt == 0L && page.lateAt == 0L && stageEntries.none { it.value in setOf("cancelled", "return_sent", "refunded") } && mails.none { !it.own && !it.isPaper && it.at > page.missingAt }) {
                thing("shop:missing:${folder.id}", "Tell $seller it did not come", folder.shown, null, rings = false, calm = true)
            }
            val tracking = app.caboose.shop.OrderParcel.numbers(entries).lastOrNull()
            val parcel = tracking?.value.orEmpty()
            val carrierDomains = mails.flatMap { it.hosts.split(' ') }.map { it.lowercase() }.filter { it.isNotBlank() && it != page.shop.lowercase() }.distinct()
            for (e in entries.filter { it.kind == "act" && it.sure }) {
                val m = mails.firstOrNull { it.id == e.sourceId } ?: continue
                if (m.failed || parcel.isBlank()) continue
                val order = app.caboose.shop.CarrierOrder(folder.id.toString(), parcel, carrierDomains)
                if (app.caboose.shop.OrderFit.carrier(m.sender, m.text, listOf(order)) != folder.id.toString()) continue
                if (e.value == "pickup" && !ParcelRows.old(ctx, folder.id, parcel, app.caboose.shop.ShopText.date(e.due), e.at, today)) continue
                if (entries.any { d -> d.label == app.caboose.folders.FolderEntry.DONE && d.words == app.caboose.folders.FolderState.did(e.words) && d.at >= e.at }) continue
                val carrierName = tracking?.who?.ifBlank { null } ?: m.senderName.ifBlank { null } ?: "The carrier"
                val dueDate = app.caboose.shop.ShopText.date(e.due)
                val pickup = e.value == "pickup"
                val title = when (e.value) {
                    "customs" -> "$carrierName asks for customs"
                    "pickup" -> if (dueDate == null) "Pick up at the parcel shop" else MorningWords.step("Pick up at the parcel shop", dueDate, today)
                    "sign" -> "Sign for it"
                    else -> e.words.ifBlank { "A parcel needs you" }
                }
                thing("shop:asks:${folder.id}:${e.id}", title, folder.shown.substringAfter(": "), dueDate, rings = !pickup || dueDate == null || dueDate == today, link = folderLink(folder.id))
            }
        }

        if (Prefs.get(ctx).value.shopGifts) {
            for (g in app.caboose.shop.GiftDesk.rows(ctx)) {
                val day = runCatching { LocalDate.parse(g.dueDay) }.getOrNull() ?: continue
                val from = day.minusDays(3)
                thing("shop:gift:${g.eventKey}:${g.day}", g.label, "", day, rings = today >= from, again = from)
            }
        }

        val live = db.reminders().allOnce().associateBy { it.id }
        /** The person set a notice of its own for it that comes today. */
        fun ownToday(id: Long) = live[id]?.let { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == today } == true
        for (m in db.dao().ofKind(LetterNote.KIND)) {
            val note = LetterNote.of(m) ?: continue
            if (note.doneOn != null) continue
            val inKept = note.kept && note.folder in keptFolders
            if (m.conversationId !in convIds && !inKept) continue
            note.letter.items.forEachIndexed { idx, item ->
                // An appointment has notices of its own.
                if (!item.open || !item.sure || item.kind == LetterItem.APPOINTMENT) return@forEachIndexed
                val day = item.day ?: return@forEachIndexed
                if (day > today.plusDays(1) || inKept && Triple(note.folder, day, item.words) in steps) return@forEachIndexed
                if (note.reminders.any { idx in it.items && ownToday(it.id) }) return@forEachIndexed
                thing("letter:${m.id}:$idx", MorningWords.step(item.words, day, today), note.letter.sender, day, rings = day >= today, again = today, health = health(m.conversationId, if (inKept) keptFolders[note.folder] else null),
                    ownTime = FolderCheck.time(item.value) != null, link = if (inKept) folderLink(note.folder) else Links.of(Place.Chat(m.conversationId)))
            }
        }

        books += closedBooks(db.folders().allOnce(), mailsByFolder, entriesByFolder, zone, today)
        val shelf = BillPaid.Shelf(books)
        for (m in db.dao().ofKind(BillNote.KIND)) {
            val note = BillNote.of(m) ?: continue
            if (m.conversationId !in convIds || note.bill.kind != Bill.PAY || covered(shelf, note, drawn)) continue
            val due = note.bill.due?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
            if (due > today.plusDays(3) || ownToday(note.reminder)) continue
            val medical = note.medical == true || shelf.of(note).bill?.medical == true
            thing("bill:${m.id}", note.words(today, medical), "", due,
                rings = due == today || due == today.minusDays(1), again = today, link = Links.of(Place.Chat(m.conversationId)), health = health(m.conversationId))
        }

        // A plain reminder has a time and a notice of its own, and so has one about a mail, whose row waits here.
        for (core in mailAccounts) for (r in core.store.value.reminders) if (!Instant.ofEpochMilli(r.due).atZone(zone).toLocalDate().isAfter(today))
            out += MorningCandidate("mail:${core.id}:${r.id}", r.label, rings = false)

        // Standing watches: urgent unnotified events share morningKey with WatchNotifier so the same event never rings twice.
        val watchDaoMorning = db.watches()
        val watchesMorning = watchDaoMorning.allWatches().associateBy { it.id }
        for (ev in watchDaoMorning.unnotifiedEvents()) {
            val w = watchesMorning[ev.watchId] ?: continue
            if (ev.doneAt > 0L) continue
            if (w.notifyPolicy == app.caboose.watch.WatchNotifyPolicy.QUIET) continue
            if (w.state == app.caboose.watch.WatchState.DRAFT || w.state in app.caboose.watch.WatchState.terminalStates || w.state == app.caboose.watch.WatchState.PAUSED || w.state == app.caboose.watch.WatchState.SNOOZED) continue
            if (ev.kind == app.caboose.watch.WatchEventKind.CHECK_IN) {
                if (w.notifyPolicy != app.caboose.watch.WatchNotifyPolicy.ESSENTIAL) continue
                val hides = if (locks && keptFolders[w.folderId]?.kind == Folder.HEALTH) keptFolders[w.folderId]?.shown.orEmpty() else ""
                val key = ev.morningKey.ifBlank { app.caboose.watch.WatchNoticePolicy.morningKey(w.id, ev.dedupKey.ifBlank { "${ev.id}" }) }
                out += MorningCandidate(
                    id = key,
                    label = ev.title,
                    place = app.caboose.watch.WatchType.label(w.kind),
                    day = today,
                    rings = !early,
                    health = hides,
                    link = Links.of(Place.Watch(w.id)),
                )
                continue
            }
            if (ev.kind != app.caboose.watch.WatchEventKind.ACTION && ev.kind != app.caboose.watch.WatchEventKind.BLOCKED && ev.kind != app.caboose.watch.WatchEventKind.FAILED) continue
            val hides = if (locks && keptFolders[w.folderId]?.kind == Folder.HEALTH) keptFolders[w.folderId]?.shown.orEmpty() else ""
            val key = ev.morningKey.ifBlank { app.caboose.watch.WatchNoticePolicy.morningKey(w.id, ev.dedupKey.ifBlank { "${ev.id}" }) }
            val due = ev.dueDay.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            out += MorningCandidate(
                id = key,
                label = "${w.title}: ${ev.title}",
                place = app.caboose.watch.WatchType.label(w.kind),
                day = due ?: today,
                rings = !early,
                health = hides,
                link = Links.of(Place.Watch(w.id)),
            )
        }

        return out
    }

    /** The bills of a closed Your bills, which have no rows of their own and still say whether the bill of a card was paid. */
    private fun closedBooks(all: List<Folder>, mails: Map<Long, List<FolderMail>>, entries: Map<Long, List<FolderEntry>>, zone: ZoneId, today: LocalDate): List<BillPaid.Book> =
        all.filter { it.kind == Folder.BILLS && it.state == Folder.CLOSED }.map { f -> val e = entries[f.id].orEmpty(); val state = FolderState(mails[f.id].orEmpty(), e, zone); BillPaid.book(f.id, false, state, e, BillCases.of(state, zone, today)) }

    /** A card has no row when there is nothing to pay on it, or when its bill has one of the [drawn] steps of Your bills as its row. */
    private fun covered(shelf: BillPaid.Shelf, n: BillNote, drawn: Set<Long>): Boolean = shelf.of(n).let { a ->
        a.closed(n.paidOn) ||
            a.bill?.papers.orEmpty().any { it.step in drawn } ||
            a.bill?.info?.let { it.unstatedShare || it.shareCurrencyMismatch || it.isInsurerPaysAll || it.isRefundCase } == true ||
            a.bill?.insurerReminder != null
    }

    /** Keep it ends a cancel row for that term, with Undo. */
    suspend fun keepCancel(ctx: Context, row: ActionRow): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val t = row.input.target as? ActionTarget.SubscriptionCancel ?: return@withContext null
        val key = "cancel:${t.entryId}:${t.cancelBy}"
        val care = FolderCare(FolderDesk.work(ctx))
        var prev = emptyList<String>()
        care.tell(t.folderId) { prev = it.kept; it.copy(kept = (it.kept + key).distinct()) }
        FolderWatch.refresh(ctx); bump()
        suspend { FolderCare(FolderDesk.work(ctx)).tell(t.folderId) { it.copy(kept = prev) }; FolderWatch.refresh(ctx); bump() }
    }

    private fun birthKey(entry: Long, day: String) = "birth:$entry:$day"

    /** Marks [row] done on its original store and returns an Undo callback, or null when nothing changed. */
    suspend fun done(ctx: Context, row: ActionRow, db: AppDb = AppDb.get(ctx)): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val own: (suspend () -> Unit)? = when (val t = row.input.target) {
            is ActionTarget.FolderStep -> {
                val work = FolderDesk.work(ctx)
                if (t.people) {
                    val was = PeopleWork(work).tick(t.folderId, t.entryId, true) ?: return@withContext null
                    bump()
                    return@withContext suspend { PeopleWork(FolderDesk.work(ctx)).undo(t.folderId, was); bump() }
                }
                val entryId = FolderCare(work).done(t.folderId, t.entryId) ?: return@withContext null
                FolderWatch.refresh(ctx)
                suspend { FolderDesk.work(ctx).untell(t.folderId, listOf(entryId)); FolderWatch.refresh(ctx) }
            }
            is ActionTarget.Birthday -> {
                val care = FolderCare(FolderDesk.work(ctx)); val key = birthKey(t.entryId, t.day)
                care.tell(t.folderId) { it.move(key, LocalDate.parse(t.day).plusDays(1)) }
                suspend { FolderCare(FolderDesk.work(ctx)).tell(t.folderId) { it.copy(moved = it.moved - key) } }
            }
            is ActionTarget.FolderReply -> {
                val work = FolderDesk.work(ctx)
                val entryId = FolderCare(work).done(t.folderId, t.entryId) ?: return@withContext null
                FolderWatch.refresh(ctx)
                suspend { FolderDesk.work(ctx).untell(t.folderId, listOf(entryId)); FolderWatch.refresh(ctx) }
            }
            is ActionTarget.Medicine -> {
                val work = FolderDesk.work(ctx)
                val old = if (t.stage == "collect") work.medicineCollected(t.folderId, t.entryId) else work.medicineOrdered(t.folderId, t.entryId)
                if (old == null) return@withContext null
                FolderWatch.refresh(ctx)
                suspend { FolderDesk.work(ctx).restoreEntry(t.folderId, old); FolderWatch.refresh(ctx) }
            }
            is ActionTarget.FolderSilence -> {
                val was = FolderCare(FolderDesk.work(ctx)).notNeeded(t.folderId) ?: return@withContext null
                FolderWatch.refresh(ctx)
                suspend { FolderCare(FolderDesk.work(ctx)).neededAgain(t.folderId, was); FolderWatch.refresh(ctx) }
            }
            is ActionTarget.LetterStep -> letterDone(ctx, db, t, today) ?: return@withContext null
            is ActionTarget.BillPay -> {
                val m = db.dao().message(t.messageId) ?: return@withContext null
                val old = BillNote.of(m) ?: return@withContext null
                BillTold.paid(ctx, db, m, old, today)
            }
            is ActionTarget.Plain -> {
                val old = db.reminders().one(t.reminderId) ?: return@withContext null
                Reminders.finish(ctx, t.reminderId)
                suspend { Reminders.add(ctx, old.copy(id = 0, shownAt = 0)); Unit }
            }
            is ActionTarget.Mail -> {
                val core = MailHub.accounts(ctx).get(t.accountId) ?: return@withContext null
                val old = core.store.value.reminders.firstOrNull { it.id == t.reminderId } ?: return@withContext null
                core.store.update { it.copy(reminders = it.reminders.filter { r -> r.id != t.reminderId }) }
                Shade.cancel(ctx, Pile.Mail, MailNotif.reminderId(t.accountId, t.reminderId))
                suspend {
                    core.store.update { p -> if (p.reminders.any { it.id == old.id }) p else p.copy(reminders = p.reminders + old) }
                    bump()
                }
            }
            is ActionTarget.ParcelToday -> {
                // Clearing the row only ends it, past the last expected day. Received comes only from I have it.
                val key = "shop:parcel:${t.orderId}"
                val dao = FolderDesk.dao(ctx)
                val expected = FolderPapers.counted(dao.mailsOnce(t.orderId), dao.entriesOnce(t.orderId)).filter { it.kind == "expect" && !it.gone }.maxByOrNull { it.at }
                val last = app.caboose.shop.ShopText.date(expected?.due?.ifBlank { null } ?: expected?.value) ?: today
                val prev = LaterStore.get(ctx, key, today)
                LaterStore.set(ctx, key, maxOf(last, today).plusDays(1))
                suspend { LaterStore.set(ctx, key, prev); bump() }
            }
            is ActionTarget.ReturnDay -> {
                val old = app.caboose.shop.ShopDesk.dao(ctx).page(t.orderId)?.keepingAt ?: return@withContext null
                app.caboose.shop.ShopDesk.dao(ctx).setKeepingAt(t.orderId, System.currentTimeMillis())
                suspend { app.caboose.shop.ShopDesk.dao(ctx).setKeepingAt(t.orderId, old); bump() }
            }
            is ActionTarget.Pickup -> app.caboose.parcel.ParcelDesk.say(ctx, t.parcelId, app.caboose.parcel.Parcel.PICKED)
            is ActionTarget.CarrierAsks -> {
                val work = FolderDesk.work(ctx)
                val e = work.dao.entriesOnce(t.orderId).firstOrNull { it.id == t.entryId } ?: return@withContext null
                val now = System.currentTimeMillis()
                val done = FolderEntry(folderId = t.orderId, kind = "event", label = FolderEntry.DONE, words = FolderState.did(e.words), quote = "Done", source = FolderEntry.SAID, sourceId = -now, at = now, fix = FolderEntry.MINE, fixedAt = now)
                val id = work.dao.insertEntries(listOf(done)).single()
                work.settled(t.orderId)
                suspend { work.dao.dropEntries(listOf(id)); work.settled(t.orderId); bump() }
            }
            is ActionTarget.WatchAction -> app.caboose.watch.WatchDesk.markEventDoneAndRecalc(ctx, t.eventId) ?: return@withContext null
            else -> null
        }
        val twin = if (own == null) null else row.input.twin?.let { letterDone(ctx, db, it, today) }
        val undo = if (own == null || twin == null) own else suspend { own(); twin() }
        if (undo != null) {
            bump()
            runCatching { WidgetSync.render(ctx) }
        }
        undo
    }

    /** Marks a gift step done or skipped for this year, with Undo. */
    suspend fun skipGift(ctx: Context, row: ActionRow): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val t = row.input.target as? ActionTarget.Gift ?: return@withContext null
        val target = app.caboose.shop.GiftTarget(t.occasion, t.title, t.day, t.eventKey, t.person)
        val id = app.caboose.shop.GiftDesk.skip(ctx, target) ?: return@withContext null
        bump()
        suspend { app.caboose.shop.GiftDesk.dao(ctx).deleteGift(id); bump() }
    }

    /** Stops a gift occasion for good, with Undo. */
    suspend fun stopGift(ctx: Context, row: ActionRow): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val t = row.input.target as? ActionTarget.Gift ?: return@withContext null
        val id = app.caboose.shop.GiftDesk.stop(ctx, app.caboose.shop.GiftTarget(t.occasion, t.title, t.day, t.eventKey, t.person)) ?: return@withContext null
        bump()
        suspend { app.caboose.shop.GiftDesk.remindAgain(ctx, id); bump() }
    }

    /** Marks a parcel or order received, clearing did not come, with Undo. */
    suspend fun markOrderReceived(ctx: Context, row: ActionRow): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val orderId = when (val t = row.input.target) {
            is ActionTarget.ParcelToday -> t.orderId
            is ActionTarget.OrderLate -> t.orderId
            is ActionTarget.OrderMissing -> t.orderId
            else -> return@withContext null
        }
        val undo = app.caboose.shop.ShopDesk.markReceived(ctx, orderId) ?: return@withContext null
        bump()
        runCatching { WidgetSync.render(ctx) }
        suspend {
            undo()
            bump()
            runCatching { WidgetSync.render(ctx) }
        }
    }

    /** The step [t] is done on the card of its letter. Gives the way back, or null when nothing changed. */
    private suspend fun letterDone(ctx: Context, db: AppDb, t: ActionTarget.LetterStep, today: LocalDate): (suspend () -> Unit)? {
        val (old, _) = LetterKeep.change(ctx, db, t.messageId) { it.did(listOf(t.itemIndex), today) } ?: return null
        return {
            LetterKeep.change(ctx, db, t.messageId) { cur ->
                val items = cur.letter.items.mapIndexed { idx, item ->
                    if (idx == t.itemIndex) item.copy(doneOn = old.letter.items.getOrNull(idx)?.doneOn) else item
                }
                cur.copy(letter = cur.letter.copy(items = items), doneOn = old.doneOn)
            }
            Unit
        }
    }

    /** Moves [row] on its original store and returns an Undo callback: what ends today to the evening, all else to tomorrow morning. */
    suspend fun later(ctx: Context, row: ActionRow, db: AppDb = AppDb.get(ctx)): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val now = LocalDateTime.now(); val today = now.toLocalDate()
        val tomorrow = today.plusDays(1)
        val tomorrowMs = tomorrow.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val undo: (suspend () -> Unit)? = when (val t = row.input.target) {
            is ActionTarget.FolderStep, is ActionTarget.FolderReply -> {
                val fid = if (t is ActionTarget.FolderStep) t.folderId else (t as ActionTarget.FolderReply).folderId
                val eid = if (t is ActionTarget.FolderStep) t.entryId else (t as ActionTarget.FolderReply).entryId
                val care = FolderCare(FolderDesk.work(ctx))
                val about = if (row.input.dueDay != null) "turn:$eid:${row.input.dueDay}" else "step:$eid"
                var prev = emptyMap<String, String>()
                care.tell(fid) { prev = it.moved; it.later(about, row.input.dueDay, now) }
                FolderWatch.refresh(ctx)
                suspend { FolderCare(FolderDesk.work(ctx)).tell(fid) { it.copy(moved = prev) }; FolderWatch.refresh(ctx) }
            }
            is ActionTarget.Medicine -> {
                val care = FolderCare(FolderDesk.work(ctx))
                val about = "row:folder:${t.folderId}:med:${t.entryId}:${t.stage}"
                var prev = emptyMap<String, String>()
                care.tell(t.folderId) { prev = it.moved; it.later(about, row.input.dueDay, now) }
                FolderWatch.refresh(ctx)
                suspend { FolderCare(FolderDesk.work(ctx)).tell(t.folderId) { it.copy(moved = prev) }; FolderWatch.refresh(ctx) }
            }
            is ActionTarget.FolderSilence -> {
                val care = FolderCare(FolderDesk.work(ctx))
                var prev = emptyMap<String, String>()
                care.tell(t.folderId) { prev = it.moved; it.move(t.about, tomorrow) }
                FolderWatch.refresh(ctx)
                suspend { FolderCare(FolderDesk.work(ctx)).tell(t.folderId) { it.copy(moved = prev) }; FolderWatch.refresh(ctx) }
            }
            is ActionTarget.LetterStep, is ActionTarget.BillPay, is ActionTarget.OrderLate -> {
                val prev = LaterStore.raw(ctx, row.id)
                LaterStore.set(ctx, row.id, MorningNotice.later(row.input.dueDay.takeIf { t !is ActionTarget.OrderLate }, now))
                FolderWatch.refresh(ctx)
                suspend { LaterStore.put(ctx, row.id, prev); FolderWatch.refresh(ctx) }
            }
            is ActionTarget.Plain -> {
                val old = db.reminders().one(t.reminderId) ?: return@withContext null
                db.reminders().move(t.reminderId, tomorrowMs)
                Reminders.restore(ctx, again = false)
                suspend { db.reminders().move(t.reminderId, old.at); Reminders.restore(ctx, again = false) }
            }
            is ActionTarget.Mail -> {
                val core = MailHub.accounts(ctx).get(t.accountId) ?: return@withContext null
                val old = core.store.value.reminders.firstOrNull { it.id == t.reminderId } ?: return@withContext null
                core.store.update { p -> p.copy(reminders = p.reminders.map { if (it.id == t.reminderId) it.copy(due = tomorrowMs) else it }) }
                Shade.cancel(ctx, Pile.Mail, MailNotif.reminderId(t.accountId, t.reminderId))
                suspend {
                    core.store.update { p -> p.copy(reminders = p.reminders.map { if (it.id == t.reminderId) old else it }) }
                    bump()
                }
            }
            is ActionTarget.Deal -> {
                val dao = app.caboose.shop.ShopDesk.dao(ctx)
                val was = dao.openDealsOnce().filter { dao.watch(it.watchId)?.groupId == t.watchId }.map { it.id to it.laterUntil }.ifEmpty { return@withContext null }
                was.forEach { dao.setDealLater(it.first, tomorrow.toEpochDay()) }
                suspend { was.forEach { dao.setDealLater(it.first, it.second) }; bump() }
            }
            else -> null
        }
        if (undo != null) {
            bump()
            runCatching { WidgetSync.render(ctx) }
        }
        undo
    }

    /** Takes a requested draft off Your turn. */
    fun dismissDraft(ctx: Context, row: ActionRow) {
        val t = row.input.target as? ActionTarget.ReplyDraft ?: return
        app.caboose.messages.ChatStore.get(ctx).update { d, at -> app.caboose.messages.ChatKeep.removeDraft(d, t.draftId, at) }
        bump()
    }

    /** The person wrote in [chat], so a run there that asked them something waits no longer. One that missed an OK still does. */
    suspend fun runAnswered(db: AppDb, chat: String) = settle(db, chat, RunHistory.ASKS)
    /** The person opened [chat], so a run there that needed a look has had it. */
    suspend fun runLooked(db: AppDb, chat: String) = settle(db, chat, RunHistory.UNSURE)

    private suspend fun settle(db: AppDb, chat: String, was: String) {
        val latest = db.runs().latestPerAutomationOnce().firstOrNull { it.status == was && it.conversationId == chat }
        if (db.runs().answered(chat, was) == 0) return
        latest?.let { db.runs().setAutomationStatus(it.automationId, "ok") }
        bump()
    }

    /** The chat to answer the question of a run in. A deleted one is made again with the question in it, as for a reply on its notice. The run waits until the person writes there. */
    suspend fun runToAnswer(db: AppDb, automationId: Long): String? {
        val r = db.runs().latestPerAutomationOnce().firstOrNull { it.automationId == automationId && it.status == RunHistory.ASKS } ?: return null
        val id = RunHistory.chatId(automationId, r.at)
        if (db.dao().conversation(id) != null) return id
        return RunReply.chat(db, RunReply.About(automationId, r.at, db.dao().automation(automationId)?.name.orEmpty(), r.text), "", System.currentTimeMillis())
    }

    suspend fun clearRunOpen(db: AppDb, automationId: Long) {
        val runs = db.runs().latestPerAutomationOnce().filter { it.automationId == automationId && it.needsYou }
        runs.forEach { db.runs().setStatus(it.id, "ok") }
        db.runs().setAutomationStatus(automationId, "ok")
        bump()
    }
}
