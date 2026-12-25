package app.caboose.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import app.caboose.agent.Catalog
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.folders.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** Whether Tidy up is shown: nothing is hidden before the model list is known, and hidden when no decision model is listed. */
internal fun tidyAvailable(ctx: android.content.Context): Boolean =
    tidyAvailable(Catalog.lists.value[Prefs.get(ctx).value.of(ModelJob.Decisions).id])

internal fun tidyAvailable(list: app.caboose.agent.SavedList?): Boolean = list == null || list.forJob(ModelJob.Decisions).isNotEmpty()

private const val AWAY = "Your server cannot be reached. Moving by hand works."

/** Why what was [found] cannot be shown, or empty. "Looks right" would be untrue when an answer could not be read. */
internal fun tidyFault(away: Boolean, unread: Boolean, found: List<TidyProposal>): String =
    if (away) AWAY else if (unread && found.isEmpty()) "Your server gave an answer that Caboose cannot read. Moving by hand works." else ""

/** Tidy up all folders, while it reads and after, so that the run outlives the page. */
internal sealed interface TidyAllState {
    data object Idle : TidyAllState
    data class Reading(val done: Int, val total: Int) : TidyAllState
    data class Ready(val proposals: List<TidyProposal>) : TidyAllState
    data class Failed(val message: String) : TidyAllState
}

internal object TidyAllRun {
    var state by mutableStateOf<TidyAllState>(TidyAllState.Idle)
        private set
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    fun start(ctx: android.content.Context) {
        if (state is TidyAllState.Reading) return
        job?.cancel()
        val app = ctx.applicationContext
        state = TidyAllState.Reading(0, 0)
        job = scope.launch {
            try {
                val (list, why) = withContext(Dispatchers.IO) {
                    val unread = AtomicBoolean(); val work = FolderDesk.work(app, unread)
                    val open = work.all().count { it.folder.state == Folder.KEPT }
                    withContext(Dispatchers.Main.immediate) { if (state is TidyAllState.Reading) state = TidyAllState.Reading(0, open) }
                    val found = work.tidy(0, all = true, progress = { done, total ->
                        withContext(Dispatchers.Main.immediate) {
                            if (state is TidyAllState.Reading) state = TidyAllState.Reading(done, total)
                        }
                    })
                    found to tidyFault(work.serverUnreachable(), unread.get(), found)
                }
                state = if (why.isEmpty()) TidyAllState.Ready(list) else TidyAllState.Failed(why)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = TidyAllState.Failed(AWAY)
            }
        }
    }

    fun clearIfReady() { if (state is TidyAllState.Ready) state = TidyAllState.Idle }
    fun reset() { job?.cancel(); job = null; state = TidyAllState.Idle }
}

/** The two answers of a row: keep it as it is on the left, the proposed change on the right, chosen until the person says otherwise. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TidyChoice(p: TidyProposal, change: Boolean, onChange: (Boolean) -> Unit) {
    val lines = if (bigText()) 2 else 1
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(FolderTidy.keepWord(p.verb), on = !change, lines = lines) { onChange(false) }
        Chip(p.verb.word, on = change, lines = lines) { onChange(true) }
    }
}

private fun whereTo(p: TidyProposal): String = when (p.verb) {
    TidyVerb.MOVE -> "To ${p.toName}"
    TidyVerb.TAKE_OUT -> "Out of all folders"
    TidyVerb.PUT_TOGETHER, TidyVerb.SPLIT, TidyVerb.CLOSE -> p.toName
}

/**
 * The list of Tidy up with the answers given so far. It is held by the page it lies over, so it is there again after a look at a mail or
 * a folder. It is shut once the person goes elsewhere, and after Android ended the app, since the answers are gone then.
 */
