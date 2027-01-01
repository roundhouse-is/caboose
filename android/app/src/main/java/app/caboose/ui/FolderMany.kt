package app.caboose.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.caboose.folders.*
import app.caboose.folders.Conversations.Thread
import app.caboose.mail.MailBody
import app.caboose.mail.MailFiles
import app.caboose.share.DocFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The words for a folder with many mails, see `docs/design/folder-many.md`. */
internal object ManyWords {
    private fun nbDay(ms: Long, now: Long = System.currentTimeMillis()): String = FolderWords.day(ms, now).replace(' ', '\u00A0')
    /** "Last mail 14 December, from Kestrel Laptops. 31 mails, 2 papers." */
    fun facts(threads: List<Thread>, papers: Int, now: Long = System.currentTimeMillis(), hasMail: Boolean = true, omitDate: Boolean = false): String {
        val last = threads.flatMap { it.people }.maxByOrNull { it.at }
        val mails = threads.sumOf { it.mails.size }
        if (mails == 0 && papers == 0 && !hasMail) return ""
        if (mails == 0) return if (papers == 0) "0 mails." else if (papers == 1) "1 paper." else "$papers papers."
        val papersPart = if (papers > 0) (if (papers == 1) ", 1 paper" else ", $papers papers") else ""
        if (omitDate && last != null) {
            return "${if (last.own) "From you" else "From ${FolderWords.from(last)}"} \u00B7 ${FolderWords.mails(mails)}$papersPart."
        }
        return buildString {
            if (last != null) append("Last mail ${nbDay(last.at, now)}, ${if (last.own) "from you" else "from ${FolderWords.from(last)}"}. ")
            append(FolderWords.mails(mails))
            append(papersPart)
            append('.')
        }
    }
    /** "You and Kestrel Laptops", or "You, Kestrel Laptops and 2 more". */
    fun who(t: Thread): String {
        val l = t.people.ifEmpty { t.mails }.map(FolderWords::from).distinct().sortedBy { it != "You" }
        return when (l.size) { 1 -> l[0]; 2 -> "${l[0]} and ${l[1]}"; else -> "${l[0]}, ${l[1]} and ${l.size - 2} more" }
    }
    fun count(t: Thread): String = listOfNotNull(FolderWords.mails(t.people.size).takeIf { t.people.isNotEmpty() }, t.auto.takeIf { it > 0 }?.let { if (it == 1) "1 automatic reply" else "$it automatic replies" }).joinToString(", ")
    const val NO_TEXT = "No text of its own"
    /**
     * The start of what [m] says itself, without the history it carries or the sender its first words repeat, as one preview that is cut at a word.
     * A mail that says nothing itself is told by its papers among [mails], or by [NO_TEXT].
     */
    fun opening(m: FolderMail, earlier: List<FolderMail>, mails: List<FolderMail> = emptyList()): String {
        val own = MailBody.own(m.text, earlier.map { it.text })
        if (own.isEmpty()) return mails.filter { it.isPaper && it.part == m.id && it.place != FolderMail.OUT }.mapNotNull { p -> p.subject.ifBlank { null } }.distinct().joinToString(", ").ifEmpty { NO_TEXT }
        val text = preview(own)
        val name = FolderWords.from(m).trim()
        if (name.isEmpty() || !text.startsWith(name, ignoreCase = true)) return text
        val rest = text.substring(name.length)
        if (rest.isEmpty() || rest.first() !in ",.:;-") return text
        val words = name.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()
        var kept = rest.trimStart { it.isWhitespace() || it in ",.:;-" }
        while (kept.isNotEmpty()) {
            val end = kept.indexOfFirst { !it.isLetterOrDigit() && it != '\'' && it != '-' }
            if (end <= 0) break
            val word = kept.substring(0, end)
            if (word.lowercase() !in words) break
            kept = kept.substring(end).trimStart { it.isWhitespace() || it in ",.:;-" }
        }
        return kept.ifEmpty { text }
    }
    /** The first paragraph of [own] without its quoted lines, in at most 120 signs, cut at the last space before that and ended with an ellipsis. A word of more than 30 signs, such as a web address, is left out. Shared cases are in `mail-view.json`. */
    fun preview(own: String): String {
        val first = own.lineSequence().map { it.trim() }.dropWhile { it.isEmpty() }.takeWhile { it.isNotEmpty() }.filter { !it.startsWith(">") }.joinToString(" ")
        val said = first.split(Regex("\\s+")).filter { it.isNotEmpty() && it.length <= 30 }.joinToString(" ")
        if (said.length <= 120) return said
        val head = said.take(120)
        return (if (said[120] == ' ') head else head.substringBeforeLast(' ', head)).trimEnd() + "\u2026"
    }
    private val fileExts = Regex("""\.(pdf|jpe?g|png|webp|heic|pkpass)$""", RegexOption.IGNORE_CASE)
    private fun displayName(s: String): String = s.replace(fileExts, "")
    /** What leads a paper: its name when it says something, else its kind and where it is from. */
    fun title(g: FolderPapers.Group): String {
        val p = g.speaker; val k = g.file?.let { kind(g, it) } ?: "Paper"
        FolderPapers.title(p)?.let { return it }
        if (p.isPaper && p.paper == FolderMail.SHARED) return "Paper you added on " + FolderTrip.dayShort(java.time.Instant.ofEpochMilli(p.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate())
        return if (FolderPapers.named(p.subject) || p.paper != FolderMail.ATTACHED) displayName(p.subject).ifBlank { k } else if (p.own) "$k you sent" else "$k from ${FolderWords.from(p)}"
    }
    /** A PDF that the camera made is a scan. */
    private fun kind(g: FolderPapers.Group, f: FolderFile) = if (g.speaker.paper == FolderMail.CAMERA && f.mime == FolderFile.PDF) PaperLook.SCAN else kind(f)
    /** The name when the title is not the name, else the kind, then the pages once they are known, and the size. */
    fun detail(g: FolderPapers.Group, pages: Int? = null): String {
        val f = g.file; val page = g.speaker; val name = page.subject
        // A picture that the look found to be a thing, unsure, a screen or a label says its own sentence instead of a file name.
        if (page.photoKind in setOf(app.caboose.scan.PictureLook.THING, app.caboose.scan.PictureLook.UNSURE, app.caboose.scan.PictureLook.SCREEN, app.caboose.scan.PictureLook.LABEL)) return ""
        val shown = name.isNotBlank() && title(g) != displayName(name)
        if (f == null) return if (shown) name else ""
        // A picture's kind and size tell a person nothing, so a picture says only its name.
        if (kind(g, f) == "Picture") return if (shown) name else ""
        return PaperLook.detail(name.takeIf { shown }, kind(g, f), pages, MailFiles.size(f.size))
    }
    /**
     * Up to two sure numbers to quote, the case first. They stand in the summary and nowhere else on the page. An account is never one: it
     * decides nothing in a list, and it is checked where it is paid.
     */
    /** The numbers on top, as the row kind `note` shows them, see [app.caboose.folders.RowKinds.key]. */
    fun key(numbers: List<FolderEntry>): List<FolderEntry> = app.caboose.folders.RowKinds.key(numbers)
    fun from(g: FolderPapers.Group): String = if (g.mails <= 1) PaperWords.from(g.latest) else "In ${g.mails} mails, ${nbDay(g.first.at)} to ${nbDay(g.latest.at)}"
}

/** The panel on top: where it stands, the numbers to quote, and the facts that the rows give. Nothing in it is written for it. */
@Composable
internal fun Summary(said: String?, numbers: List<FolderEntry>, threads: List<Thread>, papers: Int, reading: Boolean, hasMail: Boolean = true, fix: ((FolderEntry) -> Unit)?, sure: ((FolderEntry) -> Unit)? = null) {
    val factsText = if (hasMail || threads.isNotEmpty() || papers > 0) ManyWords.facts(threads, papers, hasMail = hasMail, omitDate = said?.startsWith("The last mail came on ") == true) else ""
    val warned = app.caboose.folders.RowKinds.warned(numbers)
    val warnings = warned.mapNotNull(app.caboose.folders.RowKinds::warning)
    if (said.isNullOrBlank() && numbers.isEmpty() && warnings.isEmpty() && factsText.isEmpty() && !reading) return
    val ctx = LocalContext.current
    Part("Where it stands") {
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!said.isNullOrBlank()) Text(said, style = T.body.copy(fontSize = 19.sp, lineHeight = 26.sp), color = C.text)
        // A field shown only when it is wrong: it comes before the numbers, as the thing to check first.
        // Each with what to do and the person's word that it is right, which their rows below do not repeat.
        warned.forEach { e ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(app.caboose.folders.RowKinds.warning(e) ?: return@Column, style = T.bold, color = C.amberText)
                Text("${FolderWords.label(e)} ${e.value}", style = T.body, color = C.text)
                Text(app.caboose.folders.RowKinds.CHECK, style = T.body, color = C.text)
                if (sure != null) OutlineButton("This is right", Modifier.padding(top = 4.dp), spoken = "This is right: ${FolderWords.label(e)} ${e.value}") { sure(e) }
            }
        }
        val key = ManyWords.key(numbers)
        if (key.isNotEmpty()) {
            val drawBox: @Composable (FolderEntry, Modifier) -> Unit = { e, mod ->
                val label = FolderWords.label(e)
                // Every chip uses the same rounded box, border and padding whatever the value's length.
                val shape = RoundedCornerShape(10.dp)
                Box(mod.heightIn(min = 48.dp).clip(shape).border(2.dp, C.edge, shape).focusRing(shape)
                    // A number on top is in no list, so its chip is where it is put right, as the menu of a row does.
                    .combinedClickable(onClickLabel = "copy", role = Role.Button, onLongClickLabel = if (fix != null) "correct it" else null, onLongClick = fix?.let { { it(e) } }) { copyText(ctx, e.value) }.padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                    Text(buildAnnotatedString { append("$label "); pushStyle(SpanStyle(fontWeight = FontWeight.Bold)); append(e.value); pop() }, style = T.body, color = C.text)
                }
            }
            if (bigText()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                key.forEach { e -> drawBox(e, Modifier.fillMaxWidth()) }
            } else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                key.forEach { e -> drawBox(e, Modifier) }
            }
        }
        if (factsText.isNotEmpty() && factsText != said) Text(factsText, style = T.body, color = C.text2)
        if (reading) Text("Caboose is still reading these mails.", style = T.body, color = C.text2)
    }
    }
}

