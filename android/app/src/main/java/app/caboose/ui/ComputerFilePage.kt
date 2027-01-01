package app.caboose.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.caboose.agent.ContextEngine
import app.caboose.agent.TempChat
import app.caboose.computer.ComputerDesk
import app.caboose.computer.ComputerFetch
import app.caboose.computer.ComputerFileRules
import app.caboose.computer.ComputerKept
import app.caboose.computer.ComputerPageWords
import app.caboose.data.AppDb
import app.caboose.share.ShareFiles
import app.caboose.surfaces.Handoff
import app.caboose.surfaces.SharedFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** How far keeping it is. */
private enum class Keep { Not, Going, Done, Failed, /** Keeping copies it, so the phone needs the room a second time. */ NoSpace }

/** One [file] of the computer: on its way, and then shown. It is asked for only because the person tapped it. */
@Composable
internal fun ComputerFilePage(desk: ComputerDesk, file: Any, computer: String, made: (Context) -> ComputerFetch, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val owner = LocalLifecycleOwner.current
    val fetch = remember(desk, file) { made(ctx) }
    val step by fetch.step.collectAsStateWithLifecycle()
    // A copy for Files outlives the page, and only then what was fetched goes.
    val copies = remember(fetch) { mutableListOf<CompletableDeferred<Unit>>() }
    LaunchedEffect(fetch) { fetch.go() }
    val view by desk.view.collectAsStateWithLifecycle()
    val paused = view.pause(System.currentTimeMillis() / 1000) != null
    // Opening the page is no way back to it.
    val waits = remember(fetch) { mutableStateOf(false) }
    // Each goes on in the page, because what starts it may change again while the file comes.
    LaunchedEffect(paused) { if (paused) waits.value = true else if (waits.value) scope.launch { fetch.back(pauseOver = true) } }
    val greeted by desk.greeted.collectAsStateWithLifecycle()
    val first = remember(fetch) { desk.greeted.value }
    LaunchedEffect(greeted) { if (greeted != first) scope.launch { fetch.back() } }
    LaunchedEffect(fetch, owner) { var opens = true; owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { if (opens) opens = false else scope.launch { fetch.back() } } }
    DisposableEffect(fetch) { onDispose { ContextEngine.scope.launch { copies.forEach { it.await() }; fetch.close() } } }
    BackHandler(onBack = onBack)

    when (val s = step) {
        is ComputerFetch.Step.Here -> FileHere(fetch.name, s, computer, copies, onBack)
        is ComputerFetch.Step.Not -> ComputerPage(fetch.name, onBack, if (s.why.again) ({ PrimaryButton(ComputerPageWords.TRY_AGAIN, Modifier.fillMaxWidth()) { scope.launch { fetch.go() } } }) else null) {
            Said(ComputerPageWords.not(s.why, computer, System.currentTimeMillis() / 1000))
        }
        is ComputerFetch.Step.Mobile -> ComputerPage(fetch.name, onBack, {
            ButtonPair { OutlineButton(ComputerPageWords.NOT_NOW, onClick = onBack); PrimaryButton(ComputerPageWords.MOBILE_YES) { scope.launch { fetch.go(mobileToo = true) } } }
        }) {
            val asks = ComputerPageWords.mobile(s.bytes)
            Column(Told, verticalArrangement = Arrangement.spacedBy(6.dp)) { Text(asks.title, style = T.bold, color = C.text); Text(asks.rest, style = T.body, color = C.text) }
        }
        else -> ComputerPage(fetch.name, onBack, { OutlineButton(ComputerPageWords.STOP, Modifier.fillMaxWidth(), onClick = onBack) }) {
            TaskLine(ComputerPageWords.fetching(computer))
            if (s is ComputerFetch.Step.Going && s.total > 0) {
                LinearProgressIndicator({ s.done.toFloat() / s.total }, Modifier.fillMaxWidth().semantics { contentDescription = ComputerPageWords.fetching(computer) }, color = C.accent, trackColor = C.line)
                Text(ComputerPageWords.far(s.done, s.total), style = T.body, color = C.text)
                if (s.total > ComputerFileRules.LARGE) Text(ComputerPageWords.KEEP_OPEN, style = T.small, color = C.text2)
            }
        }
    }
}