internal class TidyHeld : ViewModel() {
    /** Who opened it, for a page with several ways to it, and [ChatNav.elsewhere] at that time. Null while it is shut. */
    private var opened by mutableStateOf<Pair<String, Int>?>(null)
    fun open(by: String = "") = opened == by to ChatNav.elsewhere
    fun close() { opened = null }
    var loading by mutableStateOf(true)
    var proposals by mutableStateOf<List<TidyProposal>>(emptyList())
    var ticks by mutableStateOf<Set<String>>(emptySet())
    var done by mutableStateOf<TidyReceipt?>(null)
    var noModel by mutableStateOf(false)
    var fault by mutableStateOf("")
    var seen by mutableIntStateOf(0)
    var of by mutableIntStateOf(0)
    /** What the list was made of. Null for one that is still to be read. */
    var read: Any? = null

    /** A list that is opened anew starts from the beginning. */
    fun begin(by: String = "") { opened = by to ChatNav.elsewhere; loading = true; proposals = emptyList(); ticks = emptySet(); done = null; noModel = false; fault = ""; seen = 0; of = 0; read = null }
}

/** The Tidy up page: one list, each row set to its change or to keep, with reasons and one Undo after Make changes. */
@Composable
internal fun FolderTidyPage(focusId: Long, held: TidyHeld, all: Boolean = false, onBack: () -> Unit, onMade: ((TidyReceipt) -> Unit)? = null, onOpenFolder: (Long) -> Unit, onOpenMail: (Long, Long) -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var loading by held::loading; var proposals by held::proposals; var ticks by held::ticks; var done by held::done
    var noModel by held::noModel; var fault by held::fault; var seen by held::seen; var of by held::of
    val allState = TidyAllRun.state
    val large = bigText() || LocalDensity.current.fontScale > 1.3f
    val backLabel = if (all) "Done" else "Back to folder"
    suspend fun load() {
        loading = true; done = null; noModel = false; fault = ""
        proposals = emptyList(); ticks = emptySet(); seen = 0; of = 1
        try {
            val unread = AtomicBoolean(); val work = FolderDesk.work(ctx, unread)
            val list = withContext(Dispatchers.IO) {
                work.tidy(focusId, progress = { d, t -> withContext(Dispatchers.Main.immediate) { seen = d; of = t } })
            }
            val why = tidyFault(work.serverUnreachable(), unread.get(), list)
            if (why.isNotEmpty()) { fault = why; proposals = emptyList(); ticks = emptySet() }
            else if (!tidyAvailable(ctx)) { noModel = true; proposals = emptyList() }
            else { proposals = list; ticks = list.map { it.key }.toSet(); if (of <= 0) of = 1; seen = of }
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            fault = AWAY; proposals = emptyList(); ticks = emptySet()
        }
        loading = false; held.read = focusId
    }
    LaunchedEffect(focusId, all) {
        if (!all) { if (held.read == null) load() } else if (TidyAllRun.state is TidyAllState.Idle && held.done == null) TidyAllRun.start(ctx)
    }
    LaunchedEffect(all, allState) {
        if (!all || allState is TidyAllState.Ready && held.read === allState) return@LaunchedEffect
        when (val st = allState) {
            TidyAllState.Idle -> Unit
            is TidyAllState.Reading -> { loading = true; done = null; noModel = false; fault = ""; seen = st.done; of = st.total }
            is TidyAllState.Ready -> {
                if (!tidyAvailable(ctx)) { noModel = true; proposals = emptyList() } else {
                    proposals = st.proposals; ticks = st.proposals.map { it.key }.toSet(); done = null
                }
                loading = false; held.read = st
            }
            is TidyAllState.Failed -> { loading = false; fault = st.message; noModel = false; proposals = emptyList() }
        }
    }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar("Tidy up", calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        val d = done
        if (fault.isNotEmpty()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(fault, style = T.body, color = C.text)
                val retry: () -> Unit = { scope.launch { if (all) TidyAllRun.start(ctx) else load() }; Unit }
                if (large) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton("Try again", Modifier.fillMaxWidth(), onClick = retry)
                    OutlineButton(backLabel, Modifier.fillMaxWidth()) { onBack() }
                } else ButtonPair {
                    OutlineButton(backLabel) { onBack() }
                    PrimaryButton("Try again", onClick = retry)
                }
            }
        } else if (noModel) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Your server lists no decision model. Moving by hand works.", style = T.body, color = C.text)
                OutlineButton(backLabel, Modifier.fillMaxWidth()) { onBack() }
            }
        } else if (d != null) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(FolderTidy.doneLine(d.made, d.skipped), style = T.body, color = C.text)
                if (d.summary.isNotEmpty()) Text(d.summary, style = T.small, color = C.text2)
                val undo: () -> Unit = {
                    scope.launch {
                        withContext(Dispatchers.IO) { FolderDesk.work(ctx).undoMake(d) }
                        done = null
                        if (all) TidyAllRun.start(ctx) else load()
                    }
                    Unit
                }
                val finish: () -> Unit = { if (onMade != null) onMade(d) else onBack() }
                if (large) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PrimaryButton("Done", Modifier.fillMaxWidth(), onClick = finish)
                    OutlineButton("Undo", Modifier.fillMaxWidth(), spoken = "Undo the changes", onClick = undo)
                } else ButtonPair {
                    OutlineButton("Undo", spoken = "Undo the changes", onClick = undo)
                    PrimaryButton("Done", onClick = finish)
                }
            }
        } else if (loading) {
            val m = if (of > 0) of else 1
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Reading $seen of $of folders", style = T.body, color = C.text)
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(C.line)) {
                    Box(Modifier.fillMaxWidth((seen.toFloat() / m).coerceIn(0.04f, 1f)).fillMaxHeight().background(C.amber))
                }
            }
        } else if (proposals.isEmpty()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (all) "Your folders look right. Nothing to change." else "This folder looks right. Nothing to change.", style = T.body, color = C.text)
                PrimaryButton("Done", Modifier.fillMaxWidth()) { onBack() }
            }
        } else {
            val lead = "${proposals.size} ${if (proposals.size == 1) "suggestion" else "suggestions"}. Nothing changes until you say so."
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = if (large) 10.dp else 16.dp), verticalArrangement = Arrangement.spacedBy(if (large) 10.dp else 14.dp)) {
                Text(lead, style = if (large) T.small else T.bold, color = if (large) C.text2 else C.text)
                val groups = proposals.groupBy { it.folderId }
                for ((fid, rows) in groups) {
                    Section(rows.first().folderName)
                    Panel {
                        rows.forEachIndexed { i, p ->
                            if (i > 0) Rule()
                            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp)) {
                                Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { if (p.mailId != 0L) onOpenMail(p.folderId, p.mailId) else onOpenFolder(fid) }.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(p.title, style = T.bold, color = C.text)
                                    if (p.meta.isNotEmpty() && p.verb != TidyVerb.CLOSE && p.verb != TidyVerb.SPLIT) Text(p.meta, style = T.small, color = C.text2)
                                    val to = whereTo(p)
                                    if (to.isNotEmpty()) Text(to, style = T.body, color = C.text)
                                    Text(p.reason, style = T.small, color = C.amberText)
                                }
                                TidyChoice(p, p.key in ticks) { on -> ticks = if (on) ticks + p.key else ticks - p.key }
                            }
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().background(C.bg)) {
                Rule(thick = true)
                val changes = proposals.count { it.key in ticks }; val keeps = proposals.size - changes
                val make = {
                    val chosen = ticks
                    scope.launch {
                        val r = withContext(Dispatchers.IO) { FolderDesk.work(ctx).tidyMake(proposals, chosen) }
                        if (all) TidyAllRun.clearIfReady()
                        // Only keeps: nothing changed that Undo could take back, so the page closes.
                        if (r.made == 0 && r.skipped == 0) onBack() else done = r
                    }
                }
                val label = FolderTidy.makeLabel(changes, keeps); val spoken = FolderTidy.makeSpoken(changes, keeps)
                if (large) Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrimaryButton(label, Modifier.fillMaxWidth(), spoken = spoken) { make() }
                    OutlineButton("Not now", Modifier.fillMaxWidth()) { onBack() }
                } else Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton("Not now", Modifier.weight(1f)) { onBack() }
                    PrimaryButton(label, Modifier.weight(1f), spoken = spoken) { make() }
                }
            }
        }
    }
}
