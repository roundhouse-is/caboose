package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderFiles
import app.caboose.folders.HealthWords
import app.caboose.folders.FolderPapers
import app.caboose.folders.PaperMarkFiles
import app.caboose.folders.PaperMarkFiles.Mark
import app.caboose.folders.PrivatePapers
import app.caboose.scan.PaperPages
import app.caboose.share.Kept
import app.caboose.share.ShareFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** How papers are shown: the small picture of a row and the viewer that goes from one paper to the next. See `docs/design/folder-many.md`. */
internal object PaperLook {
    const val WORDS = "What it says"; const val OUT = "Not this"; const val SHARE = "Share"

    /** The size of the small picture in dp, and whether it stands above the words, as it does at the largest text sizes. */
    data class Size(val w: Float, val h: Float, val above: Boolean)
    fun size(fontScale: Float) = if (Adaptive.bigFont(fontScale)) Size(168f, 112f, true) else Adaptive.iconDp(64, fontScale).let { Size(it, it, false) }

    /** Which of the papers, each a file and words that are there or not, the viewer goes through. One with neither cannot be shown. */
    fun items(papers: List<Pair<Boolean, Boolean>>): List<Int> = papers.indices.filter { papers[it].first || papers[it].second }
    fun says(at: Int, n: Int) = "${at + 1} of $n"
    /** The buttons under a paper. */
    fun bar(file: Boolean, words: Boolean) = listOfNotNull(WORDS.takeIf { words }, SHARE.takeIf { file })
    /** The menu at the top. [open] is false for a closed folder, which keeps what it holds. */
    fun menu(file: Boolean, words: Boolean, open: Boolean) = listOfNotNull(WORDS.takeIf { words }, OUT.takeIf { open }, SHARE.takeIf { file })

    const val SCAN = "Scan"
    /**
     * The line under the title: "Scan, 2 pages" or "PDF, 1 page, 180 KB". [name] leads in place of the kind when the title is not the name.
     * [pages] is null until the first page was drawn. The size of a scan says nothing, since the phone made it, so it shows only until the pages are known.
     */
    fun detail(name: String?, kind: String, pages: Int?, size: String) =
        listOfNotNull(name ?: kind, pages?.let { if (it == 1) "1 page" else "$it pages" }, size.takeIf { kind != SCAN || pages == null }).joinToString(", ")
}

/**
 * The small picture of a paper, or the icon of its kind. A page is white whatever the theme, so in light it gets the outline of what can
 * be tapped: the line of a photo would leave it without an edge on the light ground. [size] is in dp.
 */
@Composable
internal fun PaperMark(f: FolderFile?, size: PaperLook.Size = PaperLook.size(LocalConfiguration.current.fontScale), /** Under the lock, which is shut: a lock and no picture. */ locked: Boolean = false, onPages: (Int) -> Unit = {}) {
    val ctx = LocalContext.current; val mark = PaperMarkFiles.mark(f?.mime)
    val w = size.w.dp; val h = size.h.dp
    val px = with(LocalDensity.current) { w.roundToPx() to h.roundToPx() }
    val pic by produceState<Bitmap?>(null, f?.id, px) {
        val made = if (f == null) null else withContext(Dispatchers.IO) { PaperMarkFiles.get(ctx, f, mark, px.first, px.second) }
        made?.pages?.let(onPages); value = made?.picture
    }
    val shape = RoundedCornerShape(8.dp)
    val edge = if (mark == Mark.PAGE && pic != null && !C.dark) C.edge else C.line
    Box(Modifier.size(w, h).clip(shape).background(if (pic != null && mark == Mark.PAGE) Color.White else C.bg).border(1.dp, edge, shape).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        pic?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter) }
            ?: Icon(if (locked) Ic.Lock else if (mark == Mark.PICTURE) Ic.Image else Ic.Doc, null, tint = if (locked) C.text else C.text2, modifier = Modifier.size(iconSize(24)))
    }
}

