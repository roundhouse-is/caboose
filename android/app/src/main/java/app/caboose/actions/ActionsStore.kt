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
import app.caboose.folders.FolderTold
import app.caboose.folders.FolderWatch
import app.caboose.folders.HealthOrders
import app.caboose.folders.Leg
import app.caboose.folders.MissingTime
import app.caboose.folders.PackDesk
import app.caboose.folders.Nudge
import app.caboose.folders.People
import app.caboose.folders.PeopleWork
import app.caboose.letters.LetterKeep
import app.caboose.letters.LetterNote
import app.caboose.letters.LetterRun
import app.caboose.letters.LetterSteps
import app.caboose.mail.MailCore
import app.caboose.mail.MailHub
import app.caboose.mail.MailNotif
import app.caboose.mail.Reminder
import app.caboose.remind.PlainReminder
import app.caboose.remind.Reminders
import app.caboose.surfaces.Pile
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
import java.time.ZoneId
import java.time.ZonedDateTime

/** Lightweight snooze dates for letter steps and bills until tomorrow morning. No item words are kept. */
object LaterStore {
    private const val FILE = "action_later"
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun get(ctx: Context, key: String, today: LocalDate): LocalDate? {
        val raw = sp(ctx).getString(key, null) ?: return null
        val d = runCatching { LocalDate.parse(raw) }.getOrNull()
        if (d == null || d <= today) {
            sp(ctx).edit().remove(key).apply()
            return null
        }
        return d
    }

    fun set(ctx: Context, key: String, until: LocalDate?) {
        sp(ctx).edit().apply { if (until == null) remove(key) else putString(key, until.toString()) }.apply()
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
    private val bumps = MutableStateFlow(0L)
    fun bump() { bumps.value = bumps.value + 1 }

    @OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun flow(ctx: Context): Flow<ActionBoard> {
        val app = ctx.applicationContext
        val db = AppDb.get(app)
        val dbPing = callbackFlow {
            trySend(Unit)
            val obs = object : InvalidationTracker.Observer(
                arrayOf("folders", "folder_mails", "folder_entries", "reminders", "messages", "conversations", "automations", "automation_runs"),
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
                    snoozedUntil = LaterStore.get(ctx, key, today),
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
                        primaryButton = "Done", snoozedUntil = told.moved[key]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, target = ActionTarget.Birthday(fid, b.entry, "${b.day}"))
                }
                for (p in book.people) for (e in p.open(p.next + p.owe)) {
                    // Without a day it waits on the page of the person.
                    val by = FolderCheck.date(e.due) ?: continue
                    out += ActionInput(id = "folder:$fid:step:${e.id}", kind = ActionKind.FOLDER_STEP, title = e.words, fromKind = "Folder", fromName = p.name, at = e.at, dueDay = by, folderId = "$fid",
                        primaryButton = "Done", snoozedUntil = told.moved["turn:${e.id}:$by"]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, target = ActionTarget.FolderStep(fid, e.id, people = true))
                }
                continue
            }
            val trips = if (f.kind == Folder.HEALTH && state.patient.isEmpty()) away else emptyList()
            val remind = FolderRemind(state, told, f.seenAt, now, trips = trips)

            for (entry in state.openSteps) {
                drawn += entry.id
                val by = FolderCheck.date(entry.due)
                val about = if (by != null) "turn:${entry.id}:$by" else "step:${entry.id}"
                val snoozed = told.moved[about]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                val reply = FolderReply.canReply(state, entry)
                out += ActionInput(
                    id = "folder:$fid:${if (reply) "reply" else "step"}:${entry.id}",
                    kind = if (reply) ActionKind.FOLDER_REPLY else ActionKind.FOLDER_STEP,
                    title = entry.words,
                    fromKind = "Folder",
                    fromName = f.shown,
                    at = entry.at,
                    dueDay = by,
                    folderId = "$fid",
                    primaryButton = if (reply) "" else CoverPart.button(entry),
                    snoozedUntil = snoozed,
                    target = if (reply) ActionTarget.FolderReply(fid, entry.id) else ActionTarget.FolderStep(fid, entry.id),
                )
                state.mail(entry)?.takeIf { it.isPaper }?.let { p -> pages[out.last().id] = { ActionPage(entry.quote, p.text) } }
            }

            val cases = BillCases.of(state, zone, today)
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
                    val snoozed = told.moved[key]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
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
                        primaryButton = "Done",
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
                val snoozed = told.moved[silence.about]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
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
                snoozedUntil = LaterStore.get(ctx, key, today),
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
                        snoozedUntil = LaterStore.get(ctx, "shop:parcel:${folder.id}", today),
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
                    snoozedUntil = LaterStore.get(ctx, "shop:late:${folder.id}", today),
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

        return ActionRules.paged(out, pages).map { i -> if (i.health.isNotEmpty()) i else keptFolders[i.folderId.toLongOrNull()]?.takeIf { it.kind == Folder.HEALTH }?.let { i.copy(health = it.shown) } ?: i }
    }

