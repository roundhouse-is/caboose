package app.caboose.folders

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import app.caboose.R
import app.caboose.actions.MorningAlarm
import app.caboose.actions.MorningNotice
import app.caboose.agent.Catalog
import app.caboose.agent.ContextEngine
import app.caboose.bills.BillNote
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.letters.LetterNote
import app.caboose.mail.*
import app.caboose.remind.Reminders
import app.caboose.surfaces.ActionReceiver
import app.caboose.surfaces.Links
import app.caboose.surfaces.NoticeText
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Place
import app.caboose.surfaces.Shade
import app.caboose.ui.GatewayLink
import app.caboose.ui.Link
import app.caboose.work.Notif
import app.caboose.work.Reach
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.ZonedDateTime

/** The state of one mailbox, see [MailBackend.mark], and since when it has been so. */
@Serializable
data class Mark(val value: String, val since: Long) {
    companion object {
        /** [old] after a look that got the marks [got] at the time [now]. One that the server cannot give counts as new each time. */
        fun next(old: Map<String, Mark>, got: Map<String, String>, now: Long): Map<String, Mark> = old + got.mapValues { (k, v) -> old[k]?.takeIf { v.isNotEmpty() && it.value == v && it.since <= now } ?: Mark(v, now) }
        /** True when one of the mailboxes [got] has changed since a folder was [checkedAt]. Only then its mails have to be searched. */
        fun stale(marks: Map<String, Mark>, got: Set<String>, checkedAt: Long, now: Long): Boolean = checkedAt > now || got.any { (marks[it]?.since ?: Long.MAX_VALUE) > checkedAt }
    }
}

/**
 * Open folders while nobody looks at them. The mail job does the work, also for a phone that only has a folder to look after, so there is one
 * poller. An alarm only starts that work on time. See docs/architecture/folders.md.
 */
object FolderWatch {
    const val ACTION_DUE = "app.caboose.FOLDER_DUE"
    const val ACTION_DONE = "app.caboose.FOLDER_DONE"
    const val ACTION_MEDICINE = "app.caboose.FOLDER_MEDICINE"
    const val ACTION_LATER = "app.caboose.FOLDER_LATER"
    const val ACTION_CLOSE = "app.caboose.FOLDER_CLOSE"
    const val ACTION_GONE = "app.caboose.FOLDER_GONE"
    const val EXTRA_ID = "folder"
    private const val TAG = "folder"
    private const val WORK = "folder-due"
    private const val HOUR_MS = 3_600_000L

    private val turn = Mutex()
    private fun kv(ctx: Context) = ctx.getSharedPreferences("folder_watch", Context.MODE_PRIVATE)
    private fun care(ctx: Context) = FolderCare(FolderDesk.work(ctx))

    /** True while a folder is open, as far as was last seen. */
    fun wanted(ctx: Context) = kv(ctx).getBoolean("open", false)
    /** Whether Android was asked for the notices of folders. It is asked once. */
    fun asked(ctx: Context) = kv(ctx).getBoolean("asked", false)
    fun nowAsked(ctx: Context) = kv(ctx).edit().putBoolean("asked", true).apply()

    /** Keeps the job, the alarm and the notices in line with the folders for as long as the app runs. The first time is right after its start. */
    @OptIn(FlowPreview::class)
    fun watch(ctx: Context) { val app = ctx.applicationContext; ContextEngine.scope.launch { FolderDesk.dao(app).shelf().distinctUntilChanged().debounce(500).collect { runCatching { refresh(app) } } }
        // A letter or a bill can be all that the person keeps, with no folder that changes.
        val cards = AppDb.get(app).dao()
        ContextEngine.scope.launch { merge(cards.ofKindFlow(LetterNote.KIND).distinctUntilChanged(), cards.ofKindFlow(BillNote.KIND).distinctUntilChanged()).debounce(500).collect { runCatching { arm(app, FolderDesk.dao(app).keptOnce()) } } }
        // The server answers again: what it kept from being read goes on.
        ContextEngine.scope.launch { GatewayLink.chat().map { it.link }.distinctUntilChanged().filter { it == Link.Ok }.collect { wake(app, back = true) } }
    }

