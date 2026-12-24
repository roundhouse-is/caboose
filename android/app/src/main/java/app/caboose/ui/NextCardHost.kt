package app.caboose.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.caboose.calendar.BringLines
import app.caboose.calendar.MomentCard
import app.caboose.folders.AgreementTerms
import app.caboose.folders.Ahead
import app.caboose.folders.AheadWatch
import app.caboose.folders.Folder
import app.caboose.folders.FolderCare
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderRemind
import app.caboose.folders.FolderState
import app.caboose.folders.FolderTrip
import app.caboose.folders.TermsView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** The next booking card, the bring answers that joined its lines, and what of today is past without a word of the person. */
internal data class MomentHost(val card: MomentCard.Card?, val same: Map<String, Boolean?> = emptyMap(), val earlier: List<MomentCard.Card> = emptyList(), val clock: Instant? = null, val today: LocalDate? = null)

/** The next booking card of a trip, worked out from main's folded trip and the bring answers of the decision model. */
@Composable
internal fun rememberNextMoment(f: Folder, trip: FolderTrip, state: FolderState, terms: AgreementTerms.Result, clock: Instant?, today: LocalDate, answers: MutableState<Map<String, Boolean?>>): MomentHost {
    val ctx = LocalContext.current
    val bringLines = remember(terms) {
        terms.agreements.flatMap { a -> a.effective.filter { it.fact.topic == "bring" }.map { it.fact.summary.trim() } }
            .filter { it.isNotEmpty() }.distinct().sorted()
    }
    var bringSame by answers
    LaunchedEffect(bringLines) {
        for (i in bringLines.indices) for (j in i + 1 until bringLines.size) {
            val k = BringLines.key(bringLines[i], bringLines[j])
            if (k !in bringSame) {
                val v = try { FolderDesk.sameBring(ctx, bringLines[i], bringLines[j]) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                bringSame = bringSame + (k to v)
            }
        }
    }
    val card = remember(trip, terms, clock, today, bringSame) {
        if (clock == null) null
        else MomentCard.of(trip, terms, clock, today) { a, b -> bringSame[BringLines.key(a, b)] }
    }
    val earlier = remember(trip, terms, clock, today) { if (clock == null) emptyList() else MomentCard.earlier(trip, terms, clock, today) }
    return MomentHost(card, bringSame, earlier, clock, today)
}

@Composable
internal fun rememberTripNext(f: Folder, trip: FolderTrip?, state: FolderState, terms: AgreementTerms.Result, clock: Instant?, ready: Boolean, today: LocalDate, answers: MutableState<Map<String, Boolean?>>): MomentHost =
    if (trip != null && clock != null && ready) rememberNextMoment(f, trip, state, terms, clock, today, answers) else MomentHost(null)

/** The terms cards of a trip folder, with the bring answers of one page visit. */
@Composable
internal fun TripTermsCards(trip: FolderTrip, terms: AgreementTerms.Result, today: LocalDate, same: Map<String, Boolean?>, asks: Boolean, onRow: (TermsView.Row) -> Unit, onAll: (AgreementTerms.Agreement) -> Unit, onAsk: () -> Unit, onStands: ((AgreementTerms.Agreement) -> Unit)? = null, onSource: ((Long) -> Unit)? = null) {
    terms.agreements.forEach { a ->
        val card = TermsView.card(a, a.kind, today, trip) { x, y -> same[BringLines.key(x, y)] }
        if (card.count > 0) TermsCardView(card, onRow = onRow, onAll = { onAll(a) }, onAsk = if (!asks) null else onAsk, onStands = onStands?.let { { it(a) } }, onSource = onSource)
    }
}

/** One place where the next card is drawn, with its own mark and the marks of every booking folded into it, and under it what of today is past. */
@Composable
internal fun MomentPart(folder: Folder, next: MomentHost, remind: FolderRemind?, state: FolderState, files: List<app.caboose.folders.FolderFile>, acts: TripActs, spot: PageSpot, away: Away, tickets: CardTickets? = null) {
    val ctx = LocalContext.current; val card = next.card; val clock = next.clock
    LaunchedEffect(card?.entryId, card?.role, clock) { if (folder.state == Folder.KEPT) AheadWatch.seen(ctx, card) }
    if (card != null) NextMomentCard(card, state, files, acts, spot.markCard(card.sources), if (!acts.open || clock == null || next.today == null || !card.closable(clock, next.today)) null else ({ closeMoment(folder.id, card, away) }), tickets = tickets)
    val visits = remember(remind, clock) { Ahead.missed(remind?.ahead.orEmpty(), ZonedDateTime.now()) }
    EarlierToday(next.earlier + visits, if (acts.open) { c -> closeMoment(folder.id, c, away) } else null)
}

/** The person says that the moment of [card] is done, with a way back. The words are as on the notice: "Picked up at 11:52". */
internal fun closeMoment(id: Long, card: MomentCard.Card, away: Away) =
    away("${card.closing} at ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))}") { w ->
        val e = FolderCare(w).close(id, card); { if (e != null) FolderCare(it).reopen(id, e) }
    }

/** What of today is past and nobody closed. It asks nothing: grey, and gone at midnight. */
@Composable
internal fun EarlierToday(cards: List<MomentCard.Card>, onClose: ((MomentCard.Card) -> Unit)?) {
    if (cards.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Stencil("Earlier today", color = C.text2)
        Panel { cards.forEachIndexed { i, c ->
            if (i > 0) Rule()
            val time = c.time ?: c.times.joinToString(" or "); val words = listOf(time, c.title).filter { it.isNotEmpty() }.joinToString(" ")
            val button: @Composable () -> Unit = { if (onClose != null) OutlineButton(c.closing, color = C.text2, spoken = "${c.closing}: ${c.title}") { onClose(c) } }
            if (bigText()) Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(words, style = T.body, color = C.text2); button() }
            else Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) { Text(words, style = T.body, color = C.text2, modifier = Modifier.weight(1f)); button() }
        } }
    }
}

/** As high as the highest button of its row, and as wide as its words. Without the width the row plans with the longest word alone and breaks the last button. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
internal fun FlowRowScope.evenButton() = Modifier.width(IntrinsicSize.Max).fillMaxRowHeight()

/** An appointment that is near, from the evening before. Its button comes with its day. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun VisitPanel(card: MomentCard.Card, today: LocalDate, onClose: () -> Unit) = Panel { Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(card.title + (if (card.day == today) " today" else " tomorrow") + (card.time?.let { " at $it" } ?: ""), style = T.bold, color = C.text)
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val way = rememberLeave(card, card.timed)
    LeaveLines(card, way, rememberNow())
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (card.directions.isNotBlank()) PrimaryButton("Directions", evenButton(), spoken = "Directions to ${card.placeLine}") { scope.launch { followTo(ctx, card); directions(ctx, card.directions, way.plan?.by) } }
    if (card.day == today) OutlineButton(card.closing, evenButton(), spoken = "${card.closing}: ${card.title}") { onClose() }
    }
} }
