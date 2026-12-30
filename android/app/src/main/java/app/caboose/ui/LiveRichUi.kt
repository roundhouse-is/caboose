package app.caboose.ui

import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.TempChat.readsFrom
import app.caboose.data.AppDb
import app.caboose.documents.Csv
import app.caboose.documents.DocKind
import app.caboose.documents.DocWeb
import app.caboose.folders.BillLink
import app.caboose.folders.PrivatePapers
import app.caboose.letters.LetterRun
import app.caboose.page.LockedPage
import app.caboose.page.PageEnd
import app.caboose.page.PageSource
import app.caboose.page.PageState
import app.caboose.share.DocFiles
import app.caboose.vision.Photo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Stack of rich results (picture cards, compact older rows, failed/deleted rows, result rows) and the working row for Live.
 * Always rendered on [DarkC] inside Live's existing card area.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LiveRichList(
    view: LiveRichView,
    availRest: Dp,
    windowHeightDp: Float,
    short: Boolean,
    big: Boolean,
    still: Boolean,
    onStop: () -> Unit,
    onOpenImage: (Viewing) -> Unit,
    onOpenResult: (LiveRichItem.Result) -> Unit,
    onMissing: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (view.items.isEmpty() && view.work == null) return
    val fontScale = LocalDensity.current.fontScale
    val cap = LiveRich.pictureCap(windowHeightDp, short, big)
    val avail = if (availRest == Dp.Unspecified) Float.POSITIVE_INFINITY else availRest.value
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LiveRich.CARD_GAP.dp)) {
        view.items.forEach { item ->
            key(item.key) {
                val isOpen = view.openKey == item.key
                val req = remember(item.key) { BringIntoViewRequester() }
                if (big && isOpen && item is LiveRichItem.Picture) {
                    LaunchedEffect(item.key) { req.bringIntoView() }
                }
                val itemMod = if (big && isOpen && item is LiveRichItem.Picture) Modifier.bringIntoViewRequester(req) else Modifier
                when (item) {
                    is LiveRichItem.Picture -> {
                        val frame = if (isOpen) LiveRich.pictureFrameHeight(cap, avail, item.caption.isNotEmpty(), fontScale, big) else null
                        if (frame != null) {
                            LivePictureCard(item, frame.dp, big, still, onOpenImage, { onMissing(item.key) }, itemMod)
                        } else {
                            LiveCompactPictureRow(item, big, onOpenImage, { onMissing(item.key) }, itemMod)
                        }
                    }
                    is LiveRichItem.FailedImage -> LiveFailedPictureRow(itemMod)
                    is LiveRichItem.DeletedImage -> LiveDeletedPictureRow(itemMod)
                    is LiveRichItem.Result -> LiveResultRow(item, open = isOpen, onOpen = { onOpenResult(item) }, modifier = itemMod)
                }
            }
        }
        view.work?.let { work ->
            key(work.key) {
                val req = remember(work.key) { BringIntoViewRequester() }
                if (big) {
                    LaunchedEffect(work.key) { req.bringIntoView() }
                }
                LiveWorkingRow(work, still, onStop, if (big) Modifier.bringIntoViewRequester(req) else Modifier)
            }
        }
    }
}

/** Quiet 56/72 dp working row in Live's card slot while long work runs. No shimmer, skeleton, or progress bar. */
@Composable
internal fun LiveWorkingRow(
    work: LiveWorkView,
    still: Boolean,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hostView = LocalView.current
    var lastSecond by remember(work.key) { mutableStateOf(work.second) }
    LaunchedEffect(work.key, work.second) {
        if (work.second.isNotEmpty() && work.second != lastSecond) {
            hostView.announceForAccessibility(work.second)
        }
        lastSecond = work.second
    }
    val hasSecond = work.second.isNotEmpty()
    val minH = if (hasSecond) LiveRich.ROW_TWO.dp else LiveRich.ROW.dp
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = minH)
            .testTag("live-working-row")
            .clip(CardShape)
            .background(DarkC.surface)
            .border(2.dp, DarkC.edge, CardShape)
            .padding(start = 14.dp, end = if (work.canStop || work.isStopping) 6.dp else 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier
                .weight(1f)
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (work.isStopped) {
                Box(Modifier.size(9.dp).clip(CircleShape).border(2.dp, DarkC.text3, CircleShape))
            } else {
                Lamp(DarkC.amber, pulse = !still && !work.isStopping)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(work.main, style = T.bold, color = DarkC.text)
                if (hasSecond) {
                    Text(work.second, style = T.small, color = DarkC.text2)
                }
            }
        }
        if (work.canStop || work.isStopping) {
            val enabled = work.canStop && !work.isStopping
            Box(
                Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("live-working-stop")
                    .clip(PillShape)
                    .border(2.dp, if (enabled) DarkC.edge else DarkC.line, PillShape)
                    .focusRing(PillShape)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onStop)
                    .semantics { contentDescription = work.stopDesc }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    LiveRich.STOP,
                    style = T.bold.copy(fontWeight = FontWeight.ExtraBold, fontSize = 14.sp),
                    color = if (enabled) DarkC.text else DarkC.text3,
                )
            }
        }
    }
}

