package app.caboose.folders

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import app.caboose.R
import app.caboose.agent.ContextEngine
import app.caboose.calendar.MomentCard
import app.caboose.place.WayActivity
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.letters.LetterKeep
import app.caboose.place.Booking
import app.caboose.place.MapLinks
import app.caboose.remind.Reminders
import app.caboose.shop.ShopLook
import app.caboose.surfaces.ActionReceiver
import app.caboose.surfaces.Links
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Place
import app.caboose.surfaces.Shade
import app.caboose.widget.WidgetSync
import app.caboose.work.Notif
import app.caboose.work.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Shows the notices of [Ahead]. [run] is the one place that decides: it works out from the store what stands now, posts or takes back, and
 * plans one alarm for the next look. Every change of the store, the clock, the time zone or the app calls it, so nothing planned can be
 * old. It asks no mailbox and no server; only after that [LeaveDesk] may ask the travel service once.
 */
object AheadWatch {
    const val ACTION_DUE = "app.caboose.AHEAD_DUE"
    const val ACTION_CLOSE = "app.caboose.AHEAD_CLOSE"
    const val ACTION_UNDO = "app.caboose.AHEAD_UNDO"
    const val ACTION_GONE = "app.caboose.AHEAD_GONE"
    /** The answer to the question of an evening, see [AheadAsk]: a button, or what was typed. */
    const val ACTION_ANSWER = "app.caboose.AHEAD_ANSWER"
    const val ACTION_ASK_AGAIN = "app.caboose.AHEAD_ASK_AGAIN"
    const val PICK = "pick"; const val TYPED = "typed"; private const val WAS = "was"
    private const val FOLDER = "folder"; private const val KEY = "key"; private const val ENTRY = "entry"; private const val ASKED = "asked"
    const val TAG = "ahead"
    const val EVENING = 1; const val GO = 2; const val DID = 3; const val MORNING = 4
    /** What a notice says and is about, so that one that says the same is not posted anew. */
    private const val MARK = "app.caboose.ahead"
    /** Where Android allows no exact alarm it can ring late, so it is asked to ring sooner. */
    private val EARLY: Duration = Duration.ofMinutes(30)
    private const val DID_MS = 120_000L
    /** How long the phone remembers what was said, past the moment itself. */
    private const val KEEP_DAYS = 3L
    private val clock = DateTimeFormatter.ofPattern("HH:mm")

    private val turn = Mutex()
    private fun kv(ctx: Context) = ctx.getSharedPreferences(TAG, Context.MODE_PRIVATE)
    private fun care(ctx: Context) = FolderCare(FolderDesk.work(ctx))

    /** Keeps the notices in line with the folders and the health lock while the app runs. The first time is right after its start. */
    @OptIn(FlowPreview::class)
    fun watch(ctx: Context) {
        val app = ctx.applicationContext
        ContextEngine.scope.launch { combine(AppDb.get(app).invalidationTracker.createFlow("folders", "folder_mails", "folder_entries"), Prefs.get(app).flow.map { it.lockOn }.distinctUntilChanged()) { _, _ -> }.debounce(500).collect { runCatching { LeaveDesk.followed(app) }; runCatching { run(app) } } }
    }

    /** The moments of every folder whose reminders are on. */
    private suspend fun items(ctx: Context, now: ZonedDateTime, /** The folder of the open page, also without reminders. */ page: Long = -1): List<Ahead.One> =
        read(ctx, now) { it.id == page || !FolderTold.of(it).off && !ShopLook.skipWatch(ctx, it.id) }.flatMap { it.booked }

    /** What the one list by day has of the folders: every moment, also where the reminders are off, and what was cancelled with nothing in its place. */
    internal suspend fun day(ctx: Context, now: ZonedDateTime): Pair<List<Ahead.One>, List<Ahead.One>> {
        val all = read(ctx, now) { !ShopLook.skipWatch(ctx, it.id) }
        return LeaveDesk.plans(ctx, all.flatMap { it.booked }, now) to all.flatMap { it.lost }
    }

