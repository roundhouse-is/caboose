package app.caboose.ui

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.BuildConfig
import app.caboose.agent.Catalog
import app.caboose.data.ChatFiles
import app.caboose.agent.AnswerTag
import app.caboose.data.Message
import app.caboose.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow

/** The answer whose report is open. The page stands over the whole app, so scrolling the chat under it does not close it. */
object ReportDesk {
    class Target(val answer: Message, val temporary: Boolean = false)
    val target = MutableStateFlow<Target?>(null)
}

@Composable
fun ReportHost() {
    val open = ReportDesk.target.collectAsStateWithLifecycle().value ?: return
    val m = open.answer
    val close = { ReportDesk.target.value = null }
    val behind = AppLockUi.behind(m.conversationId) ?: return
    key(m.id, open.temporary) {
        AppLockUi.OpenUnderLock(behind.folder, close) {
            FullScreenDialog(C.bg, close) {
                Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
                    ScreenBar(Report.TITLE, calm = true, leading = { IconBtn(Ic.Back, "Back", onClick = close) })
                    ReportPage(m, temporary = open.temporary)
                }
            }
        }
    }
}

/** What the makers read of this phone. Many phones leave out who made them. */
private fun thisPhone(): String {
    val maker = Build.MANUFACTURER.replaceFirstChar { it.uppercase() }; val model = Build.MODEL
    val phone = if (maker == "Google" || model.startsWith(maker, ignoreCase = true)) model else "$maker $model"
    return "Caboose ${BuildConfig.VERSION_NAME}, $phone, Android ${Build.VERSION.RELEASE}"
}

private fun pictures(ctx: Context, m: Message?): List<Uri> = if (m?.kind == "image") ChatFiles.of(m).mapNotNull { uriOf(ctx, it) } else emptyList()