/** Picture card with fixed-height Fit frame, optional count badge, and optional caption. Never shows technical model labels. */
@Composable
private fun LivePictureCard(
    item: LiveRichItem.Picture,
    frameHeight: Dp,
    big: Boolean,
    still: Boolean,
    onOpen: (Viewing) -> Unit,
    onMissing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val shownPath = item.paths.getOrElse(item.shownIndex) { item.paths.first() }
    val locked = AppLockUi.hides(asks(File(shownPath)))
    val alpha = remember(item.key) { Animatable(if (still || !item.fromWork) 1f else 0f) }
    LaunchedEffect(item.key) { if (alpha.value < 1f) alpha.animateTo(1f, tween(LiveRich.HANDOFF_MS)) }
    val desc = if (locked) PrivateWords.PHOTO else LiveRich.pictureAccessibilityLabel(item.paths.size, item.shownIndex, item.caption)
    val openClick: () -> Unit = {
        if (locked) AppLockUi.unlocked(ctx, true, PrivateWords.UNLOCK) { onOpen(Viewing(item.paths, item.shownIndex)) }
        else onOpen(Viewing(item.paths, item.shownIndex))
    }
    Column(
        modifier
            .fillMaxWidth()
            .testTag("live-picture-card")
            .alpha(alpha.value)
            .clip(CardShape)
            .background(DarkC.surface)
            .border(2.dp, DarkC.edge, CardShape)
            .focusRing(CardShape)
            .clickable(role = Role.Button, onClickLabel = LiveRich.OPENS_LARGE, onClick = openClick)
            .clearAndSetSemantics {
                contentDescription = desc
                role = Role.Button
                onClick(label = LiveRich.OPENS_LARGE) { openClick(); true }
            }
            .padding(2.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(frameHeight).background(Coal950), contentAlignment = Alignment.Center) {
            if (locked) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ic.Lock, null, tint = DarkC.text2, modifier = Modifier.size(iconSize(20)))
                    Text(PrivateWords.PHOTO, style = T.small, color = DarkC.text2)
                }
            } else {
                LivePictureBitmap(shownPath, maxPx = 1024, onMissing = onMissing, modifier = Modifier.fillMaxSize())
            }
            if (!locked && item.paths.size > 1) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(LiveRich.PICTURE_BADGE_INSET.dp)
                        .testTag("live-picture-badge")
                        .clip(PillShape)
                        .background(Coal950)
                        .border(1.dp, DarkC.edge, PillShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Stencil(LiveRich.badgeText(item.shownIndex, item.paths.size), Color.White)
                }
            }
        }
        if (!locked && item.caption.isNotEmpty()) {
            Rule(color = DarkC.line)
            Text(
                item.caption,
                style = T.small,
                color = DarkC.text2,
                maxLines = if (big) 2 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

/** Compact 56 dp picture row used for older pictures or when available rest height cannot hold a 120 dp preview frame. */
@Composable
private fun LiveCompactPictureRow(
    item: LiveRichItem.Picture,
    big: Boolean,
    onOpen: (Viewing) -> Unit,
    onMissing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val shownPath = item.paths.getOrElse(item.shownIndex) { item.paths.first() }
    val locked = AppLockUi.hides(asks(File(shownPath)))
    val title = if (locked) PrivateWords.PHOTO else LiveRich.compactTitle(item.paths.size)
    val desc = if (locked) PrivateWords.PHOTO else LiveRich.pictureAccessibilityLabel(item.paths.size, item.shownIndex, item.caption)
    val openClick: () -> Unit = {
        if (locked) AppLockUi.unlocked(ctx, true, PrivateWords.UNLOCK) { onOpen(Viewing(item.paths, item.shownIndex)) }
        else onOpen(Viewing(item.paths, item.shownIndex))
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = LiveRich.ROW.dp)
            .testTag("live-picture-compact")
            .clip(CardShape)
            .background(DarkC.surface)
            .border(2.dp, DarkC.edge, CardShape)
            .focusRing(CardShape)
            .clickable(role = Role.Button, onClickLabel = LiveRich.OPENS_LARGE, onClick = openClick)
            .clearAndSetSemantics {
                contentDescription = desc
                role = Role.Button
                onClick(label = LiveRich.OPENS_LARGE) { openClick(); true }
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(LiveRich.ROW_THUMB.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Coal950)
                .border(1.dp, DarkC.line, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (locked) {
                Icon(Ic.Lock, null, tint = DarkC.text2, modifier = Modifier.size(18.dp))
            } else {
                LivePictureBitmap(shownPath, maxPx = 240, onMissing = onMissing, modifier = Modifier.fillMaxSize())
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = T.bold, color = DarkC.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!locked && item.caption.isNotEmpty()) {
                Text(
                    item.caption,
                    style = T.small,
                    color = DarkC.text2,
                    maxLines = if (big) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(DarkC.text3), modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun LivePictureBitmap(path: String, maxPx: Int, onMissing: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val turns = Photo.turned[path] ?: 0
    var bmp by remember(path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path, turns) {
        bmp = withContext(Dispatchers.IO) { runCatching { Photo.decode(ctx, Uri.fromFile(File(path)), maxPx * 3 / 2) }.getOrNull() }
        if (bmp == null) onMissing()
    }
    bmp?.let {
        Image(it.asImageBitmap(), null, modifier = modifier, contentScale = ContentScale.Fit)
    }
}

@Composable
private fun LiveFailedPictureRow(modifier: Modifier = Modifier) = Row(
    modifier
        .fillMaxWidth()
        .heightIn(min = LiveRich.ROW.dp)
        .testTag("live-picture-failed")
        .clip(CardShape)
        .background(DarkC.surface)
        .border(2.dp, DarkC.edge, CardShape)
        .clearAndSetSemantics { contentDescription = LiveRich.failedAccessibilityLabel() }
        .padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Lamp(DarkC.accent)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(LiveRich.NO_IMAGE, style = T.bold, color = DarkC.text)
        Text(LiveRich.NO_IMAGE_SUB, style = T.small, color = DarkC.text2)
    }
}

@Composable
private fun LiveDeletedPictureRow(modifier: Modifier = Modifier) = Row(
    modifier
        .fillMaxWidth()
        .heightIn(min = LiveRich.ROW.dp)
        .testTag("live-picture-deleted")
        .clip(CardShape)
        .background(DarkC.surface)
        .border(2.dp, DarkC.edge, CardShape)
        .clearAndSetSemantics { contentDescription = LiveRich.deletedAccessibilityLabel() }
        .padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
) {
    Lamp(DarkC.text3)
    Text(LiveRich.IMAGE_GONE, style = T.bold, color = DarkC.text)
}

/** Compact door row for rich content that has its own large view over Live (charts, documents, web pages, scanned bills/letters). */
@Composable
private fun LiveResultRow(item: LiveRichItem.Result, open: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val locked = when (val p = item.payload) {
        is LiveResultPayload.Bill -> AppLockUi.hides(PrivatePapers.asks(ctx, File(p.filePath), p.note.medical != false))
        is LiveResultPayload.Letter -> {
            val files = remember(p.message, p.note) { LetterRun.files(p.message, p.note) }
            val covered = (p.note.kept && p.note.folder != 0L) || files.any { PrivatePapers.asks(ctx, it, p.note.medical != false) }
            AppLockUi.hides(covered)
        }
        else -> false
    }
    val shownTitle = if (locked) when (item.kind) { LiveResultKind.Bill -> "Bill"; LiveResultKind.Letter -> "Letter"; else -> item.title } else item.title
    val shownSub = if (locked) PrivateWords.PRIVATE else item.subtitle
    val desc = LiveRich.resultAccessibilityLabel(shownTitle, shownSub, open)
    val openClick: () -> Unit = {
        if (locked) AppLockUi.unlocked(ctx, true, PrivateWords.UNLOCK, onOpen) else onOpen()
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = LiveRich.ROW.dp)
            .testTag("live-result-row")
            .clip(CardShape)
            .background(DarkC.surface)
            .border(2.dp, DarkC.edge, CardShape)
            .focusRing(CardShape)
            .clickable(role = Role.Button, onClickLabel = LiveRich.OPENS_LARGE, onClick = openClick)
            .clearAndSetSemantics {
                contentDescription = desc
                role = Role.Button
                onClick(label = LiveRich.OPENS_LARGE) { openClick(); true }
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Lamp(if (locked) DarkC.text3 else DarkC.green)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(shownTitle, style = T.bold, color = DarkC.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (open && shownSub.isNotBlank()) {
                Text(shownSub, style = T.small, color = DarkC.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Image(rememberVectorPainter(Ic.Chevron), null, colorFilter = ColorFilter.tint(DarkC.text3), modifier = Modifier.size(18.dp))
    }
}

/** Dispatches Live's result row tap to the existing full-screen viewer over Live. Closing returns Live unchanged. */
@Composable
internal fun LiveResultViewer(
    item: LiveRichItem.Result,
    db: AppDb,
    filesDir: File,
    shareDir: File?,
    health: Boolean,
    onClose: () -> Unit,
) {
    when (val p = item.payload) {
        is LiveResultPayload.Chart -> ChartLarge(p.chart, files = { shareDir }, onClose = onClose)
        is LiveResultPayload.Document -> LiveDocViewer(p.docId, p.web, p.name, db, filesDir, health, onClose)
        is LiveResultPayload.Bill -> {
            val ctx = LocalContext.current
            var medical by remember(p.filePath) { mutableStateOf(p.note.medical == true) }
            LaunchedEffect(p.filePath) {
                medical = withContext(Dispatchers.IO) {
                    BillLink.medical(ctx, p.note.medical, BillLink.card(p.note), listOf(File(p.filePath)))
                }
            }
            PagesViewer(listOf(File(p.filePath)), "The bill", covered = health, private = true, medical = medical, onClose = onClose)
        }
        is LiveResultPayload.Letter -> {
            val ctx = LocalContext.current
            var ready by remember(p.message.id) { mutableStateOf<Triple<List<File>, Boolean, Boolean>?>(null) }
            LaunchedEffect(p.message.id) {
                val loaded = withContext(Dispatchers.IO) {
                    val files = LetterRun.files(p.message, p.note)
                    val cov = health || LetterRun.covered(ctx, p.note)
                    val med = BillLink.medical(ctx, p.note.medical, BillLink.card(p.note), files)
                    Triple(files, cov, med)
                }
                if (loaded.first.isEmpty()) onClose() else ready = loaded
            }
            ready?.let { (files, cov, med) ->
                PagesViewer(files, "The letter", covered = cov, private = true, medical = med, onClose = onClose)
            }
        }
    }
}

/** Read-only viewer over Live for saved documents and locked web pages. Reuses [LockedPage], [Csv], and [Blocks]. */
@Composable
private fun LiveDocViewer(
    docId: Long,
    initialWeb: Boolean,
    initialName: String,
    db: AppDb,
    filesDir: File,
    covered: Boolean,
    onClose: () -> Unit,
) = AppLockUi.UnderLock(covered, onClose) {
    val ctx = LocalContext.current
    val doc by remember(docId, db) { db.documents().flow(docId).readsFrom(db) }.collectAsStateWithLifecycle(null)
    val ver by remember(docId, db) { db.documents().newestFlow(docId).readsFrom(db) }.collectAsStateWithLifecycle(null)
    val name = doc?.name?.ifBlank { initialName } ?: initialName
    val kind = doc?.kind ?: if (initialWeb) DocKind.WEB else DocKind.MARKDOWN
    val text = ver?.text.orEmpty()
    val privatePic = remember(text, filesDir, PrivatePapers.turn) { text.isNotEmpty() && PrivatePapers.shows(ctx, text, filesDir) }
    AppLockUi.UnderLock(privatePic && !covered, onClose) {
    var opening by remember { mutableStateOf<String?>(null) }
    val pageState = rememberSaveable(docId, saver = PageState.Saver) { PageState() }
    var again by remember { mutableIntStateOf(0) }
    val engine = remember { WebView.getCurrentWebViewPackage() != null }
    var source by remember(docId, text, again) { mutableStateOf<PageSource?>(null) }
    if (kind == DocKind.WEB && engine && text.isNotEmpty()) {
        LaunchedEffect(docId, text, again) {
            source = withContext(Dispatchers.IO) {
                DocFiles.source(DocPage(docId, name, doc?.about.orEmpty(), kind, text, ver?.number ?: 1, ver?.whole ?: true), filesDir)
            }
        }
    }
    CompositionLocalProvider(LocalC provides DarkC) {
        FullScreenDialog(DarkC.bg, onClose) {
            Column(Modifier.fillMaxSize().background(DarkC.bg).safeDrawingPadding().testTag("live-doc-viewer")) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconBtn(Ic.Close, "Close", DarkC.text, onClose)
                    Text(
                        name.ifBlank { if (kind == DocKind.WEB) "Page" else "Document" },
                        style = T.bold,
                        color = DarkC.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 16.dp).semantics { heading() },
                    )
                }
                BarLine()
                when {
                    ver == null -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        Text("Loading\u2026", style = T.small, color = DarkC.text2)
                    }
                    kind == DocKind.WEB && engine && pageState.end != PageEnd.Stopped -> Box(Modifier.weight(1f).fillMaxWidth()) {
                        source?.let { s -> LockedPage(s, Modifier.fillMaxSize(), pageState) { opening = it } }
                    }
                    kind == DocKind.WEB -> {
                        val words = remember(text) { DocWeb.words(text).split("\n") }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
                            item("why") {
                                Text(
                                    if (engine) "The page could not be shown. These are its words." else "This phone has no Android System WebView, which shows pages. These are its words.",
                                    style = T.small,
                                    color = DarkC.text2,
                                )
                                if (engine) TextAction("Try again") { pageState.again(); source = null; again++ }
                            }
                            items(words.size) { Text(words[it], style = T.body, color = DarkC.text, modifier = Modifier.padding(vertical = 4.dp)) }
                        }
                    }
                    kind == DocKind.CSV -> {
                        val rows = remember(text) { Csv.parse(text) }
                        val side = rememberScrollState()
                        val widths = remember(rows) { rows.firstOrNull().orEmpty().indices.map { i -> (rows.take(300).maxOf { r -> r[i].lines().maxOf { it.length } } * 8 + 22).coerceIn(56, 200) } }
                        val scale = LocalDensity.current.fontScale
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
                            itemsIndexed(rows) { n, r ->
                                Column {
                                    Row(Modifier.padding(vertical = 9.dp)) {
                                        @Composable fun cell(i: Int) = Text(r[i], style = if (n == 0) T.small.copy(fontWeight = FontWeight.Bold) else T.small, color = DarkC.text, modifier = Modifier.width((widths[i] * scale).dp).padding(end = 12.dp))
                                        if (r.isNotEmpty()) cell(0)
                                        Row(Modifier.weight(1f).horizontalScroll(side)) { for (i in 1..r.lastIndex) cell(i) }
                                    }
                                    Box(Modifier.fillMaxWidth().height(if (n == 0) 2.dp else 1.dp).background(if (n == 0) DarkC.text else DarkC.line))
                                }
                            }
                        }
                    }
                    kind == DocKind.TEXT -> {
                        val parts = remember(text) { text.split("\n").chunked(60).map { Block.Code(it.joinToString("\n")) } }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            itemsIndexed(parts) { _, b ->
                                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(DarkC.surface2).horizontalScroll(rememberScrollState()).padding(12.dp)) {
                                    Text(b.text, style = T.mono, color = DarkC.text)
                                }
                            }
                        }
                    }
                    else -> {
                        val blocks = remember(text) { parseBlocks(text) }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            item("body") { Blocks(blocks) }
                        }
                    }
                }
            }
        }
    }
    opening?.let { OpenLink(it) { opening = null } }
    }
}