    /** What a folder has for the list and the notices, and what it was worked out from. */
    internal class Kept(val from: List<Any?>, val booked: List<Ahead.One>, val lost: List<Ahead.One>)
    private val kept = java.util.concurrent.ConcurrentHashMap<Long, Kept>()
    /** Each folder is worked out once, until its mails, its entries, the card of its letter, the lock, the zone or the day change. */
    internal suspend fun read(ctx: Context, now: ZonedDateTime, which: suspend (Folder) -> Boolean): List<Kept> {
        val dao = FolderDesk.dao(ctx); val locks = AppLock.applies(ctx); val all = dao.keptOnce(); val letters = LetterKeep.all(ctx)
        kept.keys.retainAll(all.map { it.id }.toSet())
        return all.filter { which(it) }.map { f ->
            val mails = dao.mailsOnce(f.id); val entries = dao.entriesOnce(f.id); val (told, ended) = letters[f.id] ?: (emptySet<String>() to emptySet<String>()); val hidden = locks && f.kind == Folder.HEALTH; val word = FolderTold.of(f)
            val from = listOf(mails, entries, told, ended, hidden, word.looked, word.cancels, now.zone, now.toLocalDate())
            kept[f.id]?.takeIf { it.from == from } ?: worked(FolderState(mails, entries, now.zone, cancels = word.cancels), now.zone, told, ended, hidden, from, word.looked).also { kept[f.id] = it }
        }
    }
    internal fun worked(s: FolderState, zone: java.time.ZoneId, told: Set<String> = emptySet(), ended: Set<String> = emptySet(), hidden: Boolean = false, from: List<Any?> = emptyList(), looked: Map<Long, Long> = emptyMap()): Kept {
        val terms = AgreementTerms.of(s.given, s.mails, zone)
        val lost = FolderTrip.of(s, zone, 1, doubts = false)?.let { MomentCard.cancelled(it, terms, Instant.MIN) }.orEmpty()
        return Kept(from, Ahead.of(s, zone, told, ended, hidden, terms, looked), lost.map { Ahead.One(it, hidden) })
    }

    /** The booking that somebody is on the way to, or null when it is closed or not there any more. */
    internal suspend fun open(ctx: Context, now: ZonedDateTime, b: Booking): MomentCard.Card? = items(ctx, now, b.folder).firstOrNull { it.card.folderId == b.folder && it.key == b.key && !it.card.closed }?.card
    /** The same moments with when to leave for them. */
    internal suspend fun planned(ctx: Context, now: ZonedDateTime, page: Long = -1): List<Ahead.One> = LeaveDesk.plans(ctx, items(ctx, now, page), now)

    /**
     * What was said and swiped away: [said] by the time to go, [named] by an evening that rang, and [told] by a morning. [gone] is what is not to
     * be said any more. It is of this phone alone, so it is not in the backup.
     */
    private data class Memory(val said: Set<String>, val gone: Set<String>, val days: Set<LocalDate>, val dayGone: Set<LocalDate>, val named: Set<String>, val told: Set<String>, /** When the time to go was said, in minutes, by its key. */ val rang: Map<String, Long> = emptyMap())
    private fun memory(ctx: Context) = kv(ctx).run {
        fun set(k: String) = getStringSet(k, null).orEmpty().toSet()
        fun dates(k: String) = set(k).mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.toSet()
        Memory(set("said"), set("gone"), dates("days"), dates("daysGone"), set("named"), set("told"), set("rang").mapNotNull { r -> r.substringBefore('|').toLongOrNull()?.let { r.substringAfter('|') to it } }.toMap())
    }
    private fun keep(ctx: Context, m: Memory, now: ZonedDateTime) {
        val first = now.minusDays(KEEP_DAYS).toEpochSecond() / 60; val day = now.toLocalDate().minusDays(KEEP_DAYS)
        fun fresh(l: Set<String>) = l.filter { k -> (k.substringAfterLast(':').toLongOrNull() ?: 0) >= first }.toSet()
        kv(ctx).edit().putStringSet("said", fresh(m.said)).putStringSet("gone", fresh(m.gone)).putStringSet("named", fresh(m.named)).putStringSet("told", fresh(m.told)).putStringSet("days", m.days.filter { it >= day }.map { "$it" }.toSet())
            .putStringSet("daysGone", m.dayGone.filter { it >= day }.map { "$it" }.toSet())
            .putStringSet("rang", m.rang.filterKeys { it in m.said }.let { r -> val l = fresh(r.keys); r.filterKeys(l::contains) }.map { (k, t) -> "$t|$k" }.toSet()).commit()
    }