/** The mails as conversations, one row each. */
@Composable
internal fun ThreadsPart(threads: List<Thread>, open: Boolean, onOpen: (Thread) -> Unit, /** The last visit, 0 for none. */ since: Long = 0, /** Mails of a medical bill while the lock is shut, with its name. */ locked: Map<Long, String> = emptyMap(), shortDates: Boolean = false, mailLine: ((FolderMail) -> String)? = null, papers: List<FolderMail> = emptyList(), onMove: ((Thread) -> Unit)? = null, onAgain: ((FolderMail) -> Unit)? = null,
    picking: Boolean = false, isPicked: (Thread) -> Boolean = { false }, onPick: ((Thread) -> Unit)? = null, onSelect: ((Thread) -> Unit)? = null, onOut: (Thread) -> Unit) {
    if (threads.isEmpty()) return
    Part("Mails") { Some(threads, 3, whole = true) { t ->
        val bill = t.mails.firstNotNullOfOrNull { locked[it.id] }
        val row: @Composable (Modifier) -> Unit = { m -> ThreadLines(t, m.opens("open this conversation") { onOpen(t) }, shortDates, mailLine, bill, FolderState.fresh(t.mails, since).size, papers) }
        if (picking && onPick != null) {
            val selected = isPicked(t)
            Row(Modifier.fillMaxWidth().background(if (selected) C.surface2 else Color.Transparent).clickable(role = Role.Checkbox) { onPick(t) }, verticalAlignment = Alignment.CenterVertically) {
                PickTick(selected) { onPick(t) }
                ThreadLines(t, Modifier.weight(1f).padding(vertical = 10.dp), shortDates, mailLine, bill, FolderState.fresh(t.mails, since).size, papers)
            }
        } else {
            val actions = buildList {
                if (open) add(MsgAction("Not this", note = if (t.mails.size == 1) "Takes out the mail, its dates and amounts. You can undo." else "Takes out ${t.mails.size} mails, their dates and amounts. You can undo.") { onOut(t) })
                // A mail that gave no bill can be read again, with the newest reading, also in a thread of several mails.
                val again = if (open && onAgain != null && mailLine != null) t.mails.lastOrNull { mailLine(it) == BillMail.NO_BILL } else null
                val askAgain = onAgain
                if (again != null && askAgain != null) add(MsgAction("Read it again", note = "Asks your server to read this mail once more") { askAgain(again) })
                if (onMove != null) add(MsgAction("Move to another folder", note = "Moves it, its dates and amounts to the folder you pick") { onMove(t) })
                if (onSelect != null) add(MsgAction("Select", note = "Pick some to move together") { onSelect(t) })
            }
            if (actions.isEmpty()) row(Modifier)
            else WithMenu(actions, "More for the conversation ${bill ?: t.subject}", row)
        }
    } }
}

