package app.caboose.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.net.ServerKey
import app.caboose.net.KagiController
import app.caboose.data.searchWords
import app.caboose.agent.*
import app.caboose.browser.ReadPageCard
import app.caboose.browser.SourceRow
import app.caboose.connections.SearchStatusKind
import app.caboose.net.KagiBuild
import app.caboose.net.KagiSignIn
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.data.SearchRest
import app.caboose.data.Settings
import app.caboose.share.ShareFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun searchState(s: Settings): String = s.searchKind.let { k ->
    if (k == SearchKind.BuiltIn) "Free, nothing to set up"
    else if (k.needsKey && s.searchLogin(k).key.isEmpty()) "${k.label}, no key"
    else k.label
}

/** What is said under the choice, before anything is typed. */
internal fun searchAbout(k: SearchKind): String = when (k) {
    SearchKind.BuiltIn -> "The free services answer, in a fixed order. Nothing to set up."
    SearchKind.Searxng -> "A SearXNG you run or may use. Its settings must allow the json format."
    else -> "Caboose uses ${k.label} for every web search, in chats, runs and research. ${k.label} bills each one to your account."
}

/** Only a whole address is taken. Blank means the usual one, for a service that has one. */
internal fun searchReady(k: SearchKind, url: String, hasKey: Boolean): Boolean =
    (if (url.isBlank()) k.base.isNotEmpty() else ConnectionsLogic.validUrl(url)) && (hasKey || !k.needsKey)

private fun clockText(ms: Long): String = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

private fun ago(ms: Long, now: Long): String {
    val s = ((now - ms) / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> "${s / 3600} h ago"
        else -> "${s / 86400} d ago"
    }
}

internal fun restLine(rest: SearchRest, now: Long = System.currentTimeMillis()): String {
    if (rest.until <= now) return ""
    val tail = "until ${clockText(rest.until)}."
    return when (rest.reason) {
        "too_many" -> "Too many searches. Rests $tail"
        "no_more" -> "Took no more searches. Rests $tail"
        "turned_away" -> "Turned the phone away. Rests $tail"
        else -> "Had a fault. Rests $tail"
    }
}

private fun joinLabels(names: List<String>): String = when (names.size) {
    0 -> ""
    1 -> names[0]
    2 -> "${names[0]} and ${names[1]}"
    else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
}

private fun hostOf(url: String): String = Uri.parse(url).host?.removePrefix("www.").orEmpty().ifBlank { url.take(40) }

/** A result's day as the iPhone shows it, "2 Dec 2026". */
private fun dayOf(iso: String): String = if (iso.isBlank()) "no date" else
    runCatching { java.time.LocalDate.parse(iso.take(10)).format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)) }.getOrDefault(iso)

/** Search results and pages kept apart by address, whatever the case or a closing slash. */
private fun sameAddress(url: String): String = url.substringBefore('#').trimEnd('/').lowercase()