/** Everything of a report under its bar: the words, what goes with them, and the button. [answer] is the answer that it is about. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportPage(answer: Message? = null, to: String = BuildConfig.REPORT_TO, temporary: Boolean = false) {
    val ctx = LocalContext.current; val focus = LocalFocusManager.current
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val places = remember { LastPages.list.value }
    val pictures = remember(answer) { pictures(ctx, answer) }
    val target = remember(answer) { ReportDrafts.key(answer) }
    val store = remember(ctx, temporary) { if (temporary) null else ReportDrafts.of(ctx) }
    val saved = remember(target, store) { store?.load(target) }
    var wish by rememberSaveable(target, temporary) { mutableStateOf(saved?.wish ?: false) }
    var words by rememberSaveable(target, temporary, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(saved?.words.orEmpty().let { TextFieldValue(it, TextRange(it.length)) })
    }
    var back by rememberSaveable(target, temporary, stateSaver = listSaver({ it.toList() }, { it.toSet() })) { mutableStateOf(saved?.back?.toSet().orEmpty()) }
    var onlyWords by rememberSaveable(target, temporary) { mutableStateOf(saved?.onlyWords ?: false) }
    var place by rememberSaveable(target, temporary) { mutableStateOf(saved?.placeId?.let { id -> ReportPlace.entries.firstOrNull { it.id == id } } ?: places.firstOrNull()) }
    var went by rememberSaveable(target, temporary) { mutableStateOf<Report.Went?>(null) }
    val hasDraft = words.text.isNotEmpty() || wish || onlyWords || back.isNotEmpty()
    fun persist(newWish: Boolean = wish, newWords: String = words.text, newBack: Set<String> = back, newOnlyWords: Boolean = onlyWords, newPlace: ReportPlace? = place) {
        went = null
        store?.save(target, Report.SavedDraft(newWish, newWords, newOnlyWords, newBack.toList(), newPlace?.id))
    }
    val draft = remember(wish, words.text, back, onlyWords, place, answer, settings, lists) {
        Report.Draft(wish, words.text, onlyWords, back, thisPhone(), place, Report.server(settings, lists, answer?.model, AnswerTag.model(answer?.mediaPath)),
            answer?.let { Report.Answer(Report.words(it), it.kind == "image", pictures.size) })
    }
    val typing = WindowInsets.isImeVisible
    // The words are shown as they go once the keyboard is gone.
    LaunchedEffect(typing) { if (!typing) focus.clearFocus() }
    val button: @Composable () -> Unit = {
        PrimaryButton(Report.button(to), Modifier.fillMaxWidth(), enabled = draft.ready) {
            focus.clearFocus()
            val sent = if (wish || onlyWords) emptyList() else answer?.let { m ->
                if (m.kind == "image") ChatFiles.of(m).mapNotNull { path ->
                    val src = java.io.File(path)
                    if (!src.isFile) null else runCatching {
                        val outDir = if (temporary) app.caboose.agent.TempResidue.activeTempDir?.resolve(app.caboose.agent.TempResidue.OUT_DIR) else null
                        app.caboose.share.ShareFiles.copyStripped(ctx, app.caboose.share.ShareFiles.folder(ctx, outDir), src.name, "image/*", src).uri
                    }.getOrNull()
                } else emptyList()
            }.orEmpty()
            if (temporary && sent.isNotEmpty()) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SHARE, true)
            went = Report.open(ctx, if (to.isEmpty()) null else Report.intent(draft, sent, to, mail = true), Report.intent(draft, sent, to, mail = false))
            if (went == Report.Went.MAIL || went == Report.Went.SHARE) store?.clear(target)
        }
    }
    // Beside the keyboard only the button stays, and on a low screen nothing does, to leave room for the words.
    val fixed = LocalConfiguration.current.screenHeightDp >= 600; val whole = fixed && !typing
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Segmented(listOf(Report.WRONG, Report.MISS), if (wish) Report.MISS else Report.WRONG) {
                val next = it == Report.MISS
                if (next != wish) { wish = next; persist(newWish = next) }
            }
            WordsField(words, draft, answer != null) {
                val clipped = if (it.text.length > Report.FIELD) it.copy(it.text.take(Report.FIELD), TextRange(Report.FIELD)) else it
                val changed = clipped.text != words.text
                words = clipped
                if (changed) persist(newWords = clipped.text)
            }
            if (draft.long) Text(Report.LONG, style = T.body, color = C.text, modifier = Told)
            if (draft.taken.isNotEmpty()) KeyCard(draft.taken.size) {
                focus.clearFocus()
                val next = back + draft.taken
                back = next
                persist(newBack = next)
            }
            if (onlyWords) {
                Text("Only your words are sent.", style = T.body, color = C.text2, modifier = Told)
                WordLink("Send the rest too") { onlyWords = false; persist(newOnlyWords = false) }
            } else {
                Section("This goes with it", Modifier.padding(top = 8.dp))
                Panel { draft.rows.forEachIndexed { i, r -> if (i > 0) Rule(); GoesRow(r, places, place) { place = it; persist(newPlace = it) } } }
                WordLink("Send only my words") { onlyWords = true; persist(newOnlyWords = true) }
            }
            if (hasDraft) WordLink("Discard draft") {
                focus.clearFocus()
                wish = false
                words = TextFieldValue()
                back = emptySet()
                onlyWords = false
                place = places.firstOrNull()
                went = null
                store?.clear(target)
            }
            if (!whole) ReportAbout(went, to)
            if (!fixed) button()
        }
        if (fixed) { Rule(thick = true); Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 12.dp)) { if (whole) ReportAbout(went, to); button() } }
    }
}

@Composable
private fun ReportAbout(went: Report.Went?, to: String) = Column(Modifier.fillMaxWidth()) {
    val ctx = LocalContext.current; val after = went?.let { Report.after(it, to) }.orEmpty()
    if (after.isNotEmpty()) Text(after, style = T.body, color = C.text, modifier = Told)
    else Text(Report.who(to), style = T.small, color = C.text2)
    if (to == Report.MAKERS) WordLink("What happens with it") { browse(ctx, PRIVACY_URL) } else Spacer(Modifier.height(12.dp))
}

/** The words as they were typed while the person types, and as they go when not: then the places where a key stood are marked. */
@Composable
private fun WordsField(value: TextFieldValue, draft: Report.Draft, answer: Boolean, onChange: (TextFieldValue) -> Unit) {
    var focused by remember { mutableStateOf(false) }; var wanted by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val label = when { draft.wish -> "What do you miss?"; answer -> "What is wrong with the answer?"; else -> "What is wrong?" }
    val box = Modifier.fillMaxWidth().clip(CardShape).background(C.surface).border(2.dp, C.edge, CardShape)
    val inside = Modifier.heightIn(min = 112.dp).padding(horizontal = 14.dp, vertical = 12.dp)
    if (Report.GONE in draft.text && !focused && !wanted) {
        val marked = buildAnnotatedString {
            draft.text.split(Report.GONE).forEachIndexed { i, part ->
                if (i > 0) withStyle(SpanStyle(color = C.amberText, background = C.amberBg, fontWeight = FontWeight.Bold)) { append(Report.GONE) }
                append(part)
            }
        }
        Box(box.focusRing(CardShape).clickable(role = Role.Button, onClickLabel = "Change your words") { wanted = true }.then(inside)) { Text(marked, style = T.body, color = C.text) }
        return
    }
    LaunchedEffect(wanted) { if (wanted) { focus.requestFocus(); wanted = false } }
    BasicTextField(value, onChange, textStyle = T.body.copy(color = C.text), cursorBrush = SolidColor(C.accent), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        modifier = box.focusRequester(focus).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
        decorationBox = { field ->
            Box(inside.fillMaxWidth()) {
                if (value.text.isEmpty()) Text("$label " + if (answer && !draft.wish) "You can leave this empty." else "One sentence is enough.", style = T.body, color = C.text3, modifier = Modifier.clearAndSetSemantics {})
                field()
            }
        })
}