    private const val GAP_MS = 60_000L
    @Volatile private var again: OnceIn? = null

    /** [goOn] at most once a minute, however often the network, the server or a mailbox changes. */
    fun wake(ctx: Context, back: Boolean = false) {
        val app = ctx.applicationContext
        val once = again ?: synchronized(this) { again ?: OnceIn(GAP_MS, android.os.SystemClock::elapsedRealtime) { b -> runCatching { goOn(app, b) } }.also { again = it } }
        ContextEngine.scope.launch { once.ask(back) }
    }

    /**
     * Takes up the looks that stopped: when the app is opened, when the network or the server is back, and after a sign-in. The usual round does
     * the same in the background, and the two never run at once. A sign-in that is still wanted is not tried. What stops one folder for a
     * reason of the server or of a mailbox is noted for the others that wait for the same, and they are not tried.
     */
    suspend fun goOn(ctx: Context, /** The server was away and answers again. */ back: Boolean = false) = turn.withLock {
        FolderDesk.noteSignedOut(ctx)
        val dao = FolderDesk.dao(ctx); val now = System.currentTimeMillis(); val out = FolderDesk.signedOut(ctx)
        val due = dao.keptOnce().filter { f -> FolderTold.of(f).stop?.let { takenUp(ctx, f, it, now, back, out) } == true }.sortedBy { FolderTold.of(it).stop?.last }.map { it.id }.toMutableList()
        if (due.isEmpty()) return@withLock
        Catalog.load(Prefs.get(ctx).value)
        suspend fun why(id: Long) = dao.one(id)?.let { FolderTold.of(it).stop }
        while (due.isNotEmpty()) {
            val id = due.removeAt(0)
            if (why(id) == null) continue
            FolderDesk.look(ctx, id, now = true).join()
            val left = why(id) ?: continue
            if (left.why == LookStop.OFFLINE) break
            if (!left.ofServer && left.why != LookStop.MAIL) continue
            val same = due.filter { id -> why(id)?.let { it.why == left.why && it.meets(left.boxes) } == true }
            FolderDesk.alsoStopped(ctx, same, left.why)
            if (left.ofServer) break
            due.removeAll(same)
        }
    }

    private suspend fun takenUp(ctx: Context, f: Folder, s: LookStop, now: Long, back: Boolean, out: List<FolderBox>): Boolean = when {
        app.caboose.shop.ShopLook.skipWatch(ctx, f.id) || !s.ofServer && FolderDesk.wantedBy(f, out).isNotEmpty() -> false
        s.why == LookStop.SIGN_IN || s.why == LookStop.OFFLINE || back && s.ofServer -> true
        // A mail server that asked to be left alone for a while is.
        s.ofMail && MailHub.accounts(ctx).ready().any { !Sync.due(it.store.value.nextAt, now) } -> false
        else -> now - s.last !in 0 until GAP_MS
    }

    suspend fun refresh(ctx: Context) {
        FolderDesk.noteSignedOut(ctx)
        FolderDesk.work(ctx).recheckBills()
        FolderDesk.work(ctx).trips(FolderDesk.dao(ctx).keptOnce())
        care(ctx).closeAfterTrips(FolderDesk.dao(ctx).keptOnce())
        BillPaid.join(ctx); BillPaid.carry(ctx); app.caboose.remind.Reminders.hush(ctx)
        val open = FolderDesk.dao(ctx).keptOnce()
        if (wanted(ctx) != open.isNotEmpty()) kv(ctx).edit().putBoolean("open", open.isNotEmpty()).commit()
        MailHub.job(ctx)
        val speak = open.filter { !FolderTold.of(it).off }.map { it.id.toInt() }
        out(ctx).filter { it !in speak }.forEach { hide(ctx, it.toLong()) }
        arm(ctx, open)
        AheadWatch.run(ctx)
        retry(ctx)
        app.caboose.agent.InsightDesk(ctx).look()
    }