    /** [again]: the phone was started or the app updated, which takes the notices away, so those that nobody answered come back without a sound. */
    suspend fun run(ctx: Context, again: Boolean = false, now: ZonedDateTime = ZonedDateTime.now()) {
        // What stands and what is planned does not wait for the travel service. Its answer moves the one notice.
        val t0 = SystemClock.elapsedRealtime(); val seen = look(ctx, again, now)
        // The home screen shows the same first booking.
        runCatching { WidgetSync.render(ctx) }
        val all = seen ?: return
        if (LeaveDesk.due(ctx, all, now)) run(ctx, now = now.plus(Duration.ofMillis(SystemClock.elapsedRealtime() - t0)))
    }

    /** The birthdays of Your people while the reminders of that folder are on. */
    private suspend fun birthdays(ctx: Context, now: ZonedDateTime): List<Ahead.One> { val dao = FolderDesk.dao(ctx)
        val f = dao.keptOnce().firstOrNull { it.isPeople && !FolderTold.of(it).off } ?: return emptyList()
        return Ahead.birthdays(People.Book(dao.entriesOnce(f.id), now.toLocalDate(), now.zone).birthdays, f.id, now.zone)
    }

    private suspend fun look(ctx: Context, again: Boolean, now: ZonedDateTime): List<Ahead.One>? = turn.withLock {
        if (!Reminders.canShow(ctx)) { alarm(ctx, null); return@withLock null }
        var m = memory(ctx).let { m -> m.copy(rang = m.rang.filterValues { now.toEpochSecond() / 60 >= it - EARLY.toMinutes() }) }
        val found = planned(ctx, now) + birthdays(ctx, now)
        m = m.copy(said = Ahead.carried(found, m.said), gone = Ahead.carried(found, m.gone), named = Ahead.carried(found, m.named), told = Ahead.carried(found, m.told),
            rang = m.rang + found.mapNotNull { o -> if (o.key in m.rang) null else m.rang[o.was]?.let { o.key to it } })
        val all = found.map { o -> m.rang[o.key]?.takeIf { o.key in m.said }?.let { o.copy(rang = Instant.ofEpochSecond(it * 60)) } ?: o }
        // The clock was put back to before a notice: it is still to come, and what stands is taken back below.
        val tomorrow = now.toLocalDate().plusDays(1)
        val starts = Ahead.starts(all); val ahead = starts.filterValues { now.toInstant() < it.minus(EARLY) }.keys
        fun after(d: LocalDate) = all.filter { it.day(now.zone) > d }.map { it.key }.toSet()
        // What has begun without a word of ours is not said any more, such as that of a folder made in the evening of its day.
        val begun = all.filter { it.card.timed && it.card.at <= now.toInstant() && it.key !in m.said && it.key !in m.told }.map { it.key }
        m = Memory(m.said - ahead, m.gone - ahead + begun, m.days.filter { it <= tomorrow }.toSet(), m.dayGone.filter { it <= tomorrow }.toSet(), m.named - after(tomorrow), m.told - after(tomorrow.minusDays(1)), m.rang)
        // One that came early, before the person allowed exact alarms, stays.
        val early = if (!Scheduler.canExact(ctx) || starts.any { (key, start) -> key in m.said && now.toInstant() < start }) EARLY else Duration.ZERO
        m = evening(ctx, all, m, now, again)
        val go = Ahead.go(all, now, early, m.gone, m.said, m.named)?.let { s -> val o = s.of.first(); if (o.hidden) s else s.copy(of = listOf(o.copy(ticket = TicketKept.of(ctx, o.card, now))) + s.of.drop(1)) }
        if (say(ctx, GO, go, m.said, now, again, quiet = go?.quiet == true)) m = m.copy(said = m.said + keys(go), rang = keys(go).mapNotNull { k -> starts[k]?.let { k to it.epochSecond / 60 } }.toMap() + m.rang)
        val rest = Ahead.morning(all, now, m.named, m.said, m.gone, m.told)
        if (say(ctx, MORNING, rest, m.told, now, again)) m = m.copy(told = m.told + keys(rest))
        keep(ctx, m, now)
        val midnight = tomorrow.atStartOfDay(now.zone).takeIf { standing(ctx, EVENING) != null }
        // The travel service is asked in its time, and what no evening names is looked at the day before all the same.
        val asks = all.mapNotNull { LeaveDesk.asks(ctx, it, now)?.atZone(now.zone) }
        // Then a position is no start any more, and another one can ask for more time.
        val old = all.mapNotNull { it.plan?.takeIf { p -> !p.there }?.start?.read?.plus(Leave.FRESH)?.plusSeconds(1)?.atZone(now.zone) }
        val quiet = all.filter { it.covered && !it.card.closed && it.card.timed && it.card.address.isNotBlank() }.map { it.day(now.zone).minusDays(1).atTime(Ahead.EVENING).atZone(now.zone) }
        alarm(ctx, (listOfNotNull(Ahead.next(all, now, early, m.said, m.days, m.named + m.told + m.gone), midnight) + (asks + old + quiet).filter { it > now }).minOrNull())
        all
    }

