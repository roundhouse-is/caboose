package app.caboose.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.caboose.bills.BillSay
import app.caboose.bills.BillTyped
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Message
import app.caboose.folders.BillLink
import app.caboose.folders.PrivatePapers
import app.caboose.letters.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime

/** A date the card asks the person to type. */
@Serializable
private sealed interface LetterAsk {
    @Serializable data class Day(val item: LetterItem) : LetterAsk
    @Serializable data class Money(val item: LetterItem) : LetterAsk
    @Serializable data object Dated : LetterAsk
    @Serializable data object Land : LetterAsk
    companion object { val saver = Saver<LetterAsk?, String>({ it?.let { a -> Json.encodeToString<LetterAsk>(a) } }, { Json.decodeFromString<LetterAsk>(it) }) }
}

/** The pages on view, and whether they are in a health folder. Private ones are under the lock as well, see [PagesViewer]. */
private class LetterPages(val files: List<File>, val health: Boolean, val medical: Boolean)

/** The card of a letter: what it wants, by when, and what comes next. The app draws it from words that it found on the paper itself. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LetterCardRow(m: Message, desk: LetterDesk, bills: BillDesk, temporary: Boolean) {
    val n = remember(m.content) { LetterNote.of(m) } ?: return
    val l = n.letter; val ctx = LocalContext.current; val now = remember(m.content) { LocalDateTime.now() }; val today = now.toLocalDate()
    var ask by rememberSaveable(m.id, stateSaver = LetterAsk.saver) { mutableStateOf<LetterAsk?>(null) }
    var open by rememberSaveable(m.id) { mutableStateOf(false) }
    val notices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { desk.remind(m) }
    fun remind() { if (android.os.Build.VERSION.SDK_INT >= 33 && !app.caboose.work.Notif.canPost(ctx)) notices.launch(Manifest.permission.POST_NOTIFICATIONS) else desk.remind(m) }
    // The pages that the card was made from. A letter in a health folder opens only after the lock, and closes when the lock shuts.
    val scope = rememberCoroutineScope()
    val there by produceState(false, m.mediaPath, n.files) { value = withContext(Dispatchers.IO) { LetterRun.files(m, n).isNotEmpty() } }
    var pages by remember(m.id) { mutableStateOf<LetterPages?>(null) }
    // The unlock that the pages were opened in, null when they are shut. It outlives a turn of the phone, and the pages with it, but not that unlock.
    var shows by rememberSaveable(m.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(m.id) {
        if (shows == null || pages != null) return@LaunchedEffect
        val files = withContext(Dispatchers.IO) { LetterRun.files(m, n) }; val medical = BillLink.medical(ctx, n.medical, BillLink.card(n), files); val covered = LetterRun.covered(ctx, n) || files.any { PrivatePapers.asks(ctx, it, medical) }
        if (files.isEmpty() || covered && (AppLock.shut(ctx) || shows != AppLock.openedAt)) shows = null else pages = LetterPages(files, LetterRun.covered(ctx, n), medical)
    }
    fun show(p: LetterPages?) { pages = p; shows = p?.let { AppLock.openedAt } }
    fun showLetter() { scope.launch {
        val files = withContext(Dispatchers.IO) { LetterRun.files(m, n) }; val health = LetterRun.covered(ctx, n); val medical = BillLink.medical(ctx, n.medical, BillLink.card(n), files); val covered = health || files.any { PrivatePapers.asks(ctx, it, medical) }
        if (files.isEmpty()) bills.tell("The paper is no longer on this phone.") else AppLockUi.unlocked(ctx, covered, if (health) app.caboose.folders.HealthWords.LOCK_REASON else PrivateWords.UNLOCK) { show(LetterPages(files, health, medical)) }
    } }
    pages?.let { p -> PagesViewer(p.files, "The letter", p.health, private = true, medical = p.medical) { show(null) } }
    val done = n.doneOn != null; val main = l.main(today); val rest = l.rest(today)
    // With one thing to do its end is the end of the letter.
    val several = l.items.count { it.open } + (if (l.owes && l.todo.none { it.label == "pay" }) 1 else 0) > 1

    Column(Modifier.fillMaxWidth().padding(start = gutter()).clip(CardShape).background(C.surface).border(2.dp, if (done) C.green else C.edge, CardShape).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (l.sender.isNotEmpty()) Text(l.sender, style = T.small, color = C.text2)
        PaperHead(if (done) LetterSay.ended(l, today) else LetterSay.title(l, today))
        if (done) {
            PaperLine("Done on ${BillSay.date(n.doneOn!!, today)}. Nothing more reminds you of it.", C.green)
            Box(Modifier.offset(x = (-8).dp)) { TextAction("Not done after all", C.text2) { desk.undone(m) } }
            return@Column
        }
        main?.let { Item(l, it, today, first = true, several, desk, m) { ask = it } }
        if (l.says.isNotEmpty() && l.asked.none { it.doubt == LetterItem.COMPARE && it.confirmed }) Text(l.says, style = T.body, color = C.text)
        l.items.filter { it.kind == LetterItem.MONEY }.forEach { i ->
            if (i.sure) {
                Text(LetterSay.amount(i), style = T.body, color = C.text)
                if (i.confirmed && i.doubt == LetterItem.COMPARE) FlowRowOf { TextAction("Change amount", C.text2, "Change amount: ${LetterSay.amount(i)}") { desk.fix(m) { it.unsure(i) } } }
            } else Doubt(i, if (i.value.isEmpty()) "" else LetterSay.amount(i), m, desk) { ask = LetterAsk.Money(i) }
        }
        rest.forEach { Item(l, it, today, first = false, several, desk, m) { ask = it } }
        l.done.forEach { i -> PaperLine("Done: ${LetterSay.what(i)}", C.green); FlowRowOf { TextAction("Not done after all", C.text2, "Not done after all: ${LetterSay.what(i)}") { desk.undone(m, i) } } }
        if (LetterSay.asksLand(l)) {
            Text("Which country is this letter from? It gives ${l.items.first { it.period.isNotEmpty() }.period} and no day, and the rules for counting differ.", style = T.bold, color = C.text)
            Lands { desk.fix(m) { x -> x.from(it) } }
        }
        val named = l.items.filter { it.kind == LetterItem.DAY }
        if (named.isNotEmpty()) Quoted("Also on the letter: " + named.joinToString(", ") { LetterSay.day(it.day!!, today) }, named.joinToString("\n") { "\"${it.quote}\"" })
        l.contacts.forEach { i -> if (i.sure) Text(LetterSay.contact(i), style = T.small, color = C.text) else if (i.doubt == LetterItem.NEW) Fresh(i, desk, m) else Doubt(i, LetterSay.contact(i), m, desk) {} }
        if (l.talks) PaperLine(LetterSay.TALKS, C.amber)
        if (l.cut) PaperLine(LetterSay.CUT, C.amber)

        // The one that brings the letter to an end comes first. The others are small.
        val days = l.days.filter { it.day!! >= today }
        val steps = buildList<Pair<String, () -> Unit>> {
            if (l.canPay(n.pays)) add("Pay it" to { bills.pay(m, n) })
            if (LetterSteps.answers(l)) add("Write an answer" to { desk.answer(m, n) })
            if (days.isNotEmpty()) add((if (days.size == 1) "Put it into the calendar" else "Put ${days.size} days into the calendar") to { desk.calendar(m, n) })
        }
        steps.firstOrNull()?.let { (t, f) -> PrimaryButton(t, Modifier.fillMaxWidth(), onClick = f) }
        steps.drop(1).forEach { (t, f) -> OutlineButton(t, Modifier.fillMaxWidth(), onClick = f) }

        // One that was deleted in the Timetable is not promised here.
        val times by produceState(emptyList<Long>(), n.reminders) { value = if (n.reminders.isEmpty()) emptyList() else AppDb.get(ctx).let { db -> n.reminders.mapNotNull { db.reminders().one(it.id)?.takeIf { r -> r.shownAt == 0L }?.at } } }
        if (times.isNotEmpty()) Text("Reminders: " + LetterSay.list(times.sorted()) { BillSay.date(java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString(), today) } + ".", style = T.small, color = C.text2)
        if (n.kept) Text("Kept in its folder.", style = T.small, color = C.text2)
        val folder by produceState("", n.folder) { value = if (n.folder == 0L) "" else AppDb.get(ctx).folders().one(n.folder)?.shown.orEmpty() }
        FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!temporary && times.isEmpty() && LetterSteps.plan(l, now).isNotEmpty()) TextAction("Remind me", C.text) { remind() }
            if (!temporary && folder.isNotEmpty() && !n.kept) TextAction("Keep in \"$folder\"", C.text) { desk.keep(m) }
            if (l.wants || times.isNotEmpty()) TextAction(if (several) "All done" else "Done", C.text) { desk.done(m) }
            if (there) TextAction("Show the letter", C.text) { showLetter() }
            if (!open) TextAction("How this was read", C.text2) { open = true }
        }
        if (open) Text(how(l), style = T.small, color = C.text2)
        Text(LetterSay.CARE, style = T.small, color = C.text2)
    }

    when (val a = ask) {
        is LetterAsk.Day -> PaperTyped("due", "The day on the letter", a.item.day?.let(::typed).orEmpty(), { ask = null }) { v -> if (v.isNotEmpty()) desk.fix(m) { it.right(a.item, v + a.item.value.drop(10)) }; ask = null }
        is LetterAsk.Money -> PaperTyped("amount", "The amount on the letter", "", { ask = null }) { v -> if (v.isNotEmpty()) desk.fix(m) { it.right(a.item, v + LetterSums.currencyIn(a.item.quote)?.let { c -> " $c" }.orEmpty()) }; ask = null }
        LetterAsk.Dated -> PaperTyped("due", "The date of the letter", l.date.takeIf { it.isNotEmpty() }?.let { typed(LocalDate.parse(it)) }.orEmpty(), { ask = null }) { v -> if (v.isNotEmpty()) desk.fix(m) { it.dated(v) }; ask = null }
        LetterAsk.Land -> PaperSheet({ ask = null }) { PaperHead("Which country is this letter from?"); Lands { c -> desk.fix(m) { it.from(c) }; ask = null } }
        null -> {}
    }
}

private fun typed(d: LocalDate) = "%02d.%02d.%d".format(d.dayOfMonth, d.monthValue, d.year)

private fun how(l: Letter) = "The words were read on this phone. Your server said what they mean, and Caboose looked for every day, amount and number in the words of the letter." +
    (if (l.date.isEmpty()) "" else " The letter is dated ${typed(LocalDate.parse(l.date))}.") + (if (l.countryBy == Letter.PAPER) " It is from ${LetterSay.land(l.country)}." else "")

@Composable private fun Lands(onPick: (String) -> Unit) {
    LetterDays.rules.forEach { PaperChoice(LetterSay.land(it.country), "") { onPick(it.country) } }
    PaperChoice("Another country", "No day is counted") { onPick("ZZ") }
}

/** A step or an appointment with its day, and the sentence it stands in. */
@Composable
private fun ColumnScope.Item(l: Letter, i: LetterItem, today: LocalDate, first: Boolean, several: Boolean, desk: LetterDesk, m: Message, ask: (LetterAsk) -> Unit) {
    val by = LetterSay.by(i, today)
    if (!i.sure) { Doubt(i, listOfNotNull(LetterSay.name(i).takeIf { !first }, by, i.period.takeIf { it.isNotEmpty() && by == null }).joinToString(". "), m, desk) { ask(LetterAsk.Day(i)) }; return }
    Quoted(if (first) "" else LetterSay.name(i), "\"${i.quote}\"", by, big = first)
    if (i.place.isNotEmpty()) Text(i.place, style = T.body, color = C.text)
    if (i.counted) Text(LetterSay.rule(l, i), style = T.small, color = C.text2)
    val why = LetterSay.open(l, i); why?.let { PaperLine(it, C.amber) }; val undated = why != null && l.date.isEmpty() && LetterDays.rule(l.country) != null
    if (several || i.counted || undated) FlowRowOf {
        if (several) TextAction("Done", C.text, "Done: ${LetterSay.what(i)}") { desk.done(m, i) }
        if (i.counted && l.countryBy != Letter.PAPER) TextAction("Another country", C.text) { ask(LetterAsk.Land) }
        if (i.counted) TextAction("Another date", C.text) { ask(LetterAsk.Dated) }
        if (undated) TextAction("Type the date of the letter", C.text) { ask(LetterAsk.Dated) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun FlowRowOf(content: @Composable () -> Unit) = FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

/** Words with the sentence they come from under them. A long sentence is cut until it is tapped. */
@Composable
private fun Quoted(words: String, quote: String, by: String? = null, big: Boolean = false) {
    var whole by remember(quote) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().focusRing(CardShape).clickable(role = Role.Button, onClickLabel = if (whole) "Show less of the letter" else "Show the whole sentence") { whole = !whole }.semantics(mergeDescendants = true) {}.heightIn(min = 48.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (words.isNotEmpty()) Text(words, style = T.bold, color = C.text)
        by?.let { Text(it, style = if (big) T.bold.copy(fontSize = T.bold.fontSize * 1.15f, lineHeight = T.bold.lineHeight * 1.15f) else T.body, color = C.text) }
        Text(quote, style = T.small, color = C.text2, maxLines = if (whole) Int.MAX_VALUE else if (bigText()) 8 else 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** What does not agree with the words of the letter, with the sentence to compare it with. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Doubt(i: LetterItem, what: String, m: Message, desk: LetterDesk, onType: () -> Unit) = Amber {
    if (what.isNotEmpty()) Text(what, style = T.bold, color = C.text)
    Text(LetterSay.doubt(i), style = T.small, color = C.text)
    val from = remember(i) { LetterSteps.options(i) }
    from.forEach { v ->
        val label = LetterSay.option(i, v, LocalDate.now())
        OutlineButton(if (i.kind == LetterItem.MONEY && from.size == 1) "Confirm $label" else label, Modifier.fillMaxWidth()) { desk.fix(m) { it.right(i, v) } }
    }
    if (i.value in from) return@Amber
    val dated = i.kind == LetterItem.DO || i.kind == LetterItem.MAY || i.kind == LetterItem.APPOINTMENT
    FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!(i.kind == LetterItem.MONEY && i.value.isEmpty())) TextAction("It is right", C.text) { desk.fix(m) { it.right(i).let { n -> n.copy(letter = LetterCheck.counted(n.letter)) } } }
        if (i.kind == LetterItem.MONEY && from.isEmpty()) TextAction("Type the amount", C.text, onType)
        if (dated) TextAction("Type the day", C.text, onType)
    }
}

/** A contact that was not there before, see docs/design/dossiers.md. */
@Composable
private fun Fresh(i: LetterItem, desk: LetterDesk, m: Message) = Amber {
    Text(LetterSay.contact(i), style = T.bold, color = C.text)
    Text(LetterSay.fresh(i), style = T.small, color = C.text)
    FlowRowOf { TextAction("I checked it", C.text) { desk.fix(m) { it.right(i) } } }
}

@Composable private fun Amber(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(CardShape).background(C.amberBg).border(2.dp, C.amber, CardShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