private val shortMailDayFmt = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
private val shortMailYearFmt = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)

internal fun shortMailDay(ms: Long, now: Long = System.currentTimeMillis()): String {
    val zone = java.time.ZoneId.systemDefault()
    val d = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    val t = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return d.format(if (d.year == t.year) shortMailDayFmt else shortMailYearFmt)
}

@Composable
private fun ThreadLines(t: Thread, modifier: Modifier, shortDates: Boolean = false, mailLine: ((FolderMail) -> String)? = null, locked: String? = null, /** How many of its mails came since the last visit. */ fresh: Int = 0, papers: List<FolderMail> = emptyList()) = Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    if (locked != null) { Text(locked, style = T.bold, color = C.text); return@Column }
    val date = if (shortDates) shortMailDay(t.latest.at) else FolderWords.day(t.latest.at)
    Text(t.subject.ifBlank { "No subject" }, style = T.bold, color = C.text)
    if (fresh > 0) NewLine(FolderShelfRules.newMails(fresh))
    Text(listOf(ManyWords.who(t), ManyWords.count(t).takeIf { t.mails.size > 1 }, date.replace(' ', '\u00A0')).filterNotNull().joinToString(", "), style = T.small, color = C.text2)
    val first = if (mailLine != null) mailLine(t.latest) else if (t.latest.why == FolderMail.UNREADABLE) "" else remember(t.latest.id, t.mails.size, papers.size) { ManyWords.opening(t.latest, t.mails.filter { it.at < t.latest.at }, papers) }
    if (first.isNotEmpty()) Text(if (mailLine != null) glue(first) else first, style = T.body, color = C.text2)
}

