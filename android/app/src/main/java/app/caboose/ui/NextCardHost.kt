package app.caboose.ui

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import app.caboose.calendar.BringLines
import app.caboose.calendar.MomentCard
import app.caboose.folders.AgreementTerms
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderState
import app.caboose.folders.FolderTrip
import app.caboose.folders.TermsView
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.LocalDate

/** The next booking card and the bring answers that joined its lines. */
internal data class MomentHost(val card: MomentCard.Card?, val same: Map<String, Boolean?> = emptyMap())

/** The next booking card of a trip, worked out from main's folded trip and the bring answers of the decision model. */
@Composable
internal fun rememberNextMoment(f: Folder, trip: FolderTrip, state: FolderState, terms: AgreementTerms.Result, clock: Instant?, today: LocalDate): MomentHost {
    val ctx = LocalContext.current
    val bringLines = remember(terms) {
        terms.agreements.flatMap { a -> a.effective.filter { it.fact.topic == "bring" }.map { it.fact.summary.trim() } }
            .filter { it.isNotEmpty() }.distinct().sorted()
    }
    var bringSame by remember(f.id) { mutableStateOf(emptyMap<String, Boolean?>()) }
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
    return MomentHost(card, bringSame)
}

@Composable
internal fun rememberTripNext(f: Folder, trip: FolderTrip?, state: FolderState, terms: AgreementTerms.Result, clock: Instant?, ready: Boolean, today: LocalDate): MomentHost =
    if (trip != null && clock != null && ready) rememberNextMoment(f, trip, state, terms, clock, today) else MomentHost(null)

/** The terms cards of a trip folder, with the bring answers of one page visit. */
@Composable
internal fun TripTermsCards(trip: FolderTrip, terms: AgreementTerms.Result, today: LocalDate, same: Map<String, Boolean?>, asks: Boolean, onRow: (TermsView.Row) -> Unit, onAll: (AgreementTerms.Agreement) -> Unit, onAsk: () -> Unit) {
    terms.agreements.forEach { a ->
        val card = TermsView.card(a, a.kind, today, trip) { x, y -> same[BringLines.key(x, y)] }
        if (card.count > 0) TermsCardView(card, onRow = onRow, onAll = { onAll(a) }, onAsk = if (!asks) null else onAsk)
    }
}

/** One place where the next card is drawn, with its own mark and the marks of every booking folded into it. */
@Composable
internal fun ShowNextMoment(folder: Folder, card: MomentCard.Card, state: FolderState, files: List<app.caboose.folders.FolderFile>, acts: TripActs, spot: PageSpot) =
    NextMomentCard(folder, card, state, files, acts, spot.markCard(card.sources))