    /** Morning candidates for [today], used to fold morning notices into one. [looked]: the folders whose mailbox was asked just now. */
    suspend fun morningCandidates(
        ctx: Context,
        db: AppDb = AppDb.get(ctx),
        now: ZonedDateTime = ZonedDateTime.now(),
        mailAccounts: List<MailCore> = MailHub.accounts(ctx).all,
        looked: Set<Long> = emptySet(),
    ): List<MorningCandidate> {
        val today = now.toLocalDate()
        val zone = now.zone
        val out = ArrayList<MorningCandidate>()
        val locks = app.caboose.data.AppLock.applies(ctx)
        /** The name of the health folder that the chat of a card is on, or that it is kept in, while the lock is on. */
        suspend fun health(chat: String?, kept: Folder? = null): String = if (!locks) "" else (app.caboose.folders.HealthChats.healthFolder(ctx, chat) ?: kept?.takeIf { it.kind == Folder.HEALTH })?.shown.orEmpty()
        val convIds = db.dao().allConversations().map { it.id }.toSet()
        val keptFolders = db.folders().keptOnce().associateBy { it.id }
        val mailsByFolder = db.folders().allMails().groupBy { it.folderId }
        val entriesByFolder = db.folders().allEntries().groupBy { it.folderId }
        val away = keptFolders.values.filter { it.kind == Folder.TRIP }.mapNotNull { PackDesk.away(it, FolderState(mailsByFolder[it.id].orEmpty(), entriesByFolder[it.id].orEmpty(), zone), today) }

        val books = ArrayList<BillPaid.Book>(); val drawn = HashSet<Long>()
        for ((fid, f) in keptFolders) {
            val told = FolderTold.of(f)
            if (told.off) continue
            val state = FolderState(mailsByFolder[fid].orEmpty(), entriesByFolder[fid].orEmpty(), zone)
            val hides = if (f.kind == Folder.HEALTH && locks) f.shown else ""
            val cards = LetterKeep.told(ctx, fid)
            val trips = if (f.kind == Folder.HEALTH && state.patient.isEmpty()) away else emptyList()
            val r = FolderRemind(state, told, f.seenAt, now, cards, trips = trips)
            for (n in r.due) {
                if (n.kind == Nudge.Kind.Turn || n.kind == Nudge.Kind.Silence || n.kind == Nudge.Kind.Medicine) {
                    val snoozed = told.moved[n.about]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    // The words of a step say themselves that its day is over.
                    val by = when (n.kind) {
                        Nudge.Kind.Medicine -> n.entry?.let { HealthOrders.order(it.value, HealthOrders.parseInfo(it), java.util.Locale.getDefault().country, HealthOrders.closed(state.health), trips = trips).orderBy }
                        else -> null
                    }
                    n.entry?.let { drawn += it.id }
                    out += MorningCandidate(
                        id = "folder:$fid:${n.key}",
                        health = hides,
                        label = r.alone(n, f.shown, fid in looked),
                        at = n.at.toLocalDateTime(),
                        overdue = by != null && by < today,
                        ownTime = false,
                        done = false,
                        snoozedUntil = snoozed,
                        rank = r.rank(n),
                        // Two promised days that passed are one wait for one person.
                        thing = if (n.kind == Nudge.Kind.Silence) "folder:$fid:silence" else "",
                    )
                }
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
                if (row.dueDay <= today) out += MorningCandidate(
                    id = "folder:$fid:${row.id}",
                    health = if (f.kind == Folder.HEALTH && locks) f.shown else "",
                    label = row.title,
                    at = row.dueDay.atTime(9, 0),
                    overdue = false,
                    ownTime = false,
                    done = false,
                )
            }
        }

        // The last day to return and open deals join the morning notice when they are due.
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
                val id = "shop:return:${folder.id}"
                val lastDay = LocalDate.parse(ret.lastDay)
                out += MorningCandidate(
                    id = id,
                    label = "Last day to return: $item, ${app.caboose.shop.ShopText.day(ret.lastDay)}",
                    at = lastDay.atTime(9, 0),
                    overdue = lastDay < today,
                    ownTime = false,
                    done = false,
                    snoozedUntil = LaterStore.get(ctx, id, today),
                    again = lastDay,
                )
            }
            val expected = entries.filter { it.kind == "expect" }.maxByOrNull { it.at }
            val stages = stageEntries.map { e ->
                app.caboose.shop.OrderStep.Stage(e.value, Instant.ofEpochMilli(e.at).atZone(zone).toLocalDateTime().toString().take(16), "shop", e.quote)
            }
            val receivedAt = if (page.receivedAt > 0L) dateOfMorning(page.receivedAt) else null
            val lateAt = if (page.lateAt > 0L) dateOfMorning(page.lateAt) else null
            val late = app.caboose.shop.OrderLate.of(shop, expected?.value, expected?.due, stages, receivedAt, lateAt, today.toString())
            if (mailAccounts.isNotEmpty() && late.row) {
                val id = "shop:late:${folder.id}"
                out += MorningCandidate(
                    id = id,
                    label = MorningWords.order("Ask $seller about your order", folder.shown),
                    at = Instant.ofEpochMilli(expected?.at ?: folder.createdAt).atZone(zone).toLocalDateTime(),
                    overdue = false,
                    ownTime = false,
                    done = false,
                    snoozedUntil = LaterStore.get(ctx, id, today),
                    rank = MorningRank.ASK,
                )
            }
            if (page.missingAt > 0L && page.receivedAt == 0L && page.lateAt == 0L && stageEntries.none { it.value in setOf("cancelled", "return_sent", "refunded") } && mails.none { !it.own && !it.isPaper && it.at > page.missingAt }) {
                val id = "shop:missing:${folder.id}"
                out += MorningCandidate(
                    id = id,
                    label = MorningWords.order("Tell $seller it did not come", folder.shown),
                    at = Instant.ofEpochMilli(page.missingAt).atZone(zone).toLocalDateTime(),
                    overdue = false,
                    ownTime = false,
                    done = false,
                    snoozedUntil = LaterStore.get(ctx, id, today),
                    rank = MorningRank.ASK,
                )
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
                val title = when (e.value) {
                    "customs" -> "$carrierName asks for customs"
                    "pickup" -> "Pick up at the parcel shop" + (dueDate?.let { " by ${app.caboose.shop.ShopText.day(it)}" } ?: "")
                    "sign" -> "Sign for it"
                    else -> e.words.ifBlank { "A parcel needs you" }
                }
                val id = "shop:asks:${folder.id}:${e.id}"
                val due = dueDate ?: today
                out += MorningCandidate(
                    id = id,
                    label = MorningWords.order(title, folder.shown),
                    at = Instant.ofEpochMilli(e.at).atZone(zone).toLocalDateTime(),
                    overdue = due < today,
                    ownTime = false,
                    done = false,
                    snoozedUntil = LaterStore.get(ctx, id, today),
                )
            }
        }
        for ((w, drops) in app.caboose.shop.PriceWatches.told(ctx, shopMorning.openDealsOnce())) {
            if (keptFolders[w.folderId]?.state != Folder.KEPT) continue
            val (d, told) = app.caboose.shop.WatchRules.biggest(drops) { it.second } ?: continue
            out += MorningCandidate(
                id = "shop:deal:${w.id}",
                label = app.caboose.shop.WatchRules.turnTitle(told),
                at = Instant.ofEpochMilli(d.at).atZone(zone).toLocalDateTime(),
                overdue = false,
                ownTime = false,
                done = false,
                snoozedUntil = if (d.laterUntil > today.toEpochDay()) LocalDate.ofEpochDay(d.laterUntil) else null,
                rank = MorningRank.OFFER,
            )
        }

        if (Prefs.get(ctx).value.shopGifts && now.hour >= 9) {
            for (g in app.caboose.shop.GiftDesk.rows(ctx)) {
                val day = runCatching { LocalDate.parse(g.dueDay) }.getOrNull() ?: continue
                out += MorningCandidate(
                    id = "shop:gift:${g.eventKey}:${g.day}",
                    label = g.label,
                    at = day.atTime(9, 0),
                    overdue = false,
                    ownTime = false,
                    done = false,
                    again = day.minusDays(3),
                    alone = "Open Your turn to see what to do.",
                    aloneLocked = ActionRules.lockedWords(ActionKind.GIFT),
                    rank = MorningRank.OFFER,
                )
            }
        }

        val ownedReminders = HashSet<Long>()
        for (m in db.dao().ofKind(LetterNote.KIND)) {
            val note = LetterNote.of(m) ?: continue
            note.reminders.forEach { ownedReminders += it.id }
            if (note.doneOn != null) continue
            val inKept = note.kept && note.folder in keptFolders
            if (m.conversationId !in convIds && !inKept) continue
            note.letter.items.forEachIndexed { idx, item ->
                if (!item.open || !item.sure) return@forEachIndexed
                val day = item.day ?: return@forEachIndexed
                if (day > today) return@forEachIndexed
                val time = FolderCheck.time(item.value)
                val key = "letter:${m.id}:$idx"
                out += MorningCandidate(
                    id = key,
                    label = MorningWords.letter(item.words, note.letter.sender),
                    health = health(m.conversationId, if (inKept) keptFolders[note.folder] else null),
                    at = day.atTime(time ?: java.time.LocalTime.of(9, 0)),
                    overdue = day < today,
                    ownTime = time != null,
                    done = false,
                    snoozedUntil = LaterStore.get(ctx, key, today),
                )
            }
        }

        books += closedBooks(db.folders().allOnce(), mailsByFolder, entriesByFolder, zone, today)
        val shelf = BillPaid.Shelf(books)
        for (m in db.dao().ofKind(BillNote.KIND)) {
            val note = BillNote.of(m) ?: continue
            if (note.reminder > 0L) ownedReminders += note.reminder
            if (m.conversationId !in convIds || note.bill.kind != Bill.PAY || covered(shelf, note, drawn)) continue
            val due = note.bill.due?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
            if (due > today) continue
            val key = "bill:${m.id}"
            out += MorningCandidate(
                id = key,
                label = MorningWords.bill(note.bill.payee),
                health = health(m.conversationId),
                at = due.atTime(9, 0),
                overdue = due < today,
                ownTime = false,
                done = false,
                snoozedUntil = LaterStore.get(ctx, key, today),
            )
        }

        for (r in db.reminders().allOnce()) {
            if (r.id in ownedReminders) continue
            val zdt = Instant.ofEpochMilli(r.at).atZone(zone)
            if (zdt.toLocalDate() > today) continue
            out += MorningCandidate(
                id = "reminder:${r.id}",
                label = r.text,
                at = zdt.toLocalDateTime(),
                overdue = zdt.toLocalDate() < today,
                ownTime = true,
                done = false,
            )
        }

        for (core in mailAccounts) {
            for (r in core.store.value.reminders) {
                val zdt = Instant.ofEpochMilli(r.due).atZone(zone)
                if (zdt.toLocalDate() > today) continue
                out += MorningCandidate(
                    id = "mail:${core.id}:${r.id}",
                    label = r.label.ifBlank { "No reply from ${r.person.substringBefore('@')} yet" },
                    at = zdt.toLocalDateTime(),
                    overdue = false,
                    ownTime = false,
                    done = false,
                    rank = MorningRank.ASK,
                )
            }
        }

        return out
    }

    /** The bills of a closed Your bills, which have no rows of their own and still say whether the bill of a card was paid. */
    private fun closedBooks(all: List<Folder>, mails: Map<Long, List<FolderMail>>, entries: Map<Long, List<FolderEntry>>, zone: ZoneId, today: LocalDate): List<BillPaid.Book> =
        all.filter { it.kind == Folder.BILLS && it.state == Folder.CLOSED }.map { f -> val e = entries[f.id].orEmpty(); val state = FolderState(mails[f.id].orEmpty(), e, zone); BillPaid.book(f.id, false, state, e, BillCases.of(state, zone, today)) }

    /** A card has no row when there is nothing to pay on it, or when its bill has one of the [drawn] steps of Your bills as its row. */
    private fun covered(shelf: BillPaid.Shelf, n: BillNote, drawn: Set<Long>): Boolean = shelf.of(n).let { a -> a.closed(n.paidOn) || a.bill?.papers.orEmpty().any { it.step in drawn } }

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
                val work = FolderDesk.work(ctx)
                var prev = emptyMap<String, String>()
                val care = FolderCare(work)
                care.tell(t.folderId) { prev = it.moved; it.move(t.about, today.plusDays(3650)) }
                FolderWatch.refresh(ctx)
                suspend { FolderCare(FolderDesk.work(ctx)).tell(t.folderId) { it.copy(moved = prev) }; FolderWatch.refresh(ctx) }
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

    /** Moves [row] to tomorrow morning on its original store and returns an Undo callback. */
    suspend fun later(ctx: Context, row: ActionRow, db: AppDb = AppDb.get(ctx)): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val tomorrowMs = tomorrow.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val undo: (suspend () -> Unit)? = when (val t = row.input.target) {
            is ActionTarget.FolderStep, is ActionTarget.FolderReply -> {
                val fid = if (t is ActionTarget.FolderStep) t.folderId else (t as ActionTarget.FolderReply).folderId
                val eid = if (t is ActionTarget.FolderStep) t.entryId else (t as ActionTarget.FolderReply).entryId
                val care = FolderCare(FolderDesk.work(ctx))
                val about = if (row.input.dueDay != null) "turn:$eid:${row.input.dueDay}" else "step:$eid"
                var prev = emptyMap<String, String>()
                care.tell(fid) { prev = it.moved; it.move(about, tomorrow) }
                FolderWatch.refresh(ctx)
                suspend { FolderCare(FolderDesk.work(ctx)).tell(fid) { it.copy(moved = prev) }; FolderWatch.refresh(ctx) }
            }
            is ActionTarget.Medicine -> {
                val care = FolderCare(FolderDesk.work(ctx))
                val about = "row:folder:${t.folderId}:med:${t.entryId}:${t.stage}"
                var prev = emptyMap<String, String>()
                care.tell(t.folderId) { prev = it.moved; it.move(about, tomorrow) }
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
                val prev = LaterStore.get(ctx, row.id, today)
                LaterStore.set(ctx, row.id, tomorrow)
                suspend { LaterStore.set(ctx, row.id, prev) }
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