/** Every paper once, with how many mails it came with. */
@Composable
internal fun PaperGroupsPart(groups: List<FolderPapers.Group>, missing: Int, acts: PaperActs, look: (() -> Unit)? = null,
    billLine: ((FolderMail) -> String)? = null, billAgain: ((FolderMail) -> Unit)? = null, say: (suspend (String) -> Unit)? = null) {
    if (groups.isEmpty() && missing == 0) return
    // The paper in view, by the id of its newest row, so that it stays the same one when a paper comes or goes.
    var viewing by rememberSaveable { mutableStateOf<Long?>(null) }
    val here = LocalContext.current
    fun medical(g: FolderPapers.Group) = g.rows.any { it.id in acts.medical }
    fun view(g: FolderPapers.Group) = AppLockUi.unlocked(here, medical(g), PrivateWords.UNLOCK) { viewing = g.latest.id }
    groups.firstOrNull { it.latest.id == viewing }?.let { g ->
        // From a paper without the lock a swipe goes past those that are under it.
        val l = if (medical(g)) groups else groups.filterNot(::medical)
        AppLockUi.UnderLock(medical(g), { viewing = null }) { PaperViewer(l, l.indexOf(g), acts) { viewing = null } }
    }
    val size = PaperLook.size(androidx.compose.ui.platform.LocalConfiguration.current.fontScale)
    // When every paper has the same thing to say about why it is not here, it is said once above the list.
    val said = groups.map { PaperWords.missing(it.latest) }
    val common = said.firstOrNull()?.takeIf { groups.size > 1 && said.all { w -> w == it } }
    Part("Papers") {
        common?.let { Text(it, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = T.small, color = C.text2) }
        Some(groups, 3, whole = true) { g ->
            // While the lock is shut a private paper has its name and no picture, and one of a medical bill the name of the bill.
            val bill = g.rows.firstNotNullOfOrNull { acts.locked[it.id] }
            val f = g.file; val gone = PaperWords.missing(g.latest).takeIf { common == null }
            val ctx = LocalContext.current
            val voice = g.speaker
            val findTarget = voice
            val ex = acts.explain?.takeIf { canExplain(ctx, findTarget, listOfNotNull(f)) }
            val noBill = billLine?.invoke(findTarget) == BillMail.NO_BILL
            val menu = buildList {
                voice.takeIf { g.words != null }?.let { w -> add(MsgAction("What it says", note = "The words that were read in it") { acts.words(w) }) }
                acts.privacy?.invoke(g) {}?.let(::add)
                if (acts.open && app.caboose.scan.PictureLook.menuAsPaper(voice)) add(MsgAction("Read it as a paper", note = "The words are read and checked like a paper's") {
                    FolderDesk.word(ctx, voice.folderId) { FolderFiles.readAsPaper(ctx, voice)?.let { say?.invoke(it) } }
                })
                if (noBill && acts.open && billAgain != null) add(MsgAction("Read it again", note = "Asks your server to read this paper once more") { billAgain.invoke(findTarget) })
                if (acts.open && f != null && g.words != null && acts.again != null) add(MsgAction("Read it again", note = "With the best reader there is now") { acts.again.invoke(voice) })
                if (acts.open) add(MsgAction("Not this", note = if (g.mails <= 1) "Takes out the paper, its dates and amounts. You can undo." else "Takes out this paper from ${g.mails} mails, its dates and amounts. You can undo.") { g.rows.forEach(acts.out) })
                if (acts.move != null) add(MsgAction("Move to another folder", note = "Moves it, its dates and amounts to the folder you pick") { acts.move.invoke(g.rows) })
                if (acts.select != null) add(MsgAction("Select", note = "Pick some to move together") { acts.select.invoke(g.rows) })
            }
            // Known once the first page is drawn, and kept with its picture.
            var pages by remember(f?.id) { mutableStateOf<Int?>(null) }
            val able = f != null || g.words != null
            Column(Modifier.fillMaxWidth()) {
                WithMenu(menu, "More for the paper ${bill ?: ManyWords.title(g)}") { row ->
                    val lines: @Composable (Modifier) -> Unit = { m -> Column(m, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(bill ?: ManyWords.title(g), style = T.bold, color = C.text)
                        if (bill != null) { Text(PrivateWords.PRIVATE, style = T.small, color = C.text2); return@Column }
                        if (HealthHub.isSavedExplanation(findTarget)) { HealthBadge(HealthWords.EXPLAIN_EXPLANATION_BADGE) }
                        ManyWords.detail(g, pages).let { if (medical(g)) PrivateWords.line(it) else it }.takeIf { it.isNotEmpty() }?.let { Text(it, style = T.small, color = C.text2) }
                        Text(ManyWords.from(g), style = T.small, color = C.text2)
                        if (noBill) Text(BillMail.NO_BILL, style = T.small, color = C.text2)
                        if (acts.covered.isNotEmpty() && g.rows.any { it.id in acts.covered }) Text(HealthWords.CODES_COVERED, style = T.small, color = C.text2)
                        gone?.let { Text(it, style = T.small, color = C.text2) }
                        if (acts.rereading != null && g.rows.any { it.id == acts.rereading }) TaskLine("Reading again")
                    } }
                    val picking = acts.picking && acts.pick != null
                    val m = (if (picking) row.clickable(role = Role.Checkbox) { acts.pick?.invoke(g.rows) }.line()
                        else if (able) row.opens("open this paper") { view(g) } else row.line()).semantics(mergeDescendants = true) { if (bill != null) contentDescription = PrivateWords.locked(bill) }
                    val mark: @Composable () -> Unit = { key(bill == null) { PaperMark(f.takeIf { bill == null }, size, locked = bill != null) { pages = it } } }
                    val body: @Composable () -> Unit = {
                        // At the largest text sizes the picture goes above the words, which need the whole line.
                        if (size.above) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { mark(); lines(Modifier.fillMaxWidth()) }
                        else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { mark(); lines(Modifier.weight(1f)) }
                    }
                    if (picking) {
                        val selected = acts.isPicked(g.rows)
                        Row(Modifier.fillMaxWidth().background(if (selected) C.surface2 else Color.Transparent), verticalAlignment = Alignment.CenterVertically) { PickTick(selected) { acts.pick?.invoke(g.rows) }; Box(Modifier.weight(1f)) { Box(m) { body() } } }
                    } else Box(m) { body() }
                }
                val findText = acts.findLabel?.invoke(findTarget)?.takeIf { it.isNotBlank() }
                if (ex != null || findText != null) {
                    ButtonPair(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                        PrimaryButton("Open", Modifier.heightIn(min = 48.dp), enabled = able) { view(g) }
                        if (ex != null) OutlineButton(HealthWords.EXPLAIN_REPORT, Modifier.heightIn(min = 48.dp)) { ex(findTarget) }
                        else if (findText != null && acts.findDoctor != null) OutlineButton(findText, Modifier.heightIn(min = 48.dp)) { acts.findDoctor.invoke(findTarget) }
                    }
                }
                if (ex != null && findText != null && acts.findDoctor != null) {
                    OutlineButton(findText, Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp), onClick = { acts.findDoctor.invoke(findTarget) })
                }
            }
        }
        if (missing > 0) { if (groups.isNotEmpty()) Rule(); Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(PaperWords.waitingLine(missing), style = T.body, color = C.text)
        } }
    }
}

