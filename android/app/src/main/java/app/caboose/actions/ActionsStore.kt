package app.caboose.actions

import android.content.Context
import androidx.room.InvalidationTracker
import app.caboose.agent.Gates
import app.caboose.bills.BankApps
import app.caboose.bills.Bill
import app.caboose.bills.BillMemory
import app.caboose.bills.BillNote
import app.caboose.bills.BillSay
import app.caboose.data.AppDb
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderRemind
import app.caboose.folders.FolderState
import app.caboose.folders.FolderTold
import app.caboose.folders.FolderWatch
import app.caboose.folders.HealthOrders
import app.caboose.folders.Nudge
import app.caboose.letters.LetterKeep
import app.caboose.letters.LetterNote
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
        ) { _, gates, _, _ -> gates }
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
            )
        }

        val autos = db.dao().automationsOnce().associateBy { it.id }
        val latestRuns = db.runs().latestPerAutomationOnce()
        for (r in latestRuns) {
            if (r.status != "open") continue
            if (r.conversationId != null && r.conversationId in openGateChats) continue
            val a = autos[r.automationId] ?: continue
            val zdt = Instant.ofEpochMilli(r.at).atZone(zone)
            out += ActionInput(
                id = "run:${r.id}",
                kind = ActionKind.RUN,
                title = "${a.name} stopped for your OK",
                fromKind = "Run",
                fromName = a.name,
                at = r.at,
                dueDay = zdt.toLocalDate(),
                dueTime = zdt.toLocalTime().withSecond(0).withNano(0),
                target = ActionTarget.RunStop(a.id, r.conversationId),
            )
        }

        val convIds = db.dao().allConversations().map { it.id }.toSet()
        val allFolders = db.folders().allOnce()
        val keptFolders = allFolders.filter { it.state == Folder.KEPT }.associateBy { it.id }
        val ownedReminders = HashSet<Long>()

        for (m in db.dao().ofKind(LetterNote.KIND)) {
            val note = LetterNote.of(m) ?: continue
            note.reminders.forEach { ownedReminders += it.id }
            if (note.doneOn != null) continue
            val inKeptFolder = note.kept && note.folder in keptFolders
            val chatLive = m.conversationId in convIds
            if (!chatLive && !inKeptFolder) continue
            val folderName = if (inKeptFolder) keptFolders[note.folder]?.name.orEmpty() else ""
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
                )
            }
        }

        for (m in db.dao().ofKind(BillNote.KIND)) {
            val note = BillNote.of(m) ?: continue
            if (note.reminder > 0L) ownedReminders += note.reminder
            if (m.conversationId !in convIds) continue
            if (note.bill.kind != Bill.PAY || note.paidOn != null) continue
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
            )
        }

        val mailsByFolder = db.folders().allMails().groupBy { it.folderId }
        val entriesByFolder = db.folders().allEntries().groupBy { it.folderId }
        val region = java.util.Locale.getDefault().country
        fun rowKey(fid: Long, entry: Long, stage: String) = "row:folder:$fid:med:$entry:$stage"
        for ((fid, f) in keptFolders) {
            val state = FolderState(mailsByFolder[fid].orEmpty(), entriesByFolder[fid].orEmpty(), zone)
            val told = FolderTold.of(f)
            val remind = FolderRemind(state, told, f.seenAt, now)

            val next = state.next
            val nextEntry = next?.entry
            if (next != null && next.yours && nextEntry != null && nextEntry.sure && nextEntry.doubt != FolderEntry.NEW) {
                val about = if (next.by != null) "turn:${nextEntry.id}:${next.by}" else "step:${nextEntry.id}"
                val snoozed = told.moved[about]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                out += ActionInput(
                    id = "folder:$fid:step:${nextEntry.id}",
                    kind = ActionKind.FOLDER_STEP,
                    title = next.words,
                    fromKind = "Folder",
                    fromName = f.name,
                    at = nextEntry.at,
                    dueDay = next.by,
                    folderId = "$fid",
                    snoozedUntil = snoozed,
                    target = ActionTarget.FolderStep(fid, nextEntry.id),
                )
            }

            if (f.kind == Folder.HEALTH) {
                for (e in state.health.filter { it.kind == "medicine" && it.sure }) {
                    val info = HealthOrders.parseInfo(e)
                    val order = HealthOrders.order(e.value, info, region)
                    val turn = order.turn ?: continue
                    val stage = if (info.stage == "collect") "collect" else "order"
                    val key = rowKey(fid, e.id, stage)
                    val snoozed = told.moved[key]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    out += ActionInput(
                        id = "folder:$fid:med:${e.id}:$stage",
                        kind = ActionKind.FOLDER_STEP,
                        title = turn.title,
                        fromKind = "Folder",
                        fromName = f.name,
                        at = e.at,
                        dueDay = turn.due,
                        folderId = "$fid",
                        folderName = f.name,
                        note = turn.line.orEmpty(),
                        primaryButton = "Done",
                        snoozedUntil = snoozed,
                        target = ActionTarget.Medicine(fid, e.id, stage),
                    )
                }
            }

            for (e in state.asks) {
                val mine = state.against(e)
                val title = if (mine != null) {
                    "Theirs says ${e.value.ifBlank { e.words }}, you wrote ${mine.value.ifBlank { mine.words }}"
                } else {
                    "A mail says ${e.words} again"
                }
                out += ActionInput(
                    id = "folder:$fid:ask:${e.id}",
                    kind = ActionKind.FOLDER_DECIDE,
                    title = title,
                    fromKind = "Folder",
                    fromName = f.name,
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
                    fromName = f.name,
                    at = silence.at.toInstant().toEpochMilli(),
                    dueDay = today,
                    snoozedUntil = snoozed,
                    target = ActionTarget.FolderSilence(fid, silence.about),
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
            )
        }

        return out
    }

    /** Morning candidates for [today], used to fold morning notices into one. */
    suspend fun morningCandidates(
        ctx: Context,
        db: AppDb = AppDb.get(ctx),
        now: ZonedDateTime = ZonedDateTime.now(),
        mailAccounts: List<MailCore> = MailHub.accounts(ctx).all,
    ): List<MorningCandidate> {
        val today = now.toLocalDate()
        val zone = now.zone
        val out = ArrayList<MorningCandidate>()
        val convIds = db.dao().allConversations().map { it.id }.toSet()
        val keptFolders = db.folders().keptOnce().associateBy { it.id }
        val mailsByFolder = db.folders().allMails().groupBy { it.folderId }
        val entriesByFolder = db.folders().allEntries().groupBy { it.folderId }

        for ((fid, f) in keptFolders) {
            val told = FolderTold.of(f)
            if (told.off) continue
            val state = FolderState(mailsByFolder[fid].orEmpty(), entriesByFolder[fid].orEmpty(), zone)
            val cards = LetterKeep.told(ctx, fid)
            val r = FolderRemind(state, told, f.seenAt, now, cards)
            for (n in r.due) {
                if (n.kind == Nudge.Kind.Turn || n.kind == Nudge.Kind.Silence || n.kind == Nudge.Kind.Medicine) {
                    val snoozed = told.moved[n.about]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    val by = when (n.kind) {
                        Nudge.Kind.Medicine -> n.entry?.let { HealthOrders.order(it.value, HealthOrders.parseInfo(it), java.util.Locale.getDefault().country).orderBy }
                        else -> n.entry?.let { FolderCheck.date(it.due) }
                    }
                    out += MorningCandidate(
                        id = "folder:$fid:${n.key}",
                        label = r.words(n).trimEnd('.'),
                        at = n.at.toLocalDateTime(),
                        overdue = by != null && by < today,
                        ownTime = false,
                        done = false,
                        snoozedUntil = snoozed,
                    )
                }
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
                    label = item.words.ifBlank { note.letter.sender.ifBlank { "Letter" } },
                    at = day.atTime(time ?: java.time.LocalTime.of(9, 0)),
                    overdue = day < today,
                    ownTime = time != null,
                    done = false,
                    snoozedUntil = LaterStore.get(ctx, key, today),
                )
            }
        }

        for (m in db.dao().ofKind(BillNote.KIND)) {
            val note = BillNote.of(m) ?: continue
            if (note.reminder > 0L) ownedReminders += note.reminder
            if (m.conversationId !in convIds || note.bill.kind != Bill.PAY || note.paidOn != null) continue
            val due = note.bill.due?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
            if (due > today) continue
            val key = "bill:${m.id}"
            out += MorningCandidate(
                id = key,
                label = note.bill.payee?.ifBlank { null } ?: "Bill",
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
                    label = r.label.ifBlank { "Reply to ${r.person.substringBefore('@')}" },
                    at = zdt.toLocalDateTime(),
                    overdue = zdt.toLocalDate() < today,
                    ownTime = false,
                    done = false,
                )
            }
        }

        return out
    }

    /** Marks [row] done on its original store and returns an Undo callback, or null when nothing changed. */
    suspend fun done(ctx: Context, row: ActionRow, db: AppDb = AppDb.get(ctx)): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val undo: (suspend () -> Unit)? = when (val t = row.input.target) {
            is ActionTarget.FolderStep -> {
                val work = FolderDesk.work(ctx)
                val entryId = FolderCare(work).done(t.folderId) ?: return@withContext null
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
            is ActionTarget.LetterStep -> {
                val res = LetterKeep.change(ctx, db, t.messageId) { it.did(listOf(t.itemIndex), today) } ?: return@withContext null
                val (old, _) = res
                suspend {
                    LetterKeep.change(ctx, db, t.messageId) { cur ->
                        val items = cur.letter.items.mapIndexed { idx, item ->
                            if (idx == t.itemIndex) item.copy(doneOn = old.letter.items.getOrNull(idx)?.doneOn) else item
                        }
                        cur.copy(letter = cur.letter.copy(items = items), doneOn = old.doneOn)
                    }
                    Unit
                }
            }
            is ActionTarget.BillPay -> {
                val m = db.dao().message(t.messageId) ?: return@withContext null
                val old = BillNote.of(m) ?: return@withContext null
                BillMemory.note(db.bills(), old.bill, today, System.currentTimeMillis(), m.conversationId)
                BankApps.unsave(ctx, old.saved)
                if (old.reminder > 0L) Reminders.done(ctx, old.reminder)
                val next = old.copy(paidOn = "$today", saved = "", notYet = false, remindOn = null, reminder = 0)
                db.dao().update(next.on(m))
                suspend {
                    val cur = db.dao().message(t.messageId)
                    if (cur != null) db.dao().update(old.copy(reminder = 0, remindOn = null).on(cur))
                }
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
            else -> null
        }
        if (undo != null) {
            bump()
            runCatching { WidgetSync.render(ctx) }
        }
        undo
    }

    /** Moves [row] to tomorrow morning on its original store and returns an Undo callback. */
    suspend fun later(ctx: Context, row: ActionRow, db: AppDb = AppDb.get(ctx)): (suspend () -> Unit)? = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val tomorrowMs = tomorrow.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val undo: (suspend () -> Unit)? = when (val t = row.input.target) {
            is ActionTarget.FolderStep -> {
                val care = FolderCare(FolderDesk.work(ctx))
                val about = if (row.input.dueDay != null) "turn:${t.entryId}:${row.input.dueDay}" else "step:${t.entryId}"
                var prev = emptyMap<String, String>()
                care.tell(t.folderId) { prev = it.moved; it.move(about, tomorrow) }
                FolderWatch.refresh(ctx)
                suspend { FolderCare(FolderDesk.work(ctx)).tell(t.folderId) { it.copy(moved = prev) }; FolderWatch.refresh(ctx) }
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
            is ActionTarget.LetterStep, is ActionTarget.BillPay -> {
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
        val now = System.currentTimeMillis()
        app.caboose.messages.ChatStore.get(ctx).update({ app.caboose.messages.ChatKeep.removeDraft(it, t.draftId, now) }, now)
        bump()
    }

    suspend fun clearRunOpen(db: AppDb, automationId: Long) {
        val runs = db.runs().latestPerAutomationOnce().filter { it.automationId == automationId && it.status == "open" }
        runs.forEach { db.runs().setStatus(it.id, "ok") }
        db.runs().setAutomationStatus(automationId, "ok")
        bump()
    }
}