    private suspend fun evening(ctx: Context, all: List<Ahead.One>, m: Memory, now: ZonedDateTime, again: Boolean): Memory {
        val today = now.toLocalDate(); val tomorrow = today.plusDays(1); val stands = standing(ctx, EVENING)
        // It rings for what it names for the first time, also when that was read after 18:00.
        val first = if (Ahead.evening(now)) Ahead.eveningOf(all, tomorrow, now.zone)?.takeUnless { m.named.containsAll(keys(it)) }?.let { packed(ctx, it, tomorrow, now) } else null
        if (first != null) {
            val done = m.copy(days = m.days + tomorrow, dayGone = m.dayGone - tomorrow, named = m.named + keys(first))
            // The last version had an evening notice for each folder. What it said today is not said once more.
            if (tomorrow !in m.days && FolderDesk.dao(ctx).keptOnce().any { f -> FolderTold.of(f).said.any { (k, d) -> d == "$today" && OLD.any(k::startsWith) } }) return done
            return if (show(ctx, EVENING, first, now, silent = false, day = tomorrow)) done else m
        }
        val day = stands?.let(::dayOf)
            ?: listOf(tomorrow, today).firstOrNull { again && it in m.days && it !in m.dayGone }
        val say = if (day != null && (day == tomorrow || day == today)) Ahead.eveningOf(all, day, now.zone, today = day == today)?.takeIf { now.toInstant() < it.until }?.let { packed(ctx, it, day, now) } else null
        if (say == null) hide(ctx, EVENING) else if (changed(stands, say)) show(ctx, EVENING, say, now, silent = true, day = day)
        return m
    }
    /** The day that a standing evening notice is about. */
    private fun dayOf(n: StatusBarNotification): LocalDate? = runCatching { LocalDate.parse(n.notification.extras.getString("$MARK.day")) }.getOrNull()
    /** [say] with what is still to pack for the trip that starts on [day]. A locked phone shows what it showed before. */
    private suspend fun packed(ctx: Context, say: Ahead.Say, day: LocalDate, now: ZonedDateTime): Ahead.Say =
        runCatching { PackDesk.still(ctx, day, now.toInstant()) }.getOrNull()?.let { (id, line) -> say.copy(text = "${say.text}\n$line", pack = id) } ?: say
    private val OLD = listOf("booking:", "appointment:", "trip:eve:")
    private fun keys(s: Ahead.Say?) = s?.of.orEmpty().map { it.key }.toSet()

    /** Brings the notice [id] in line with [say]. It rings for what is not in [known]. True when it was posted. */
    private fun say(ctx: Context, id: Int, say: Ahead.Say?, known: Set<String>, now: ZonedDateTime, again: Boolean, quiet: Boolean = false): Boolean {
        if (say == null) { hide(ctx, id); return false }
        val stands = standing(ctx, id); val new = !known.containsAll(keys(say))
        if (!new && (stands == null && !again || !changed(stands, say))) return false
        return show(ctx, id, say, now, silent = !new || quiet)
    }