/**
 * One conversation: older mails closed to a line, the newest open, each with its own words and the history it carries folded. [at] is the
 * mail to open and the sentence to mark in it.
 */
@Composable
internal fun ConversationPage(t: Thread, at: Long, quote: String, papers: List<FolderMail>, files: List<FolderFile>, entriesOf: (FolderMail) -> List<FolderEntry>, onFile: (FolderFile) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val scroll = rememberScrollState()
    val target = t.mails.firstOrNull { it.id == at } ?: t.latest
    var opened by rememberSaveable(t.id) { mutableStateOf(setOf(target.id)) }
    var top by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(top) { if (top >= 0) scroll.scrollTo(top.toInt()) }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Mail", calm = true, leading = { IconBtn(Ic.Back, "Back to the folder", onClick = onBack) })
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t.subject.ifBlank { "No subject" }, style = T.bold.copy(fontSize = 20.sp, lineHeight = 26.sp), color = C.text, modifier = Modifier.semantics { heading() })
            if (t.mails.size > 1) Text(listOf(ManyWords.who(t), ManyWords.count(t)).joinToString(", "), style = T.small, color = C.text2)
            // The day each file was first shown in this conversation, so that a reply that carries it again only says so.
            val shown = HashMap<String, Long>()
            t.mails.forEachIndexed { i, m ->
                val mine = papers.filter { it.part == m.id && it.place == FolderMail.IN }.mapNotNull { p -> files.firstOrNull { it.id == p.file }?.let { p to it } }
                val repeat = mine.associate { (_, f) -> f.id to shown[same(f)] }.filterValues { it != null }.mapValues { it.value!! }; mine.forEach { (_, f) -> shown.putIfAbsent(same(f), m.at) }
                Panel(Modifier.then(if (m.id == target.id && top < 0) Modifier.onGloballyPositioned { top = it.positionInParent().y } else Modifier)) {
                    if (m.id in opened) MailOpen(m, t.mails.take(i), if (m.id == target.id) quote else "", mine, repeat, entriesOf(m), onFile) { opened = opened - m.id }
                    else MailClosed(m, t.mails.take(i), papers) { opened = opened + m.id }
                }
            }
        }
    }
}