@Composable
private fun KeyCard(count: Int, onBack: () -> Unit) = Panel(Told, border = C.amber) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (count == 1) "A key is taken out" else "$count keys are taken out", style = T.bold, color = C.text)
        Text("We never need a key or a password.", style = T.body, color = C.text2)
        OutlineButton(if (count == 1) "It is not a key, put it back" else "They are not keys, put them back", Modifier.padding(top = 6.dp).fillMaxWidth(), onClick = onBack)
    }
}

/** One line of what goes along. The page can be another one of the [places], and what is long opens under its line. */
@Composable
private fun GoesRow(r: Report.Row, places: List<ReportPlace>, place: ReportPlace?, onPlace: (ReportPlace) -> Unit) {
    var open by rememberSaveable(r.label) { mutableStateOf(false) }
    val others = if (r.label == "Page") places.filter { it != place } else emptyList()
    val act = when { r.all.isEmpty() && others.isEmpty() -> ""; open -> "Close"; r.all.isEmpty() -> "Change"; else -> "Show" }
    val link: @Composable () -> Unit = { if (act.isNotEmpty()) WordLink(act, "$act: ${r.label}") { open = !open } }
    Column(Modifier.padding(horizontal = 14.dp)) {
        if (bigText()) Column(Modifier.padding(vertical = 10.dp)) {
            Text(r.label, style = T.small, color = C.text2); Text(r.value, style = T.body, color = C.text); link()
        } else Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(r.label, style = T.small, color = C.text2, modifier = Modifier.width(84.dp)); Text(r.value, style = T.body, color = C.text, modifier = Modifier.weight(1f).padding(vertical = 8.dp)); link()
        }
        if (!open) return@Column
        if (r.all.isNotEmpty()) Text(r.all, style = T.body, color = C.text, modifier = Modifier.padding(bottom = 14.dp))
        others.forEach { p ->
            Rule()
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).focusRing(CardShape).clickable(role = Role.Button) { open = false; onPlace(p) }, contentAlignment = Alignment.CenterStart) { Text(p.label, style = T.body, color = C.text) }
        }
    }
}

@Composable
private fun WordLink(text: String, spoken: String = text, onClick: () -> Unit) =
    Box(Modifier.heightIn(min = 48.dp).focusRing().clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.CenterStart) {
        Text(text, style = T.bold.copy(textDecoration = TextDecoration.Underline), color = C.text, modifier = if (spoken == text) Modifier else Modifier.semantics { contentDescription = spoken })
    }