    // ---- the answers ----

    /** A button of a notice, or its end. */
    suspend fun answer(ctx: Context, intent: Intent, now: ZonedDateTime = ZonedDateTime.now()) {
        val id = intent.getLongExtra(FOLDER, -1); val entry = intent.getLongExtra(ENTRY, -1)
        when (intent.action) {
            // The booking was told anew since the notice came: then its time says which one it is, when only one has it.
            ACTION_CLOSE -> items(ctx, now).filter { it.card.folderId == id && it.key == intent.getStringExtra(KEY) }.let { l -> l.firstOrNull { entry in it.card.sources } ?: l.singleOrNull() }?.let { one ->
                care(ctx).close(id, one.card)?.let { x -> did(ctx, "${one.card.closing} at ${now.format(clock)}", id, act(ctx, ACTION_UNDO, DID) { putExtra(FOLDER, id); putExtra(ENTRY, x) }) }
            }
            ACTION_UNDO -> { care(ctx).reopen(id, entry); hide(ctx, DID) }
            ACTION_ANSWER -> answered(ctx, intent, id, entry, now)
            ACTION_ASK_AGAIN -> {
                val was = runCatching { Json.decodeFromString(entries, intent.getStringExtra(WAS).orEmpty()) }.getOrDefault(emptyList())
                if (was.isNotEmpty()) FolderDesk.work(ctx).undo(id, entries = was)
                hide(ctx, DID)
            }
            ACTION_GONE -> turn.withLock { gone(ctx, intent.getStringExtra(KEY).orEmpty(), now) }
        }
        run(ctx, now = now)
    }

    private val entries = ListSerializer(FolderEntry.serializer())
    /** Puts the answer into the folder. What cannot be read as a time leaves the question, which then says how to write one. */
    private suspend fun answered(ctx: Context, intent: Intent, id: Long, entry: Long, now: ZonedDateTime) {
        fun about(l: List<Ahead.One>) = l.filter { it.card.folderId == id && entry in it.card.sources }
        val all = items(ctx, now); val o = about(all).firstOrNull { it.ask?.entry?.id == intent.getLongExtra(ASKED, -1) }; val ask = o?.ask ?: return
        val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(TYPED)?.toString()
        val c = if (!ask.typed) ask.picks.firstOrNull { it.label == intent.getStringExtra(PICK) } else AheadAsk.time(typed.orEmpty())?.let { AheadAsk.typed(ask, o.card, it) }
        if (c == null) {
            // Android waits for the notice to change before it takes the typed words away.
            val day = standing(ctx, EVENING)?.let(::dayOf) ?: return
            Ahead.eveningOf(all, day, now.zone, today = day == now.toLocalDate())?.takeIf { now.toInstant() < it.until }?.let { packed(ctx, it, day, now) }?.let { s -> show(ctx, EVENING, if (ask.typed) s.copy(text = s.text.replace(ask.words, AheadAsk.AGAIN)) else s, now, silent = true, day = day, says = s) }
            return
        }
        val was = FolderDesk.work(ctx).choose(id, ask.entry.id, c); if (was.isEmpty()) return
        // The person set it, so the evening does not ring once more for the new time.
        // Parts that agree now can be one booking, so any of the card's entries finds it.
        val keys = items(ctx, now).filter { x -> x.card.folderId == id && x.card.sources.any { it in o.card.sources } }.map { it.key }
        turn.withLock { memory(ctx).let { m -> keep(ctx, m.copy(named = m.named + keys), now) } }
        // A locked phone shows this too, so it names nothing.
        did(ctx, if (ask.typed || c.part.isEmpty() && o.card.places.size < 2) "Set to ${c.label}" else "Your answer is kept", id, act(ctx, ACTION_ASK_AGAIN, DID) { putExtra(FOLDER, id); putExtra(WAS, Json.encodeToString(entries, was)) })
    }

    private fun gone(ctx: Context, what: String, now: ZonedDateTime) {
        val m = memory(ctx); val day = runCatching { LocalDate.parse(what) }.getOrNull()
        keep(ctx, if (day != null) m.copy(dayGone = m.dayGone + day) else m.copy(gone = m.gone + what.split('|').filter { it.isNotEmpty() }), now)
    }