@Composable
private fun MailClosed(m: FolderMail, earlier: List<FolderMail>, papers: List<FolderMail>, onOpen: () -> Unit) =
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(onClickLabel = "open", role = Role.Button, onClick = onOpen).padding(14.dp)
        .semantics(mergeDescendants = true) { stateDescription = "closed" }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(FolderWords.from(m) + ", " + FolderWords.day(m.at), style = T.bold, color = C.text)
        val first = remember(m.id) { if (m.why == FolderMail.UNREADABLE) FolderWords.UNREADABLE else if (m.auto) "Automatic reply" else ManyWords.opening(m, earlier, papers) }
        if (first.isNotEmpty()) Text(first, style = T.body, color = C.text2)
    }

@Composable
private fun MailOpen(m: FolderMail, earlier: List<FolderMail>, quote: String, papers: List<Pair<FolderMail, FolderFile>>, repeat: Map<Long, Long>, entries: List<FolderEntry>, onFile: (FolderFile) -> Unit, onClose: () -> Unit) {
    val split = remember(m.id, m.text, earlier.size) {
        MailBody.split(m.text, earlier.map { it.text }).let { MailBody.Split(MailBody.reflow(it.own), MailBody.reflow(it.quoted)) }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRing(CardShape).clickable(onClickLabel = "close", role = Role.Button, onClick = onClose).padding(14.dp)
            .semantics(mergeDescendants = true) { stateDescription = "open" }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(FolderWords.from(m), style = T.bold, color = C.text)
            if (!m.own) Text(app.caboose.mail.MailCard.breakable(m.sender), style = T.small, color = C.text2)
            Text(FolderWords.day(m.at) + if (m.auto) ", automatic reply" else "", style = T.small, color = C.text2)
            if (m.place == FolderMail.WAITS) Text(FolderWords.why(m), style = T.small, color = C.amberText)
        }
        Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (m.why == FolderMail.UNREADABLE) Text(FolderWords.UNREADABLE, style = T.body, color = C.text)
            papers.forEach { (p, f) -> PaperButton(p, f, repeat[f.id], onFile) }
            if (m.why != FolderMail.UNREADABLE) MailLookView(m, entries, quote, own = split.own, quoted = split.quoted) { mark -> MailWords(m.text, earlier.map { it.text }, mark) }
        }
    }
}