    /** One alarm for the next thing that any folder, letter, bill, order or gift has to say. It needs no exact time. */
    private suspend fun arm(ctx: Context, open: List<Folder>) {
        val am = ctx.getSystemService(AlarmManager::class.java); val due = act(ctx, ACTION_DUE, 0)
        val at = if (Reminders.canShow(ctx)) listOfNotNull(
            care(ctx).let { c -> open.mapNotNull { c.next(it.id) }.minOrNull() },
            MorningAlarm.next(ctx),
        ).minOrNull() else null
        if (at == null) am.cancel(due) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), due)
    }

    /** After a restart of the phone or an update, which take the alarm and the notices away. */
    suspend fun restore(ctx: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val open = FolderDesk.dao(ctx).keptOnce()
        if (Reminders.canShow(ctx)) { val morning = MorningAlarm.restore(ctx, now); open.forEach { f -> if (f.id !in morning && f.id.toInt() !in out(ctx)) care(ctx).lost(f.id)?.let { show(ctx, it) } } }
        // The phone may have been off when the notice of the morning or of the evening was to come.
        say(ctx, open, emptySet(), now)
        refresh(ctx)
    }

    /** The marks of the mailboxes that answered, by account, and whether there is another one. Null when the network is not open. */
    private suspend fun marks(ctx: Context, now: Long): Pair<Map<String, String>, Boolean>? = coroutineScope {
        val l = MailHub.accounts(ctx).all.filter { it.store.value.read }
        val (use, rest) = l.partition { it.ready() && Sync.due(it.store.value.nextAt, now) }
        val got = use.map { c -> async(Dispatchers.IO) { c to runCatching { MailHub.backend(c).mark() } } }.awaitAll()
        val bad = got.mapNotNull { (c, r) -> r.exceptionOrNull()?.let { if (it is CancellationException) throw it else c to Faults.classify(it as? Exception ?: RuntimeException(it)) } }
        if (bad.isNotEmpty() && bad.size == got.size && bad.all { it.second.fault == Fault.Offline }) return@coroutineScope null
        // A refused password is not tried again every few minutes, and the person hears of it once.
        bad.filter { it.second.fault != Fault.Offline }.forEach { (c, f) -> MailWatch.fail(c, f, now) }
        got.mapNotNull { (c, r) -> r.getOrNull()?.let { c.id to it } }.toMap() to (rest.isNotEmpty() || bad.isNotEmpty())
    }

    /**
     * Looks after every open folder: asks each mailbox whether anything came, searches only then, reads what fits, and says what is due. False
     * when no mailbox could be reached and it is worth another try. With [last] there is none, so what needs no mailbox is said now.
     */
    suspend fun pass(ctx: Context, last: Boolean = false): Boolean = turn.withLock {
        val dao = FolderDesk.dao(ctx); val open = dao.keptOnce(); val now = System.currentTimeMillis()
        // A parcel needs no folder and no Your shopping.
        runCatching { app.caboose.parcel.ParcelLook.look(ctx) }
        if (open.isEmpty()) {
            say(ctx, emptyList(), emptySet())
            refresh(ctx)
            return true
        }
        val answer = marks(ctx, now); if (answer == null && !last) return false
        val looked = HashSet<Long>()
        if (answer != null && answer.first.isNotEmpty()) {
            Catalog.load(Prefs.get(ctx).value)
            val (got, missing) = answer; val marks = Mark.next(saved(ctx), got, now); kv(ctx).edit().putString("marks", Json.encodeToString(marks)).apply()
            val w = FolderDesk.work(ctx)
            for (f in open) {
                if (app.caboose.shop.ShopLook.skipWatch(ctx, f.id)) continue
                val stop = FolderTold.of(f).stop
                if (Mark.stale(marks, got.keys, f.checkedAt, now) || w.unfinished(f, got.keys) || stop?.ofMail == true && FolderDesk.wantedBy(f, FolderDesk.signedOut(ctx)).isEmpty()) FolderDesk.look(ctx, f.id, now = true).join()
                else {
                    if (!missing && (f.kind != Folder.BILLS || w.through(f))) dao.setChecked(f.id, now)
                    if ((open(dao, f.id) || stop?.ofMail == false) && again(ctx, f.id, now)) { FolderDesk.rest(ctx, f.id).join(); tried(ctx, f.id, open(dao, f.id), now) }
                }
                if ((dao.one(f.id)?.checkedAt ?: 0) >= now) looked += f.id
            }
        }
        // What the evening would have to ask is looked for in the folder first.
        Catalog.load(Prefs.get(ctx).value)
        for (f in open) if (!app.caboose.shop.ShopLook.skipWatch(ctx, f.id)) runCatching { FolderDesk.work(ctx).lookAhead(f.id) }
        runCatching { app.caboose.shop.ShopLook.look(ctx) }
        runCatching { app.caboose.shop.WaitingJob.resume(ctx) }
        say(ctx, open, looked); refresh(ctx); relookOld(ctx, open)
        true
    }

    /** Looks at old paper pictures in the background, a few tries for the whole pass, and ends at the first cannot look. */
    private suspend fun relookOld(ctx: Context, open: List<Folder>) {
        Catalog.load(Prefs.get(ctx).value)
        var left = FolderFiles.RELOOK_MAX
        for (f in open) {
            if (left <= 0) break
            if (f.state != Folder.KEPT) continue
            val r = try { FolderFiles.relook(ctx, f.id, left) } catch (e: CancellationException) { throw e } catch (_: Exception) { FolderFiles.Relook() }
            left -= r.tries
            if (r.stopped) break
        }
    }

    /** True while something of the folder has to be read or put into words. */
    private suspend fun open(dao: FolderDao, id: Long) = dao.one(id)?.said?.isEmpty() == true || dao.mailsOnce(id).any { it.place == FolderMail.IN && it.readAt == 0L }
    /** A server that was away is asked again with every pass. After an hour it is once an hour, in case it is the mail that cannot be read. */
    private fun again(ctx: Context, id: Long, now: Long) = kv(ctx).run { val first = getLong("first:$id", 0); first == 0L || now - first in 0 until HOUR_MS || now - getLong("last:$id", 0) !in 0 until HOUR_MS }
    private fun tried(ctx: Context, id: Long, open: Boolean, now: Long) = kv(ctx).edit().apply { if (!open) { remove("first:$id"); remove("last:$id") } else { if (!kv(ctx).contains("first:$id")) putLong("first:$id", now); putLong("last:$id", now) } }.apply()

    private fun saved(ctx: Context): Map<String, Mark> = runCatching { Json.decodeFromString<Map<String, Mark>>(kv(ctx).getString("marks", null).orEmpty()) }.getOrDefault(emptyMap())

    internal suspend fun say(ctx: Context, open: List<Folder>, looked: Set<Long>, now: ZonedDateTime = ZonedDateTime.now()) {
        if (!Reminders.canShow(ctx)) return
        val active = out(ctx)
        val morning = MorningAlarm.gatherForFolders(ctx, open, active, now)
        val c = care(ctx)
        for (f in open) if (f.id !in morning.folders && !app.caboose.shop.ShopLook.skipWatch(ctx, f.id)) {
            val n = c.notice(f.id, f.id.toInt() in active, mark = false) ?: continue
            if (show(ctx, n, morning.waits)) c.mark(f.id, n.keys, whole = true)
        }
        // A server can take minutes over a mail, and what is due does not wait for that.
        for (f in open) if (f.id in looked) c.prepare(f.id)
    }

    /** The alarm rang. The mailbox is asked before anything is said, so the work goes to a job, which Android gives the network. */
    suspend fun ring(ctx: Context) {
        // Before Android 12 such a job can wait for hours while the phone sleeps. What needs no mailbox does not wait with it.
        if (Build.VERSION.SDK_INT < 31) say(ctx, FolderDesk.dao(ctx).keptOnce(), emptySet())
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<FolderWorker>()
            .apply { if (Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }.build())
    }

    /** One unique job per folder, needing a network, at the time of its next try. */
    fun scheduleRetry(ctx: Context, folderId: Long, nextAt: Long, now: Long = System.currentTimeMillis()) {
        val delay = maxOf(0L, nextAt - now)
        val req = OneTimeWorkRequestBuilder<FolderWorker>()
            .setInputData(workDataOf(EXTRA_ID to folderId))
            .setInitialDelay(delay, java.util.concurrent.TimeUnit.MILLISECONDS)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("$WORK-$folderId", ExistingWorkPolicy.REPLACE, req)
    }

    /** Enqueues a job for each kept folder whose mailbox kept a time for its next try. */
    suspend fun retry(ctx: Context, now: Long = System.currentTimeMillis()) {
        val open = FolderDesk.dao(ctx).keptOnce().map { it.id }.toSet()
        val reads = app.caboose.data.AppDb.get(ctx.applicationContext).mailReads().every()
        for (c in reads) {
            if (c.folderId !in open) continue
            val cause = c.causeOrNull()
            val at = if (cause != null && ReadRetry.minutes(cause, c.failures.coerceAtLeast(1)) != null) c.nextAt else 0L
            if (at > 0) scheduleRetry(ctx, c.folderId, at, now)
        }
    }

    /** A button of a notice, or its end. */
    suspend fun answer(ctx: Context, action: String, id: Long) {
        val c = care(ctx)
        when (action) {
            ACTION_DONE -> c.done(id)
            ACTION_MEDICINE -> {
                val t = FolderTold.of(FolderDesk.dao(ctx).one(id) ?: Folder(name = "", createdAt = 0))
                val med = (t.out + t.said.keys).firstOrNull { it.startsWith("med:") }?.split(':')?.getOrNull(1)?.toLongOrNull()
                if (med != null) c.medicineOrdered(id, med)
            }
            ACTION_LATER -> c.later(id)
            ACTION_CLOSE -> FolderDesk.close(ctx, id)
        }
        c.tell(id) { it.copy(out = emptyList()) }
        if (action != ACTION_GONE) hide(ctx, id)
        refresh(ctx)
    }

    /** The page shows what there is to say. */
    suspend fun seen(ctx: Context, id: Long) { care(ctx).seen(id); hide(ctx, id) }

    // ---- the notice ----

    private fun act(ctx: Context, action: String, id: Long) = PendingIntent.getBroadcast(ctx, id.toInt(), Intent(ctx, ActionReceiver::class.java).setAction(action).putExtra(EXTRA_ID, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun out(ctx: Context): List<Int> = ctx.getSystemService(NotificationManager::class.java).activeNotifications.orEmpty().filter { it.tag == TAG }.map { it.id }
    private fun pile(id: Long) = Pile.alone("$TAG:$id")
    private fun hide(ctx: Context, id: Long) { if (id.toInt() in out(ctx)) Shade.cancel(ctx, pile(id), id.toInt(), TAG) }

    /** What the person has to do leads with that, and says how many other things can wait. What only changed leads with its folder. */
    internal fun show(ctx: Context, n: FolderCare.Notice, waits: Int = 0): Boolean {
        // A notice stays when the lock shuts, so with the lock on it never says what is due in Your health.
        val shut = n.folder.kind == Folder.HEALTH && app.caboose.data.AppLock.applies(ctx)
        val id = n.folder.id; val lines = if (shut) listOf("${FolderShelfRules.ONE_TODAY}. ${Ahead.UNLOCK_HEALTH}.") else n.lines; val text = lines.joinToString("\n")
        fun at(place: String) = Links.pending(ctx, "$TAG:$id:$place".hashCode(), Links.of(Place.Folder(id, place)))
        fun b() = NotificationCompat.Builder(ctx, Notif.CH_REMIND).setSmallIcon(R.drawable.ic_stat_caboose)
        val name = MailText.header(n.folder.shown); val todo = !shut && (n.lead.kind == Nudge.Kind.Turn || n.lead.kind == Nudge.Kind.Medicine)
        val closed = if (todo) MorningNotice.closed(name, lines.drop(1).map { null }, java.time.LocalDate.now()) else lines.first()
        val b = b().setContentTitle(if (todo) lines.first() else name).setContentText(NoticeText.line(closed)).setStyle(NotificationCompat.BigTextStyle().bigText(NoticeText.styled(if (todo) MorningNotice.body(name, lines.drop(1), waits) else text)))
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH).setSilent(n.quiet).setAutoCancel(true)
            // Neither the name of the folder nor what is due is seen on a locked phone.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(b().setContentTitle("Reminder").setContentText("Unlock to read it").build())
            .setContentIntent(at(FolderSpot.of(n.lead))).setDeleteIntent(act(ctx, ACTION_GONE, id))
        noticeActions(n.lead.kind, n.lead.entry?.kind, n.canMove, n.lead.question, shut, several = todo && lines.size > 1, bill = n.lead.entry?.let(FolderBill::of) != null).forEach { (label, action) -> b.addAction(0, label, act(ctx, action, id)) }
        return Shade.post(ctx, pile(id), id.toInt(), b, tag = TAG)
    }

    /** A medicine notice has only I ordered and Later, as the iPhone health notice does. */
    internal fun noticeActions(kind: Nudge.Kind, entryKind: String?, canMove: Boolean, question: Boolean = false, /** It does not say what it is about, so nobody can say that it is done. */ shut: Boolean = false, /** Of several things to do only Later is about all. */ several: Boolean = false, /** "Done" could mean that it was seen, and the bill is still to pay. */ bill: Boolean = false): List<Pair<String, String>> {
        if (shut || several) return if (canMove) listOf("Later" to ACTION_LATER) else emptyList()
        if (kind == Nudge.Kind.Medicine) return listOf("I ordered" to ACTION_MEDICINE, "Later" to ACTION_LATER)
        // The trip is not over: no Close folder beside its notices.
        if (kind == Nudge.Kind.Trip) return if (canMove) listOf("Later" to ACTION_LATER) else emptyList()
        val out = mutableListOf<Pair<String, String>>()
        // Whether a bill is paid is answered on its page, which the notice opens.
        if (!question && (kind == Nudge.Kind.Turn || entryKind == "step")) out += (if (bill && kind == Nudge.Kind.Turn) "I paid it" else "Done") to ACTION_DONE
        if (canMove) out += "Later" to ACTION_LATER
        // A thing to do is no reason to close its folder.
        if (kind != Nudge.Kind.Turn) out += "Close folder" to ACTION_CLOSE
        return out
    }
}