/** The file fills the page, and what can be done with it stands under it on its own ground. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FileHere(name: String, here: ComputerFetch.Step.Here, computer: String, copies: MutableList<CompletableDeferred<Unit>>, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    val mime = remember(here) { ComputerKept.mime(name, here.kind) }
    val asked = remember(here) { asked(name, here.kind) }
    // Its beginning is a picture, and the rest is not.
    var broken by remember(here) { mutableStateOf(false) }
    var keep by remember(here) { mutableStateOf(Keep.Not) }
    var said by remember(here) { mutableStateOf("") }
    var handing by remember(here) { mutableStateOf(false) }
    val empty = here.bytes == 0L
    fun hand(f: suspend () -> String) { if (!handing) { handing = true; said = ""; scope.launch { try { said = f() } finally { handing = false } } } }
    Column(Modifier.fillMaxSize().background(C.bg)) {
        ScreenBar(name, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = onBack) })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                empty -> Plain { Text(ComputerPageWords.EMPTY_FILE, style = T.body, color = C.text) }
                here.kind == ComputerFileRules.Kind.Picture && !broken -> BoxWithConstraints(Modifier.fillMaxSize().background(Coal950), contentAlignment = Alignment.Center) {
                    FileImage(here.file.path, Modifier.fillMaxWidth(), 2048, desc = name, maxHeight = maxHeight, ground = Color.Transparent, onMissing = { broken = true })
                }
                here.kind == ComputerFileRules.Kind.Pdf -> Sheets(here.file, false)
                here.kind == ComputerFileRules.Kind.Text -> Words(here.file)
                else -> Plain { Text(ComputerPageWords.NO_VIEW, style = T.bold, color = C.text) }
            }
        }
        Column(Modifier.fillMaxWidth().background(C.surface).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${ComputerPageWords.from(computer)}, ${ComputerPageWords.size(here.bytes)}", style = T.small, color = C.text2)
            if (keep == Keep.Done) Text(ComputerPageWords.KEPT, style = T.bold, color = C.text, modifier = Told)
            if (keep == Keep.Going) TaskLine(ComputerPageWords.KEEPING)
            val fault = when (keep) { Keep.Failed -> ComputerPageWords.NOT_KEPT; Keep.NoSpace -> ComputerPageWords.noSpaceHere(here.bytes).let { "${it.title} ${it.rest}" }; else -> said }
            if (fault.isNotEmpty()) Text(fault, style = T.body, color = C.accentText, modifier = Told)
            // An empty file is nothing that anyone could use.
            if (!empty) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (keep != Keep.Done) OutlineButton(ComputerPageWords.KEEP, enabled = keep != Keep.Going) {
                    if (keep == Keep.Going || keep == Keep.Done) return@OutlineButton
                    keep = Keep.Going; said = ""
                    val copied = CompletableDeferred<Unit>().also { copies += it }
                    // Leaving the page does not take back what the person asked for.
                    ContextEngine.scope.launch {
                        val dao = AppDb.get(ctx).dao()
                        val done = try { runCatching { ComputerKept.keep(here.file, name, mime, ComputerPageWords.from(computer), File(ctx.filesDir, "media"), { dao.filesOnce().map { it.name } }) { dao.insert(it) } } } finally { copied.complete(Unit) }
                        withContext(Dispatchers.Main) { keep = if (done.isSuccess) Keep.Done else if (ctx.filesDir.usableSpace < here.bytes) Keep.NoSpace else Keep.Failed }
                    }
                }
                OutlineButton(ComputerPageWords.SHARE, enabled = !handing) { hand { ShareFiles.hand(ctx) { ShareFiles.folder(ctx, null).let { ComputerFileRules.place(name, it); ShareFiles.copyStripped(ctx, it, name, mime, here.file) } }.why } }
                if (asked != null) OutlineButton(ComputerPageWords.ASK_ABOUT, enabled = !handing) { hand { if (askAbout(ctx, here.file, asked, ComputerKept.mime(asked, here.kind))) "" else ComputerPageWords.FAILED } }
            }
        }
    }
}

/**
 * The name under which a chat reads it as what is inside, because the reader of attached files goes by the ending first. Null when it cannot read it.
 * The iPhone app has the same rule, held by `computer/files.json`.
 */
internal fun asked(name: String, kind: ComputerFileRules.Kind): String? {
    val reads = classify(ComputerKept.mime(name, kind), name)
    return when (kind) {
        ComputerFileRules.Kind.Picture -> name
        ComputerFileRules.Kind.Pdf -> if (name.endsWith(".pdf", ignoreCase = true)) name else "$name.pdf"
        ComputerFileRules.Kind.Text -> if (reads == FileKind.Text || reads == FileKind.Html) name else "$name.txt"
        ComputerFileRules.Kind.Other -> name.takeIf { reads == FileKind.Word || reads == FileKind.OpenText || reads == FileKind.Sheet || reads == FileKind.Rich }
    }
}

/** It goes to a new chat as a file that another app shares does, and nothing is sent there before the person sends it. */
private suspend fun askAbout(ctx: Context, file: File, name: String, mime: String): Boolean {
    val copy = withContext(Dispatchers.IO) {
        val f = File(ctx.cacheDir, "${TempChat.SHARED}${System.nanoTime()}")
        runCatching { file.copyTo(f) }.onFailure { f.delete() }.getOrNull()
    } ?: return false
    val given = SharedFile(Uri.fromFile(copy), name, mime)
    Handoff.offer(Handoff.start(Handoff.ASK, "", listOfNotNull(given.uri.takeIf { given.image }), listOf(given).filter { !it.image }))
    return true
}

@Composable
private fun Plain(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

/** The words as they are. They are a stranger's: nothing in them is a link or a picture. */
@Composable
private fun Words(file: File) {
    val got by produceState<Result<Pair<List<String>, Boolean>>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { val cut = file.length() > ComputerFileRules.SHOWN; ComputerFileRules.text(ComputerFetch.head(file, ComputerFileRules.SHOWN), cut).split('\n').flatMap { l -> l.trimEnd('\r').chunked(2000).ifEmpty { listOf("") } } to cut } }
    }
    val read = got ?: return
    val (lines, cut) = read.getOrNull() ?: return Plain { Text(ComputerPageWords.FAILED, style = T.bold, color = C.text) }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
            if (cut) item { Text(ComputerPageWords.TEXT_CUT, style = T.small, color = C.text2, modifier = Modifier.padding(bottom = 12.dp)) }
            items(lines) { Text(it, style = T.body, color = C.text) }
        }
    }
}