/** The same file, also when an older folder kept it twice. */
private fun same(f: FolderFile) = "${f.size} ${f.mime} ${f.name.lowercase()}"

/** A paper of a mail as a button: a small picture or its kind, then its name, kind and size. One that an earlier mail of the conversation showed, [again] on that day, says so instead. */
@Composable
private fun PaperButton(p: FolderMail, f: FolderFile, again: Long?, onFile: (FolderFile) -> Unit) {
    val shut = AppLockUi.hides(asks(FolderFiles.file(LocalContext.current, f)))
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(CardShape).border(2.dp, C.edge, CardShape).focusRing(CardShape).clickable(onClickLabel = "open", role = Role.Button) { onFile(f) }.padding(6.dp)
        .semantics(mergeDescendants = true) { if (shut) contentDescription = PrivateWords.locked(p.subject.ifBlank { kind(f) }) }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (shut) iconSize(48).value.let { PaperMark(null, PaperLook.Size(it, it, false), locked = true) } else if (again != null) Box(Modifier.size(iconSize(48)), contentAlignment = Alignment.Center) { Icon(Ic.Attach, null, tint = C.text2, modifier = Modifier.size(iconSize(24))) } else iconSize(48).value.let { PaperMark(f, PaperLook.Size(it, it, false)) }
        Column(Modifier.weight(1f)) {
            Text(p.subject.ifBlank { kind(f) }, style = T.bold, color = C.text)
            Text(if (shut) PrivateWords.PRIVATE else if (again != null) "${kind(f)}, also in the mail of ${FolderWords.day(again)}" else "${kind(f)}, ${MailFiles.size(f.size)}", style = T.small, color = C.text2)
        }
    }
}