/** The place on the page of a folder that a reminder leads to. */
object FolderSpot {
    const val NEXT = "next"; const val QUIET = "quiet"; const val NEWS = "news"
    /** At [QUIET], with the mail open. */
    const val READ = "read"
    /** The packing list of a trip. */
    const val PACK = "pack"
    fun entry(id: Long) = "e$id"
    /** The full screen of a ticket, see [BoardingPassItem.id]. A link takes no colon. */
    fun ticket(id: String) = TICKET + id.replace(':', '-')
    /** The ticket that [at] names, or null for another place. */
    fun ticketOf(at: String): String? = if (at.startsWith(TICKET)) at.removePrefix(TICKET).replace('-', ':') else null
    private const val TICKET = "ticket-"
    /** The page of a bill, by its step. A link takes no colon. */
    fun bill(step: Long) = BILL + step
    fun billOf(at: String): Long? = if (at.startsWith(BILL)) at.removePrefix(BILL).toLongOrNull() else null
    private const val BILL = "bill-"
    fun of(n: Nudge) = if (n.question || n.kind == Nudge.Kind.Turn && n.entry?.let(FolderBill::of) != null) bill(n.entry!!.id) else when (n.kind) { Nudge.Kind.Turn, Nudge.Kind.Medicine, Nudge.Kind.Trip -> NEXT; Nudge.Kind.Silence -> QUIET; Nudge.Kind.Moved -> entry(n.entry!!.id); Nudge.Kind.Change -> NEWS }
}

/** The work at the time of a reminder. Without a network it tries for a short time and then says what needs none. */
class FolderWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result {
        if (!Reach.until(TRIES, Reach.EVERY_MS) { FolderWatch.pass(applicationContext) }) FolderWatch.pass(applicationContext, last = true)
        return Result.success()
    }
    companion object {
        const val TRIES = 10
        /** A folder that waited for the network starts its pass when the network is back. */
        fun startsOnNetworkBack(cause: ReadCause?, connected: Boolean): Boolean = connected && cause == ReadCause.NO_INTERNET
    }
}