/**
 * The papers [groups] over the whole screen, from [start], one after the other with a swipe. A picture stands on coal, a page on the
 * ground of the theme. The words are on a solid bar under it, never over it.
 */
@Composable
internal fun PaperViewer(groups: List<FolderPapers.Group>, start: Int, acts: PaperActs, onClose: () -> Unit) {
    val items = remember(groups) { PaperLook.items(groups.map { (it.file != null) to (it.words != null) }).map { groups[it] } }
    if (items.isEmpty()) { LaunchedEffect(Unit) { onClose() }; return }
    val pager = rememberPagerState(initialPage = PaperLook.items(groups.map { (it.file != null) to (it.words != null) }).indexOf(start).coerceAtLeast(0)) { items.size }
    val now = items[pager.currentPage.coerceIn(0, items.lastIndex)]
    val picture = PaperMarkFiles.mark(now.file?.mime) == Mark.PICTURE
    val theme = C
    CompositionLocalProvider(LocalC provides if (picture) DarkC else theme) {
        val ground = if (picture) Coal950 else C.bg
        FullScreenDialog(ground, onClose) {
            Column(Modifier.fillMaxSize().background(ground).safeDrawingPadding()) {
                ViewerTop(pager, items.size, ManyWords.title(now), onClose, menu(now, acts, onClose))
                HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().paperActions(pager, items.size), contentPadding = PaddingValues(horizontal = 8.dp), pageSpacing = 8.dp, key = { items[it].latest.id }) { i ->
                    PaperPage(items[i], theme)
                }
                PaperBar(now, acts, onClose)
            }
        }
    }
}

/**
 * The [files] of one paper that is in no folder, such as the pages of a letter in a chat, over the whole screen: a photo to its size on
 * coal, a PDF with its pages one under the other. [covered] pages are under the lock of the app, as a health folder is,
 * and close when it has shut.
 */
@Composable
internal fun PagesViewer(files: List<File>, title: String, covered: Boolean, /** The menu at the top can make the pages private. */ private: Boolean = false, /** See [app.caboose.letters.LetterNote.medical]. */ medical: Boolean = false, onClose: () -> Unit) {
    val on = files.any { asks(it, medical) }
    val mark = if (private) LocalPrivacy.current?.action(on, onClose) { files.map(PrivatePapers::key) } else null
    AppLockUi.UnderLock(covered || on, onClose) { Pages(files, title, listOfNotNull(mark), onClose) }
}

@Composable
private fun Pages(files: List<File>, title: String, menu: List<MsgAction>, onClose: () -> Unit) {
    val theme = C
    val pdf by produceState<List<Boolean>?>(null, files) { value = withContext(Dispatchers.IO) { files.map { f -> runCatching { PaperPages.isPdf(f) }.getOrDefault(false) } } }
    val kinds = pdf ?: return
    val pager = rememberPagerState { files.size }
    val picture = !kinds[pager.currentPage.coerceIn(0, files.lastIndex)]
    CompositionLocalProvider(LocalC provides if (picture) DarkC else theme) {
        val ground = if (picture) Coal950 else C.bg
        FullScreenDialog(ground, onClose) {
            Column(Modifier.fillMaxSize().background(ground).safeDrawingPadding()) {
                if (files.size > 1) ViewerTop(pager, files.size, title, onClose, menu)
                else Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) { IconBtn(Ic.Close, "Close", onClick = onClose); Spacer(Modifier.weight(1f)); MoreMenu(menu, C.text, "More for ${title.replaceFirstChar(Char::lowercase)}") }
                HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().paperActions(pager, files.size, "page"), contentPadding = PaddingValues(horizontal = 8.dp), pageSpacing = 8.dp) { i ->
                    CompositionLocalProvider(LocalC provides if (kinds[i]) theme else DarkC) {
                        Box(Modifier.fillMaxSize().background(if (kinds[i]) C.bg else Coal950)) {
                            if (kinds[i]) Sheets(files[i], false)
                            else BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                FileImage(files[i].path, Modifier.fillMaxWidth(), 2048, desc = if (files.size > 1) "Photo ${PaperLook.says(i, files.size)}" else title, maxHeight = maxHeight, ground = Color.Transparent)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Close, where it is, and the menu. The place is read with the name of the paper when it changes. */
@Composable
private fun ViewerTop(pager: PagerState, n: Int, title: String, onClose: () -> Unit, menu: List<MsgAction>) =
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Ic.Close, "Close", onClick = onClose)
        val says = PaperLook.says(pager.currentPage, n)
        Text(says, style = T.bold, color = C.text, modifier = Modifier.weight(1f).wrapContentWidth().semantics { contentDescription = "$title, $says"; liveRegion = LiveRegionMode.Polite; heading() })
        if (menu.isNotEmpty()) MoreMenu(menu, C.text, "More for $title") else Spacer(Modifier.size(48.dp))
    }

/** Next and previous for a screen reader, which does not need the swipe. */
private fun Modifier.paperActions(pager: PagerState, n: Int, what: String = "paper"): Modifier = composed {
    val scope = rememberCoroutineScope()
    semantics { customActions = listOfNotNull(
        CustomAccessibilityAction("Next $what") { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }; true }.takeIf { pager.currentPage < n - 1 },
        CustomAccessibilityAction("Previous $what") { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) }; true }.takeIf { pager.currentPage > 0 }) }
}

