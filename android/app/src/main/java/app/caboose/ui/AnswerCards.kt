package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.caboose.agent.ToolStep
import app.caboose.cards.FactCard
import app.caboose.cards.FactCards
import app.caboose.cards.FactRow
import app.caboose.data.AppLock
import java.time.LocalDateTime
import java.time.ZoneId

/** What a card can do on its place. [say] is a passing message, [ask] puts words above the text box, and [change] keeps a card that the person changed. It is null while the answer is still written. */
internal class CardActs(val say: (String) -> Unit, val ask: (String) -> Unit, val change: ((FactCard) -> Unit)?, /** The answer above the card. */ val said: String = "", /** Opens a mail, null where none can be opened. */ val mail: ((FactRow) -> Unit)? = null)

/** The events that the open chat took out of the calendar, which a list from before still has. */
internal val LocalGone = androidx.compose.runtime.compositionLocalOf<List<FactCards.Gone>> { emptyList() }

/** The cards that the app draws from what the tools of an answer returned, in the order of [placed]. See docs/design/answer-cards.md. */
@Composable
internal fun AnswerCards(steps: List<ToolStep>, placed: List<FactCards.Placed>, live: Boolean = false, say: (String) -> Unit, onAsk: (String) -> Unit, said: String = "", onMail: ((FactRow) -> Unit)? = null, onChange: ((Int, FactCard) -> Unit)? = null) {
    val ctx = LocalContext.current
    // The lock can be switched on while the chat is open.
    val locked = AppLock.revision.let { AppLock.applies(ctx) }
    val gone = LocalGone.current
    placed.forEach { p -> key(p.id) {
        val at = p.id.toInt(); val s = steps.getOrNull(at); val c = remember(s?.card, locked, gone) { s?.card?.let { FactCards.seen(FactCards.marked(it, gone), locked) } }
        val acts = CardActs(say, onAsk, onChange?.let { f -> { x -> f(at, x) } }, said, onMail)
        if (c == null) s?.weather?.let { WeatherCardView(it, steps, live = live) } else FactCardView(c, p.open, acts)
    } }
}

@Composable
private fun FactCardView(c: FactCard, open: Boolean, acts: CardActs) {
    when (c.kind) {
        FactCard.REMINDER -> ReminderCard(c, acts)
        FactCard.DAY -> CardFrame(c, open) { DayRows(c, acts) }
        FactCard.BOOKING -> BookingCard(c, open, acts)
        FactCard.CONTACTS -> CardFrame(c, open) { ContactRows(c) }
        FactCard.MAILS -> CardFrame(c, open) { FoundMails(c, acts) }
        FactCard.WATCH -> app.caboose.shop.WatchCard(c, acts)
        FactCard.PLACE -> CardFrame(c, open) { PlaceRows(c) }
        // A card of a later version. The words above it still answer.
        else -> {}
    }
}

/** The clock of the phone when the card is drawn. */
@Composable
internal fun rememberClock(c: FactCard): LocalDateTime = remember(c) { LocalDateTime.now() }

@Composable
internal fun Modifier.cardBox() = this.fillMaxWidth().clip(CardShape).background(C.surface).border(1.dp, C.edge, CardShape)

/** The line over the rows and the rows. Folded it is only that line, which opens. A card that began open has nothing to fold. */
@Composable
internal fun CardFrame(c: FactCard, open: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val now = rememberClock(c); val zone = ZoneId.systemDefault()
    val head = FactCards.head(c, now); val of = FactCards.asOf(c, now, zone); val said = FactCards.sentence(c, now, zone)
    var shown by rememberSaveable(c.at, open) { mutableStateOf(open) }
    Column(Modifier.testTag("card-${c.kind}").cardBox()) {
        if (open) Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 6.dp).clearAndSetSemantics { contentDescription = said }) {
            Text(head, style = T.bold, color = C.text); if (of.isNotEmpty()) Text(of, style = T.small, color = C.text2)
        } else Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(CardShape).clickable(role = Role.Button) { shown = !shown }.padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = said; stateDescription = if (shown) "Expanded" else "Collapsed" }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clearAndSetSemantics {}) { Text(head, style = T.bold, color = C.text, maxLines = upTo(2), overflow = TextOverflow.Ellipsis); if (of.isNotEmpty()) Text(of, style = T.small, color = C.text2) }
            Icon(if (shown) Ic.Down else Ic.Chevron, null, Modifier.size(18.dp), tint = C.text2)
        }
        if (shown) content()
    }
}

/** One line of a card: when, what, and more about it. At large text the time stands above. [onClick] is null for a row that opens nothing. */
@Composable
internal fun CardRow(time: String, text: String, sub: String, quiet: Boolean = false, rule: Boolean = true, onClick: (() -> Unit)?) {
    if (rule) Rule()
    val big = bigText()
    val words = @Composable { m: Modifier -> Column(m) { Text(text, style = if (quiet) T.small else T.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = if (quiet) C.text2 else C.text); if (sub.isNotBlank()) Text(sub, style = T.small, color = C.text2) } }
    val at = @Composable { m: Modifier -> if (time.isNotEmpty()) Text(time, style = T.small, color = C.text2, modifier = m) }
    Row((if (onClick == null) Modifier else Modifier.focusRing(CardShape).clickable(role = Role.Button, onClick = onClick)).fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = if (quiet) 0.dp else 8.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (big) Column(Modifier.weight(1f)) { at(Modifier); words(Modifier) } else { at(Modifier.width(TIME)); words(Modifier.weight(1f)) }
        if (onClick != null) Icon(Ic.Chevron, null, Modifier.size(18.dp), tint = C.text3)
    }
}
private val TIME = 104.dp

/** The first rows, and all of them on a tap. */
@Composable
internal fun <X> Few(c: FactCard, all: List<X>, /** The way to those that the card does not have. */ more: (@Composable () -> Unit)? = null, row: @Composable (Int, X) -> Unit) {
    var whole by rememberSaveable(c.at) { mutableStateOf(false) }
    (if (whole || all.size <= FactCards.FEW + 1) all else all.take(FactCards.FEW)).forEachIndexed { i, x -> row(i, x) }
    if (!whole && all.size > FactCards.FEW + 1) { Rule(); Box(Modifier.padding(horizontal = 6.dp)) { TextAction(FactCards.moreWords(all.size - FactCards.FEW), C.text) { whole = true } } }
    if ((whole || all.size <= FactCards.FEW + 1) && c.more > 0) { Rule(); Text("${c.more} more are not shown.", style = T.small, color = C.text2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)); more?.let { Box(Modifier.padding(horizontal = 6.dp)) { it() } } }
}