    /**
     * The page of a folder is open and shows [card]. In the last half hour that is all that the notice would say, so it goes. Before that the
     * notice stays. A tap takes the one of the evening or the morning away, and it does not come back after a restart.
     */
    suspend fun seen(ctx: Context, card: MomentCard.Card?, now: ZonedDateTime = ZonedDateTime.now()) = withContext(Dispatchers.IO) { turn.withLock {
        if (standing(ctx, EVENING) == null) memory(ctx).days.maxOrNull()?.let { gone(ctx, "$it", now) }
        if (standing(ctx, MORNING) == null) gone(ctx, memory(ctx).told.joinToString("|"), now)
        val one = Ahead.One(card ?: return@withLock)
        if (now.toInstant() < card.at.minus(EARLY) || one.key !in memory(ctx).said) return@withLock
        val keys = standing(ctx, GO)?.notification?.extras?.getString("$MARK.keys").orEmpty()
        gone(ctx, one.key, now)
        if (keys == one.key) hide(ctx, GO)
    } }

    // ---- the alarm and the notices ----

    private fun act(ctx: Context, action: String, code: Int, fill: Intent.() -> Unit = {}) =
        PendingIntent.getBroadcast(ctx, code, Intent(ctx, ActionReceiver::class.java).setAction(action).apply(fill), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun alarm(ctx: Context, at: ZonedDateTime?) {
        val am = ctx.getSystemService(AlarmManager::class.java); val due = act(ctx, ACTION_DUE, 0); val ms = at?.toInstant()?.toEpochMilli()
        if (ms == null) { am.cancel(due); return }
        if (Scheduler.canExact(ctx)) try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, due); return } catch (_: SecurityException) { }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, due)
    }

    private fun pile(id: Int) = Pile.alone("$TAG:$id")
    private fun standing(ctx: Context, id: Int): StatusBarNotification? = ctx.getSystemService(NotificationManager::class.java).activeNotifications.orEmpty().firstOrNull { it.tag == TAG && it.id == id }
    private fun hide(ctx: Context, id: Int) { if (standing(ctx, id) != null) Shade.cancel(ctx, pile(id), id, TAG) }
    private fun mark(s: Ahead.Say) = listOf(s.title, s.text, s.locked, s.lockedText, s.of.joinToString("|") { "${it.key}/${it.card.entryId}" + it.ticket?.let { t -> "/$t" }.orEmpty() }, s.ask?.picks?.joinToString("/") { it.label }.orEmpty()).joinToString("\n").hashCode()
    private fun changed(n: StatusBarNotification?, s: Ahead.Say) = n == null || n.notification.extras.getInt(MARK) != mark(s)
    private fun builder(ctx: Context) = NotificationCompat.Builder(ctx, Notif.CH_REMIND).setSmallIcon(R.drawable.ic_stat_caboose)

    private fun show(ctx: Context, id: Int, s: Ahead.Say, now: ZonedDateTime, silent: Boolean, day: LocalDate? = null, /** The notice that this one says in other words, so that it stays. */ says: Ahead.Say = s): Boolean {
        val first = s.of.first(); val c = first.card; val keys = s.of.joinToString("|") { it.key }
        // The words are names and hours and no prose, so they are shown as they are and not cut after "Dr.".
        val b = builder(ctx).setContentTitle(s.title).setContentText(s.text.lineSequence().first()).setStyle(NotificationCompat.BigTextStyle().bigText(s.text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH).setSilent(silent)
            // A look at the notice of the way must not take it away: its buttons are needed there.
            .setAutoCancel(id != GO).setTimeoutAfter(Duration.between(now.toInstant(), s.until).toMillis().coerceAtLeast(1))
            // A closed row gives its title one line, and at a large text the word "now" beside it would cost the hour.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(builder(ctx).setShowWhen(false).setContentTitle(s.locked).setContentText(s.lockedText.lineSequence().first()).setStyle(NotificationCompat.BigTextStyle().bigText(s.lockedText)).build())
            .setContentIntent(Links.pending(ctx, "$TAG:$id".hashCode(), Links.of(Place.Folder(c.folderId, FolderSpot.entry(c.entryId)))))
            .setDeleteIntent(act(ctx, ACTION_GONE, id) { putExtra(KEY, day?.toString() ?: keys) })
        b.extras.apply { putInt(MARK, mark(says)); putString("$MARK.keys", keys); if (day != null) putString("$MARK.day", "$day") }
        // The answers come first: Android shows three buttons, and the list is a tap away in the trip too.
        s.ask?.let { a -> s.asked?.let { o -> answers(ctx, a, o).forEach(b::addAction) } }
        if (s.pack != null) b.addAction(button("Open the list", Links.pending(ctx, "$TAG:pack".hashCode(), Links.of(Place.Folder(s.pack, FolderSpot.PACK)))))
        if (id == GO) {
            if (c.closing.isNotEmpty() && !first.hidden) b.addAction(button(c.closing, act(ctx, ACTION_CLOSE, id) { putExtra(FOLDER, c.folderId); putExtra(ENTRY, c.entryId); putExtra(KEY, first.key) }))
            // The ticket is what a journey asks for. Its page has the way there.
            if (first.ticket != null) b.addAction(button(TicketDesk.button(c), Links.pending(ctx, "$TAG:ticket".hashCode(), Links.of(Place.Folder(c.folderId, FolderSpot.ticket(first.ticket))))))
            else if (!first.hidden) way(ctx, c, first.plan?.by)?.let { (label, to) -> b.addAction(button(label, PendingIntent.getActivity(ctx, id, if (to.action == Intent.ACTION_VIEW) WayActivity.of(ctx, to, first) else to, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))) }
        }
        return Shade.post(ctx, pile(id), id, b, tag = TAG)
    }

    /** A button of a locked phone asks for its unlocking first. */
    private fun button(label: String, to: PendingIntent) = NotificationCompat.Action.Builder(0, label, to).setAuthenticationRequired(true).build()

    /** A button for each answer, or one to enter the time in the notice. */
    private fun answers(ctx: Context, a: AheadAsk.Ask, o: Ahead.One): List<NotificationCompat.Action> {
        fun to(code: String, flag: Int, pick: String) = PendingIntent.getBroadcast(ctx, "$TAG:$code".hashCode(), Intent(ctx, ActionReceiver::class.java).setAction(ACTION_ANSWER)
            .putExtra(FOLDER, o.card.folderId).putExtra(ENTRY, o.card.entryId).putExtra(ASKED, a.entry.id).putExtra(PICK, pick), flag or PendingIntent.FLAG_UPDATE_CURRENT)
        // Mutable, because Android writes what was typed into it.
        if (a.typed) return listOf(NotificationCompat.Action.Builder(0, AheadAsk.ENTER, to("type", PendingIntent.FLAG_MUTABLE, "")).setAuthenticationRequired(true).setAllowGeneratedReplies(false)
            .addRemoteInput(RemoteInput.Builder(TYPED).setLabel("Time, such as 14:30").build()).build())
        return a.picks.mapIndexed { i, p -> button(p.label, to("pick:$i", PendingIntent.FLAG_IMMUTABLE, p.label)) }
    }

    /** The way there, else the telephone. */
    private fun way(ctx: Context, c: MomentCard.Card, by: Leave.By?): Pair<String, Intent>? = when {
        c.directions.isNotEmpty() -> "Directions" to Intent(Intent.ACTION_VIEW, Uri.parse(MapLinks.directions(c.directions, (by ?: Leave.By.CAR).maps)))
        c.phone.isNotEmpty() -> "Call" to Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", c.phone, null))
        else -> null
    }?.takeIf { it.second.resolveActivity(ctx.packageManager) != null }

    private fun did(ctx: Context, words: String, folder: Long, undo: PendingIntent) {
        Shade.post(ctx, pile(DID), DID, builder(ctx).setContentTitle(words).setSilent(true).setTimeoutAfter(DID_MS).setAutoCancel(true).setContentIntent(Links.pending(ctx, "$TAG:$DID".hashCode(), Links.of(Place.Folder(folder))))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(builder(ctx).setContentTitle(words).build())
            .addAction(button("Undo", undo)), tag = TAG)
    }
}
