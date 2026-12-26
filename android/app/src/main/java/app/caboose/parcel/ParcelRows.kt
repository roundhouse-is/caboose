package app.caboose.parcel

import android.content.Context
import app.caboose.actions.ActionInput
import app.caboose.actions.ActionKind
import app.caboose.actions.ActionTarget
import app.caboose.actions.DayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.LocalDate

/** The parcels in Your turn. */
object ParcelRows {
    private const val QUARTER_MS = 900_000L
    /** How long the row that an order made of the carrier's words stays when they name no day. */
    private const val OLD_DAYS = 14L

    /** Hours open and close and days end while the list is looked at, so it is read again with every quarter of an hour. */
    fun clock(): Flow<Unit> = flow { while (true) { emit(Unit); delay(QUARTER_MS - System.currentTimeMillis() % QUARTER_MS) } }

    fun of(ctx: Context): List<ActionInput> = of(ParcelDesk.all(ctx), ParcelWatch.now(), ParcelDesk.region)
    internal fun of(all: List<Parcel>, now: java.time.ZonedDateTime, region: String): List<ActionInput> = all.mapNotNull { p ->
        val at = now.toLocalDateTime(); val phase = ParcelPlan.phase(p, at, region, now.zone)
        // What a mail asks for stands in red on the page of its order.
        if (phase == ParcelPlan.GONE || p.unsure && p.asks.isNotEmpty() && p.order.isNotEmpty()) return@mapNotNull null
        ActionInput(id = "pickup:${p.id}", kind = ActionKind.PICKUP, title = ParcelPlan.title(p, phase), fromKind = "Parcel", fromName = ParcelPlan.detail(p, at, region, now.zone, phase), at = p.at,
            primaryButton = when { phase == ParcelPlan.UNSURE -> "Look"; phase == ParcelPlan.ASK || p.kind == Parcel.NEIGHBOUR -> "Picked up"; else -> ParcelPlan.show(p) },
            target = ActionTarget.Pickup(p.id, last = phase == ParcelPlan.LAST, ask = phase == ParcelPlan.ASK, unsure = phase == ParcelPlan.UNSURE))
    }

    /** What the home screen says on the last day of a parcel, until the place closes. It never says where or from whom. */
    fun glances(ctx: Context): List<DayList.Next> = ParcelDesk.all(ctx).filter { it.state == Parcel.WAITING && !it.unsure }.mapNotNull { p ->
        val zone = ParcelDesk.zone; val go = ParcelPlan.goDay(p, ParcelDesk.region, zone) ?: return@mapNotNull null
        val end = ParcelPlan.open(p, go, ParcelDesk.region)?.maxOfOrNull { it.second }?.let { go.atTime(it) } ?: go.plusDays(1).atStartOfDay()
        DayList.Next("Pick up a parcel", "", false, go.atStartOfDay(zone).toInstant(), end.atZone(zone).toInstant())
    }.sortedBy { it.until }

    /** True while the row that an order [folder] makes of the carrier's words may stand: no parcel has it, and its day is not over. */
    fun old(ctx: Context, folder: Long, number: String, due: LocalDate?, at: Long, today: LocalDate): Boolean =
        ParcelDesk.all(ctx).none { it.order == "$folder" || it.number.isNotEmpty() && it.number == ParcelDesk.flat(number) } &&
            today <= (due?.plusDays(1) ?: java.time.Instant.ofEpochMilli(at).atZone(ParcelDesk.zone).toLocalDate().plusDays(OLD_DAYS))
}