/** The words of a mail: reflowed, quotes between its own lines with a bar, and the history behind **Show quoted text**. [quote] is marked. */
@Composable
internal fun MailWords(text: String, earlier: List<String>, quote: String) {
    val split = remember(text, earlier.size) { MailBody.split(text, earlier).let { MailBody.Split(MailBody.reflow(it.own), MailBody.reflow(it.quoted)) } }
    val hit = quote.isNotEmpty() && FolderCheck.find(split.own, quote) == null && FolderCheck.find(split.quoted, quote) != null
    var more by rememberSaveable(text.hashCode()) { mutableStateOf(hit) }
    if (quote.isNotEmpty() && FolderCheck.find(text, quote) == null && !hit && FolderCheck.find(split.own, quote) == null) Text("The sentence of this entry is not in the mail: \"$quote\"", style = T.body, color = C.amberText)
    Blocks(split.own.ifBlank { "This mail has no text." }, quote)
    if (split.quoted.isNotEmpty()) {
        TextAction(if (more) "Hide quoted text" else "Show quoted text", C.text) { more = !more }
        if (more) Blocks(split.quoted, quote)
    }
}

/** Plain lines, and runs of `>` lines as a quote with a bar at the side. */
@Composable
internal fun Blocks(text: String, quote: String) {
    val parts = remember(text) {
        val out = ArrayList<Pair<Boolean, String>>()
        text.split('\n').forEach { l -> val q = l.trimStart().startsWith(">"); val body = if (q) l.trimStart().trimStart('>', ' ').let { s -> if (s.startsWith(">")) s.trimStart('>', ' ') else s } else l
            if (out.isNotEmpty() && out.last().first == q) out[out.lastIndex] = q to out.last().second + "\n" + body else out += q to body }
        out.map { it.first to it.second.trim('\n') }.filter { it.second.isNotBlank() }
    }
    SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        parts.forEach { (q, s) ->
            val at = if (quote.isEmpty()) null else FolderCheck.find(s, quote)
            val words = buildAnnotatedString { append(s); at?.let { addStyle(SpanStyle(background = C.amberBg, fontWeight = FontWeight.Bold), it.first, it.last + 1) } }
            if (!q) Text(words, style = T.body, color = C.text)
            else Row(Modifier.height(IntrinsicSize.Min)) { Box(Modifier.width(3.dp).fillMaxHeight().background(C.edge)); Spacer(Modifier.width(12.dp)); Text(words, style = T.body, color = C.text2) }
        }
    } }
}