@Composable
private fun menu(g: FolderPapers.Group, acts: PaperActs, onClose: () -> Unit): List<MsgAction> {
    val ctx = LocalContext.current; val f = g.file; val w = g.words
    val mark = acts.privacy?.invoke(g, onClose)
    val rows = PaperLook.menu(f != null, w != null, acts.open).map { l -> when (l) {
        PaperLook.WORDS -> MsgAction(l, note = "The words that were read in it") { onClose(); w?.let(acts.words) }
        PaperLook.OUT -> MsgAction(l, note = if (g.mails <= 1) "Takes out the paper and what it says" else "Takes out this paper from ${g.mails} mails") { onClose(); g.rows.forEach(acts.out) }
        else -> MsgAction(l) { f?.let { sharePaper(ctx, it, false) } }
    } }
    val (first, rest) = rows.partition { it.label == PaperLook.WORDS }
    return first + listOfNotNull(mark) + rest + listOfNotNull(
        acts.explain?.takeIf { canExplain(ctx, w ?: g.latest, listOfNotNull(f)) }?.let { ex -> MsgAction(HealthWords.EXPLAIN_REPORT) { onClose(); ex(w ?: g.latest) } },
        f?.let { MsgAction("Open in another app") { sharePaper(ctx, it, true) } })
}

private fun sharePaper(ctx: android.content.Context, f: FolderFile, view: Boolean) {
    val file = FolderFiles.file(ctx, f)
    val k = try {
        require(file.isFile)
        if (f.mime == FolderFile.PDF || f.mime.startsWith("image/")) {
            val diskName = app.caboose.share.ChatText.fileName(f.name.substringBeforeLast('.'), or = file.nameWithoutExtension) + file.extension.let { if (it.isEmpty()) "" else ".$it" }
            ShareFiles.copyStripped(ctx, ShareFiles.folder(ctx, null), diskName, f.mime, file)
        } else {
            Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file, f.name.ifBlank { file.name }), f.name, f.mime)
        }
    } catch (_: Exception) {
        ShareFiles.tell(ctx, if (view) ShareFiles.GONE else ShareFiles.Sent.NO_FILE.why); return
    }
    ShareFiles.startOrSay(ctx, if (view) ShareFiles.view(k) else ShareFiles.send(ctx, k).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), !view)
}