/**
 * The one source line under an answer: what was searched and the pages read for it. It opens the pages read first, then
 * the results that were not read. A search that was turned away keeps its card above.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SearchSourceLine(
    steps: List<ToolStep>,
    chat: String? = null,
    temporary: Boolean = false,
    onRetryNow: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
) {
    val searches = remember(steps) { steps.filter { it.name == "web_search" || it.name == "web.search" } }
    val readNote = remember(steps) { steps.firstOrNull { it.readNote.isNotBlank() }?.readNote.orEmpty() }
    val reads = remember(steps) { ReadPageCard.sources(steps) }
    val found = remember(searches) { searches.flatMap { it.sources } }
    val problem = searches.firstNotNullOfOrNull { it.searchProblem }
    val turnedAway = problem != null && found.isEmpty()
    val note = if (turnedAway) "" else SearchLine.noteOf(searches)
    // A search that did not work beside one that found something is said at the end of the line, in a few words. The card is for no result at all.
    val failed = if (found.isEmpty()) 0 else SearchLine.failed(searches)
    val hosts = remember(reads) { reads.map { it.host } }
    val leftOut = remember(searches) { searches.flatMap { it.leftOut }.distinct() }
    val readAddresses = remember(reads) { reads.map { sameAddress(it.url) }.toSet() }
    val alsoFound = remember(found, readAddresses) { found.filterNot { sameAddress(it.url) in readAddresses } }
    val shown = if (turnedAway) emptyList() else found
    val hasLine = shown.isNotEmpty() || note.isNotBlank() || reads.isNotEmpty() || leftOut.isNotEmpty()
    // A read through another reader with nothing to open still says who read it.
    val noteOnly = !hasLine && searches.isEmpty() && readNote.isNotBlank()
    if (!turnedAway && !hasLine && !noteOnly) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (turnedAway) {
            val edge = if (problem!!.action == "Paste key" || problem.action == "Open Brave") C.accent else C.amber
            Column(Modifier.fillMaxWidth().clip(CardShape).background(C.amberBg).border(2.dp, edge, CardShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(edge); Stencil(problem.title, C.text) }
                Text(problem.words, style = T.small, color = C.text)
                if (problem.action.isNotBlank()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (problem.action) {
                            "Paste key", "Open Brave" -> onSettings?.let { TextAction(problem.action, C.accentText) { it() } }
                            else -> onRetryNow?.let { TextAction(problem.action, C.accentText) { it() } }
                        }
                    }
                }
            }
        }
        if (!hasLine) {
            if (noteOnly) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(readNote, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2)
                }
            }
            return@Column
        }
        var open by remember { mutableStateOf(false) }
        // Several searches of one answer are summed up in one line.
        val out = app.caboose.notforme.NotForMe.leftOutLine(leftOut.size).let { if (it.isEmpty()) "" else " · $it" }
        val line = SearchLine.text(shown, note, hosts, readNote, failed) + out
        val spoken = SearchLine.spoken(shown, note, hosts, readNote, failed) + out
        Column(Modifier.fillMaxWidth()) {
            FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = { open = !open })
                .semantics { contentDescription = spoken }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
                Text(line, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2)
                Text(if (open) "hide sources" else "show sources", style = T.small, color = C.text3)
            }
            if (open) {
                Box(Modifier.padding(top = 6.dp)) { Rule(thick = true) }
                Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (reads.isNotEmpty()) {
                        Stencil("READ FOR THIS ANSWER", C.text3)
                        reads.forEach { r ->
                            val host = r.host.removePrefix("www.")
                            SourceRow(r.url, r.title.ifBlank { host }, host + if (r.privateTask) " · private" else "", r.privateTask, chat, temporary)
                            Rule()
                        }
                        if (alsoFound.isNotEmpty()) Stencil("ALSO FOUND", C.text3, Modifier.padding(top = 8.dp))
                    }
                    alsoFound.forEach { src ->
                        SourceRow(src.url, src.title.ifBlank { hostOf(src.url) }, "${hostOf(src.url)} · ${dayOf(src.date)}", false, chat, temporary)
                        Rule()
                    }
                    if (shown.any { it.service == SearchKind.Brave.label }) Text("Powered by Brave", style = T.small, color = C.text3)
                }
                if (leftOut.isNotEmpty()) {
                    Text(app.caboose.notforme.NotForMe.LEFT_OUT, style = T.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text2, modifier = Modifier.padding(top = 4.dp))
                    leftOut.forEach { Text(it, style = T.small, color = C.text2) }
                }
            }
        }
    }
}

private fun openWeb(ctx: Context, url: String) {
    app.caboose.share.ShareFiles.startOrSay(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), false)
}

@Composable
private fun ToneCard(tone: String, title: String, body: String, modifier: Modifier = Modifier) {
    val lamp = when (tone) { "green" -> C.green; "amber" -> C.amber; "red" -> C.accent; else -> C.text3 }
    val fill = when (tone) { "green" -> C.greenBg; "amber" -> C.amberBg; "red" -> C.redBg; else -> C.surface }
    val edge = when (tone) { "green" -> C.green; "amber" -> C.amber; "red" -> C.accent; else -> C.line }
    Column(modifier.fillMaxWidth().clip(CardShape).background(fill).border(2.dp, edge, CardShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(lamp); Text(title, style = T.bold, color = C.text) }
        if (body.isNotBlank()) Text(body, style = T.small, color = C.text)
    }
}

@Composable
private fun SectionTitle(text: String) = Stencil(text, C.text3, Modifier.padding(top = 8.dp))

/** Picking the free chain takes effect at once. A service with a key does so once its login is saved. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchSettings(prefs: Prefs, s: Settings, initialDetail: SearchKind? = null, initialSpike: Boolean = false, onTitle: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by SearchHub.status.collectAsStateWithLifecycle()
    val problem by SearchHub.problem.collectAsStateWithLifecycle()
    val kagiSession by remember { KagiSignIn.controller(ctx) }.session.collectAsStateWithLifecycle()
    val kagiLost by remember { KagiSignIn.controller(ctx) }.lost.collectAsStateWithLifecycle()
    val kagiShut by remember { KagiSignIn.controller(ctx) }.shut.collectAsStateWithLifecycle()
    val kagiSignedIn = kagiSession?.signedIn == true
    val now = remember(s.searchRests, s.searchLast) { System.currentTimeMillis() }
    var detail by remember { mutableStateOf<SearchKind?>(initialDetail) }
    var addKeyFor by remember { mutableStateOf<SearchKind?>(null) }
    val pageTitle = detail?.label ?: "Web search"
    LaunchedEffect(pageTitle) { onTitle(pageTitle) }

    fun tryAgain() { prefs.update { it.copy(searchRests = emptyMap(), searchLast = emptyMap()) }; SearchHub.fault(null); SearchHub.record(SearchStatusKind.Ok) }
    fun openDetail(k: SearchKind) { detail = k; addKeyFor = null }

    val own = s.searchKind
    if (detail != null) {
        val k = detail!!
        if (k == SearchKind.Kagi) {
            KagiSearchPage(s, prefs, initialKeyEntry = addKeyFor == k, initialSpike = initialSpike, onBack = { detail = null; addKeyFor = null }, onTitle = onTitle)
        } else if (addKeyFor == k) {
            KeyEntry(k, s, prefs, onBack = { addKeyFor = null }, onSaved = { detail = null; addKeyFor = null })
        } else {
            ServicePage(k, s, prefs, scope, onAddKey = { addKeyFor = k }, onRemove = { detail = null; addKeyFor = null })
        }
        return
    }

    Text("Who answers when Caboose searches the web, in this order.", style = T.small, color = C.text2)
    problem?.let { p ->
        Column(Modifier.fillMaxWidth().clip(CardShape).background(C.amberBg).border(2.dp, C.amber, CardShape).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Lamp(C.amber); Text(p.title, style = T.bold, color = C.text) }
            Text(p.words, style = T.small, color = C.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (p.action) {
                    "Paste key" -> TextAction("Paste key", C.accentText) { p.service.let { id -> openDetail(SearchKind.of(id)); addKeyFor = SearchKind.of(id) } }
                    "Try again now" -> TextAction("Try again now", C.accentText) { tryAgain() }
                    else -> {}
                }
            }
        }
    }

    if (own != SearchKind.BuiltIn) {
        SectionTitle("Your own")
        val login = s.searchLogin(own)
        val last = s.searchLast[own.id]
        val shutWords = s.searchWords() ?: if (own == SearchKind.Kagi) KagiController.words(kagiShut) else null
        val hasLogin = login.key.isNotEmpty() || (own == SearchKind.Kagi && kagiSignedIn)
        val line = when {
            own == SearchKind.Kagi && kagiLost -> "Sign in again."
            own.needsKey && !hasLogin && shutWords != null -> shutWords
            own == SearchKind.Kagi && !hasLogin -> if (KagiBuild.signInEnabled) "Sign in again" else "Kagi needs a key."
            own.needsKey && !hasLogin -> "${own.label} needs a key."
            status.state == SearchStatusKind.KeyRefused -> "Did not accept the key."
            else -> if (last != null) "Answered last, ${ago(last, now)}" else "In use, first"
        }
        val lamp = when {
            own == SearchKind.Kagi && kagiLost -> C.accent
            own.needsKey && !hasLogin -> C.accent
            status.state == SearchStatusKind.KeyRefused -> C.accent
            else -> C.green
        }
        SearchRow(lamp, own.label, line) { openDetail(own) }
    }

    SectionTitle("Free, nothing to set up")
    SearchTable.freeOrder.filter { own == SearchKind.BuiltIn || own != it }.forEach { k ->
        val off = k.id in s.searchOff
        val rest = s.searchRests[k.id]?.takeIf { it.until > now }
        val last = s.searchLast[k.id]
        val line = when {
            off -> "Do not use"
            rest != null -> restLine(rest, now)
            own != SearchKind.BuiltIn -> "Used when ${own.label} fails"
            last != null -> "Answered last, ${ago(last, now)}"
            else -> "Ready"
        }
        val lamp = when {
            off -> C.text3
            rest != null -> C.amber
            own != SearchKind.BuiltIn -> C.text3
            last != null -> C.green
            else -> C.line
        }
        SearchRow(lamp, k.label, line) { openDetail(k) }
    }
    // Wikipedia is always last.
    if (own != SearchKind.Wikipedia) {
        val k = SearchKind.Wikipedia
        val rest = s.searchRests[k.id]?.takeIf { it.until > now }
        val last = s.searchLast[k.id]
        val line = when {
            rest != null -> restLine(rest, now)
            last != null -> "Answered last, ${ago(last, now)}"
            else -> "Encyclopedia pages only, tried last"
        }
        SearchRow(if (rest != null) C.amber else if (last != null) C.green else C.line, k.label, line) { openDetail(k) }
    }

    SectionTitle("With your own account")
    SearchKind.ownChoices.filter { it != own }.forEach { k ->
        val hasKey = s.searchLogin(k).key.isNotEmpty()
        val hasKagi = k == SearchKind.Kagi && kagiSignedIn
        SearchRow(null, k.label, when {
            hasKagi -> "Signed in. Not in use."
            hasKey -> "Key saved. Not in use."
            else -> costLine(k)
        }) { openDetail(k) }
    }

    Text("The words searched for go from this phone to the service that answers, never through your server.", style = T.small, color = C.text3, modifier = Modifier.padding(top = 8.dp))
}

private fun costLine(k: SearchKind): String = when (k) {
    SearchKind.Brave -> "$5 of searches a month, then billed by Brave"
    SearchKind.Kagi -> if (KagiBuild.signInEnabled) "With your Kagi account. Kagi bills about 1.2 cents a search, apart from your plan." else "About 1.2 cents a search, billed by Kagi"
    SearchKind.Mojeek -> "About 0.2 pence a search. Keeps no searches for training."
    SearchKind.Searxng -> "Free. One you run."
    SearchKind.Staan -> "Billed per search by Staan"
    else -> "With your key"
}

private fun costTitle(k: SearchKind): String = when (k) {
    SearchKind.Brave -> "$5 for 1,000 searches"
    SearchKind.Kagi -> "$12 for 1,000 searches"
    SearchKind.Mojeek -> "£2 for 1,000 searches"
    SearchKind.Tavily -> "$8 for 1,000 searches"
    SearchKind.Firecrawl -> "$7.60 for 1,000 searches"
    SearchKind.Exa -> "$4 to $7 for 1,000 searches"
    SearchKind.Parallel -> "$1 for 1,000 searches"
    SearchKind.Staan -> "Billed each search"
    SearchKind.Searxng -> "Free"
    else -> ""
}

private fun costText(k: SearchKind): String = when (k) {
    SearchKind.Brave -> "Brave gives $5 of searches a month, about 1,000, then bills the card on your Brave account. A research report makes 10 to 30."
    SearchKind.Kagi -> "Kagi bills each search to your Kagi account."
    SearchKind.Mojeek -> "Mojeek bills each search to your Mojeek account. It never uses searches for training."
    SearchKind.Tavily -> "Tavily bills searches after its free keyless offer. A research report makes 10 to 30."
    SearchKind.Firecrawl -> "Firecrawl bills searches after its free keyless daily cap. A research report makes 10 to 30."
    SearchKind.Exa -> "Exa bills searches after its free keyless offer; a free key has $10 a month."
    SearchKind.Parallel -> "Parallel bills searches after its free keyless offer."
    SearchKind.Staan -> "Staan bills each search to your account."
    SearchKind.Searxng -> "Free. Your own instance, with json under search.formats."
    else -> ""
}

/** Whether the request to [k] changes with the country, and whether with the language. The request itself is asked, so no list here can be wrong about it. */
internal fun goesAlong(k: SearchKind): Pair<Boolean, Boolean> {
    fun sent(country: String, language: String): String {
        val w = SearchWhere(country, language)
        val r = when (k) {
            // Over MCP only the words go, see [SearchProvider.search].
            SearchKind.Parallel, SearchKind.Exa -> return ""
            SearchKind.Wikipedia -> return language
            SearchKind.DuckDuckGo -> WebSearch.webRequest("w", w)
            else -> SearchProvider(k, SearchLogin(if (k == SearchKind.Searxng) "https://search.example" else "")).request("w", w)
        }
        return "${r.url} ${r.body?.let { b -> okio.Buffer().also(b::writeTo).readUtf8() }}"
    }
    return (sent("CH", "de") != sent("FR", "de")) to (sent("CH", "de") != sent("CH", "fr"))
}

