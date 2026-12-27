package app.caboose.agent

import android.content.Context
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.folders.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** Reads what [Insights] counts from the trips and Your bills, and keeps what comes of it in About me. All of it on the phone, without a request. */
class InsightDesk(private val db: AppDb, private val s: () -> Settings, private val save: ((Settings) -> Settings) -> Unit = {}, private val zone: ZoneId = ZoneId.systemDefault(), private val own: () -> List<String> = { emptyList() }, private val clock: () -> Long = System::currentTimeMillis) {
    constructor(ctx: Context) : this(AppDb.get(ctx), { Prefs.get(ctx).value }, { Prefs.get(ctx).update(it) }, own = { app.caboose.mail.MailHub.accounts(ctx).all.map { it.address } })

    /** Counts again. It is called when folders changed and when the page opens. */
    suspend fun look() = withContext(Dispatchers.Default) { lock.withLock {
        if (s().aboutOff || !s().aboutCount) return@withLock
        val now = clock(); val today = Insights.day(now, zone); val folders = db.folders().allOnce().filter { it.state == Folder.KEPT || it.state == Folder.CLOSED }
        val rides = folders.filter { it.kind == Folder.TRIP }.flatMap { rides(it.id, FolderState(db.folders().mailsOnce(it.id), db.folders().entriesOnce(it.id), zone, today, app.caboose.folders.FolderTold.of(it).cancels), zone) }
        val charges = folders.filter { it.kind == Folder.BILLS }.flatMap { f -> val mails = db.folders().mailsOnce(f.id); charges(f.id, BillCases.of(FolderState(mails, FolderPapers.counted(mails, db.folders().entriesOnce(f.id)), zone, today), zone, today)) }
        val gone = s().aboutGone; val rows = db.dao().memoriesOnce()
        val next = Insights.next(Insights.find(rides, charges, today, gone.mapValues { Insights.day(it.value, zone) }, Insights.own(own())), rows, gone, now)
        next.update.forEach { db.dao().recount(it.id, it.text, it.counted) }; next.drop.forEach { db.dao().dropCounted(it.id) }; next.add?.let { db.dao().insert(it) }
    } }

    /** Stops the counting or begins it again. What was counted goes. What the person set to Always or turned down stays so. */
    suspend fun count(on: Boolean) {
        save { it.copy(aboutCount = on) }
        if (on) look() else lock.withLock { db.dao().memoriesOnce().filter { it.source == Insights.FOUND && !it.never }.forEach { if (it.pinned) db.dao().update(Insights.ended(it)) else db.dao().deleteMemory(it.id) } }
    }

    companion object {
        private val lock = Mutex()

        /** The rides of a trip that hold, with the mail they were booked with first. A mail that also sold a room or a car says no price of a ticket. */
        internal fun rides(id: Long, state: FolderState, zone: ZoneId): List<Insights.Ride> {
            val stops = FolderTrip.of(state, zone, least = 1, doubts = false)?.stops.orEmpty().filter { !it.leg.cancelled }
            fun root(e: FolderEntry): Long = if (e.source != FolderEntry.MAIL) 0 else state.mail(e)?.let { if (it.part > 0) it.part else it.id } ?: 0
            val from = stops.associateWith { s -> state.chain(s.entry).firstOrNull { root(it) != 0L } }
            val mixed = stops.filter { !it.leg.moves }.mapNotNull { from[it]?.let(::root) }.toSet()
            val paid = state.timeline.filter { it.kind == "money" && it.label == "paid" && it.current && root(it) != 0L }.groupBy(::root).mapValues { (_, l) -> l.map { it.value }.distinct().singleOrNull() }
            return stops.filter { it.leg.moves }.map { s ->
                val e = from[s]; val mail = e?.let(::root) ?: 0; val sum = paid[mail].takeIf { mail !in mixed }?.let(Insights::paid)
                Insights.Ride(id, s.leg.type, s.leg.from.name.ifEmpty { s.leg.from.code }, s.leg.to.name.ifEmpty { s.leg.to.code }, s.start, mail,
                    e?.let { x -> state.mails.firstOrNull { it.id == mail }?.let { state.day(it.at) } ?: state.day(x.at) }?.toString().orEmpty(),
                    sum?.first, sum?.second.orEmpty(), s.leg.people.map { it.name }.filter { it.isNotBlank() }, s.entry.id)
            }
        }

        /** What is charged again and again. A medical bill is never read, and neither is one that asks the person something. */
        internal fun charges(id: Long, cases: List<BillCase>): List<Insights.Charge> { val names = cases.groupBy { it.name }.mapValues { (_, l) -> provider(l) }; return cases.filter { c -> c.section == BillSections.SUBSCRIPTIONS && !c.medical && !c.info.check && c.question == null && c.rest == null && c.name != BillCases.NAMELESS }.mapNotNull { c ->
            Insights.Charge(id, names[c.name].orEmpty().ifEmpty { c.info.sub.provider }.ifEmpty { c.name }, c.info.sub.kind, c.info.sub.billing, (c.paid ?: c.due ?: return@mapNotNull null).toString(), BillTotals.cents(c.info.amount) ?: return@mapNotNull null, c.info.currency, c.id)
        } }

        /** The one provider that the bills of one name give, the shortest when each is part of the longest, or blank: a bill read before has none, and it is the same company. */
        private fun provider(l: List<BillCase>): String { val all = l.map { it.info.sub.provider }.filter { it.isNotEmpty() }.distinct().sortedBy { it.length }; return all.firstOrNull()?.takeIf { a -> all.all { it.contains(a, true) } }.orEmpty() }
    }
}