/** One paper: a picture to its size, the pages of a PDF one under the other, a pass, or the words alone. */
@Composable
private fun PaperPage(g: FolderPapers.Group, theme: CabooseColors) {
    val ctx = LocalContext.current; val f = g.file
    val mark = PaperMarkFiles.mark(f?.mime)
    // The page next to a picture keeps the theme while it slides in.
    CompositionLocalProvider(LocalC provides if (mark == Mark.PICTURE) DarkC else theme) {
        Box(Modifier.fillMaxSize().background(if (mark == Mark.PICTURE) Coal950 else C.bg)) {
            when {
                f == null -> SelectionContainer { Text(g.words?.text.orEmpty(), style = T.body, color = C.text, modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) }
                f.mime == FolderFile.PASS -> PassView(FolderFiles.file(ctx, f))
                mark == Mark.PAGE -> Sheets(FolderFiles.file(ctx, f), false)
                else -> BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { FileImage(FolderFiles.file(ctx, f).path, Modifier.fillMaxWidth(), 2048, maxHeight = maxHeight, ground = Color.Transparent) }
            }
        }
    }
}

/** The words of the paper on their own ground, and what can be done with it. They take as many lines as they need. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaperBar(g: FolderPapers.Group, acts: PaperActs, onClose: () -> Unit) {
    val ctx = LocalContext.current; val f = g.file
    val pages by produceState<Int?>(null, f?.id) { value = f?.let { withContext(Dispatchers.IO) { PaperMarkFiles.get(ctx, it, PaperMarkFiles.mark(it.mime), 64, 64)?.pages } } }
    Column(Modifier.fillMaxWidth().background(C.surface).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(ManyWords.title(g), style = T.bold, color = C.text)
        if (g.rows.any { it.id in acts.medical }) Text(PrivateWords.line(ManyWords.detail(g, pages)), style = T.small, color = C.text2)
        Text(ManyWords.from(g), style = T.small, color = C.text2)
        PaperWords.missing(g.latest)?.let { Text(it, style = T.small, color = C.amberText) }
        val bar = PaperLook.bar(f != null, g.words != null)
        if (bar.isNotEmpty() || acts.explain != null) FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            bar.forEach { l -> OutlineButton(l) { if (l == PaperLook.WORDS) { onClose(); g.words?.let(acts.words) } else f?.let { sharePaper(ctx, it, false) } } }
            acts.explain?.takeIf { canExplain(ctx, g.words ?: g.latest, listOfNotNull(f)) }?.let { ex ->
                OutlineButton(HealthWords.EXPLAIN_REPORT) { onClose(); ex(g.words ?: g.latest) }
            }
        }
    }
}

/**
 * Library's pictures over the whole screen, from [start], one after the other with a swipe, on coal. [foot] is what can be done with the
 * one in view, which [onShown] gets.
 */
@Composable
internal fun PicturesViewer(pictures: List<LibraryEntry>, start: Int, onShown: (LibraryEntry) -> Unit, onClose: () -> Unit, foot: @Composable (LibraryEntry) -> Unit) {
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (pictures.size - 1).coerceAtLeast(0))) { pictures.size }
    // When pictures before it leave the list, the pager comes to the new place of this one with its next layout.
    val now = pictures.getOrNull(pager.currentPage) ?: pictures.getOrNull(start) ?: return
    LaunchedEffect(now.key) { onShown(now) }
    CompositionLocalProvider(LocalC provides DarkC) {
        FullScreenDialog(Coal950, onClose) {
            Column(Modifier.fillMaxSize().background(Coal950).safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Ic.Close, "Close", onClick = onClose)
                    val says = PaperLook.says(pager.currentPage, pictures.size)
                    if (pictures.size > 1) Text(says, style = T.bold, color = C.text, modifier = Modifier.weight(1f).wrapContentWidth().semantics { contentDescription = "${now.name}, $says"; liveRegion = LiveRegionMode.Polite; heading() })
                    Spacer(Modifier.size(48.dp))
                }
                HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth().paperActions(pager, pictures.size, "picture"), contentPadding = PaddingValues(horizontal = 8.dp), pageSpacing = 8.dp, key = { pictures[it].key }) { i ->
                    LibraryBody(pictures[i], Modifier.fillMaxSize())
                }
                Box(Modifier.fillMaxWidth().background(C.surface)) { foot(now) }
            }
        }
    }
}