internal fun leaves(k: SearchKind): String {
    val keeps = k.keeps.ifBlank { "The service keeps the words as its own terms say." }
    val (country, language) = goesAlong(k)
    val along = when {
        country && language -> " Your country, or that of a place you named, and your language go with them."
        country -> " Your country, or that of a place you named, goes with them."
        language -> " Your language goes with them."
        else -> ""
    }
    return "The words searched for go from this phone to ${k.label}, never through your server.$along $keeps The query is cut at 400 characters, and the app sends its name and version and your key if you gave one."
}

@Composable
private fun SearchRow(lamp: Color?, name: String, line: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick)
        .semantics(mergeDescendants = true) { contentDescription = "$name. $line" }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (lamp != null) if (lamp == C.line) Box(Modifier.size(10.dp).border(2.dp, C.edge, androidx.compose.foundation.shape.CircleShape)) else Lamp(lamp, 10.dp)
        else Box(Modifier.size(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = T.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = C.text)
            if (line.isNotBlank()) Text(line, style = T.small, color = C.text2)
        }
        Text(">", style = T.small, color = C.text3)
    }
    Rule()
}

@Composable
private fun ServicePage(k: SearchKind, s: Settings, prefs: Prefs, scope: kotlinx.coroutines.CoroutineScope, onAddKey: () -> Unit, onRemove: () -> Unit) {
    val ctx = LocalContext.current
    val now = remember(s.searchRests, s.searchLast) { System.currentTimeMillis() }
    val own = s.searchKind == k
    val rest = s.searchRests[k.id]?.takeIf { it.until > now }
    val last = s.searchLast[k.id]
    val shut = if (k.keyed && s.searchLogin(k).key.isEmpty()) s.searchWords() else null
    shut?.let { ToneCard("red", "The saved key did not open", it) }
    if (own && shut != null) OutlineButton("Paste key", Modifier.fillMaxWidth(), onClick = onAddKey)
    if (own) {
        if (shut == null || !k.needsKey) ToneCard("green", "In use, first", "Every web search in chats, Live, runs and research goes to ${k.label} first.")
        SwitchRow("When ${k.label} fails, use the free ones", s.searchFreeFallback, "Parallel, Tavily, Firecrawl, Exa, Wikipedia. Off: the search stops and says why.") { on ->
            prefs.update { it.copy(searchFreeFallback = on) }
        }
        Text("Never another paid service. The key stays sealed on this phone and is never in a backup.", style = T.small, color = C.text3)
        OutlineButton("Remove ${k.label}", Modifier.fillMaxWidth()) {
            prefs.save { it.withoutSearch(k.id).copy(searchBy = if (it.searchBy == k.id) "" else it.searchBy) }?.let { ShareFiles.tell(ctx, it); return@OutlineButton }
            SearchHub.reset(); onRemove()
        }
        return
    }
    if (k.isFree) {
        when {
            rest != null -> ToneCard("amber", restLine(rest, now).substringBefore("."), restLine(rest, now))
            last != null -> ToneCard("green", "Answered last, ${ago(last, now)}", "The free service answers when its turn comes.")
            else -> ToneCard("", "Ready", "Answers when its turn comes in the free chain.")
        }
    } else if (rest != null) {
        ToneCard("amber", restLine(rest, now).substringBefore("."), restLine(rest, now))
    }
    if (!k.isFree || k.canTakeKey) {
        ToneCard("", "What it costs", costTitle(k) + ". " + costText(k))
    }
    ToneCard("", "What leaves the phone", remember(k) { leaves(k) })
    if (k.keyPage.isNotEmpty()) {
        OutlineButton("Open ${k.label}'s key page", Modifier.fillMaxWidth()) { openWeb(ctx, k.keyPage) }
    }
    if (k.keyed && !k.isFree || k.canTakeKey) {
        val login = s.searchLogin(k)
        if (login.key.isNotEmpty() && !own) {
            OutlineButton("Use ${k.label} first", Modifier.fillMaxWidth()) {
                prefs.update { it.copy(searchBy = k.id) }; SearchHub.reset()
            }
            OutlineButton("Remove ${k.label}", Modifier.fillMaxWidth()) {
                prefs.save { it.withoutSearch(k.id).copy(searchBy = if (it.searchBy == k.id) "" else it.searchBy) }?.let { ShareFiles.tell(ctx, it); return@OutlineButton }
                SearchHub.reset()
            }
        } else {
            PrimaryButton(if (k.isFree) "Add your ${k.label} key for more searches" else "Paste key", Modifier.fillMaxWidth(), onClick = onAddKey)
        }
        if (!k.isFree) Text("Caboose checks the key with one search, which ${k.label} counts. The key stays sealed on this phone and is never in a backup.", style = T.small, color = C.text3)
    }
    if (k.isFree && k != SearchKind.Wikipedia && !own) {
        val off = k.id in s.searchOff
        TextAction(if (off) "Use ${k.label} again" else "Do not use ${k.label}") {
            prefs.update { it.copy(searchOff = if (off) it.searchOff - k.id else it.searchOff + k.id) }
        }
    }
}

@Composable
private fun KeyEntry(k: SearchKind, s: Settings, prefs: Prefs, onBack: () -> Unit, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    val saved = s.searchLogin(k)
    var typed by remember { mutableStateOf("") }
    var url by remember { mutableStateOf(saved.url) }
    var busy by remember { mutableStateOf(false) }
    var said by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    if (k == SearchKind.Searxng) {
        Stencil("Address")
        Field(url, "https://search.example.org", mono = true, label = "Address") { url = it; said = null }
    }
    Stencil("Key")
    Field(typed, if (saved.key.isNotEmpty()) "Key saved. Paste a new one to replace." else "Key", secret = true, mono = true, label = "Key") { typed = it; said = null }
    val bad = ServerKey.problem("", typed)
    bad?.let { Text(it, style = T.small, color = C.accentText) }
    val login = SearchLogin(url.trim().trimEnd('/'), ServerKey.clean(typed).ifEmpty { saved.key })
    ButtonWithStatus(if (busy) "Checking" else "Save and check", said?.second ?: "", when { busy -> C.amber; said?.first == true -> C.green; said != null -> C.accent; else -> C.text3 }, enabled = !busy && bad == null && (login.key.isNotBlank() || !k.needsKey) && (k != SearchKind.Searxng || login.url.isNotBlank()), pulse = busy) {
        busy = true; SearchHub.checking()
        scope.launch {
            said = try {
                val n = SearchProvider(k, login).hits("railway turntable").size
                val why = prefs.save { it.copy(searchBy = k.id, searchLogins = it.searchLogins + (k.id to login)) }
                if (why == null) SearchHub.record(SearchStatusKind.Ok) else SearchHub.reset()
                if (why != null) false to why else true to if (n == 0) "It answers, with no results for the test" else "In use, it answers"
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                val sf = e as? SearchFault
                SearchHub.record(if (sf?.refused == true) SearchStatusKind.KeyRefused else SearchStatusKind.Failed)
                false to (sf?.why ?: e.message ?: "it gave an error").replaceFirstChar { it.uppercase() } + ". Not in use."
            }
            if (said?.first == true) onSaved()
            busy = false
        }
    }
    if (said?.first != true) Text("Saved only when one search works. ${if (k == SearchKind.Searxng) "It needs json under search.formats." else "${k.label} bills that search."} The key stays sealed on this phone and is never in a backup.", style = T.small, color = C.text3)
    TextAction("Cancel", C.text2, onClick = onBack)
}
