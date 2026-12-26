package app.caboose.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.calendar.MomentCard
import app.caboose.folders.BoardingPassDeck
import app.caboose.folders.BoardingPassItem
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderFiles
import app.caboose.folders.FolderState
import app.caboose.folders.Pass
import app.caboose.folders.TicketDesk
import app.caboose.folders.TravelCodeFormat
import app.caboose.folders.TravelCodeScanner
import com.google.zxing.common.BitMatrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val PureCodeWhite = Color.White
private val CodeBoxBorder = Color(0xFFD1D1CC)
private val LightInk = Color(0xFF141413)
private val LightSoftInk = Color(0xFF555550)

/** Loads the original barcode crop, redrawing from raw bytes only when the same reader reads those bytes back. */
object BoardingPassImage {
    data class Loaded(val bitmap: Bitmap?, val redrawn: Boolean)

    private fun matrixToBitmap(matrix: BitMatrix): Bitmap {
        val w = matrix.width
        val h = matrix.height
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                pixels[row + x] = if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    suspend fun load(ctx: Context, item: BoardingPassItem, files: List<FolderFile>): Loaded = withContext(Dispatchers.IO) {
        if (item.blurry && item.raw.isNotEmpty()) {
            TravelCodeScanner.redraw(item.raw, item.format)?.let { return@withContext Loaded(matrixToBitmap(it), true) }
        }
        if (item.isPass && item.fileId > 0L) {
            files.firstOrNull { it.id == item.fileId }?.let { f ->
                val stored = FolderFiles.file(ctx, f)
                if (stored.isFile) {
                    Pass.of(stored)?.code()?.let { return@withContext Loaded(matrixToBitmap(it), false) }
                }
            }
        }
        if (item.cropPath.isNotEmpty() && File(item.cropPath).isFile) {
            BitmapFactory.decodeFile(item.cropPath)?.let { return@withContext Loaded(it, false) }
        }
        Loaded(null, false)
    }
}

/** What stands beside the code: its name, every ride that it covers, who is on it, and what it does not cover. */
@Composable
private fun TicketWords(item: BoardingPassItem, ink: Color, soft: Color, amber: Color, size: TextUnit, align: TextAlign, across: Alignment.Horizontal, modifier: Modifier = Modifier) {
    if (item.name.isEmpty() && item.rides.isEmpty() && item.party.isEmpty() && item.uncovered.isEmpty() && !item.unsure) return
    val head = T.bold.copy(fontSize = size, lineHeight = size * 1.28f)
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = across, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (item.name.isNotEmpty()) Text(nbsp(item.name), style = head, color = ink, textAlign = align)
        if (item.unsure) Text(TicketDesk.says(item), style = T.small.copy(fontWeight = FontWeight.Bold), color = amber, textAlign = align)
        item.rides.forEach { r ->
            Text(r.title, style = T.bold, color = ink, textAlign = align)
            item.time(r).let { if (it.isNotEmpty()) Text(nbsp(it), style = T.body, color = ink, textAlign = align) }
            if (r.placeLine.isNotEmpty()) Text(r.placeLine, style = T.body, color = soft, textAlign = align)
            if (r.seats.isNotEmpty()) Text(r.seats, style = T.body, color = ink, textAlign = align)
            r.note?.let { Text(it.line, style = T.small.copy(fontWeight = FontWeight.Bold), color = amber, textAlign = align) }
        }
        if (item.party.isNotEmpty()) Text(item.party, style = T.bold, color = ink, textAlign = align)
        item.uncovered.forEach { Text(it, style = T.body, color = ink, textAlign = align) }
    }
}

private fun Context.findActivity(): Activity? {
    var cur: Context? = this
    while (cur is ContextWrapper) {
        if (cur is Activity) return cur
        cur = cur.baseContext
    }
    return null
}

/** Pure white barcode box rendered crisply in both light and dark mode. */
@Composable
private fun BoardingCodeBox(
    item: BoardingPassItem,
    files: List<FolderFile>,
    maxSide: Dp = Dp.Unspecified,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onOpenPaper: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val loadedState by produceState<BoardingPassImage.Loaded?>(null, item.id, item.cropPath, item.blurry, item.raw, files) {
        value = BoardingPassImage.load(ctx, item, files)
    }
    val loaded = loadedState != null
    val bitmap = loadedState?.bitmap
    val redrawn = loadedState?.redrawn == true
    val shape = RoundedCornerShape(12.dp)
    val clickMod = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClickLabel = "Open full screen", onClick = onClick)
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(PureCodeWhite)
            .border(BorderStroke(1.dp, CodeBoxBorder), shape)
            .then(clickMod)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (bitmap != null) {
            val isOneD = item.format == TravelCodeFormat.CODE128 || bitmap.height < 2
            val isWide = item.format == TravelCodeFormat.PDF417 || bitmap.width > bitmap.height * 1.5f
            val ratio = if (bitmap.height > 0) bitmap.width.toFloat() / bitmap.height.toFloat() else 1f
            val imgMod = when {
                isOneD -> Modifier.fillMaxWidth().height(120.dp)
                isWide -> Modifier.fillMaxWidth().heightIn(max = 180.dp).aspectRatio(ratio)
                maxSide != Dp.Unspecified -> Modifier.widthIn(max = maxSide).heightIn(max = maxSide).aspectRatio(ratio)
                else -> Modifier.fillMaxWidth().aspectRatio(ratio)
            }
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = if (onClick != null) "The code to scan, opens full screen" else "The code to scan",
                modifier = imgMod,
                contentScale = if (isOneD) ContentScale.FillBounds else ContentScale.Fit,
                filterQuality = FilterQuality.None,
            )
        } else if (loaded) {
            Text(
                text = "Code could not be loaded.",
                style = T.body,
                color = LightInk,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            Spacer(Modifier.height(160.dp))
        }
        if (item.alt.isNotEmpty()) {
            Text(
                text = item.alt,
                // What is in a code is not read out.
                modifier = Modifier.clearAndSetSemantics {},
                style = T.small.copy(fontFamily = FontFamily.Monospace),
                color = LightInk,
                textAlign = TextAlign.Center,
            )
        }
        if (redrawn) {
            Text(
                text = BoardingPassDeck.REDRAWN_NOTE,
                style = T.small,
                color = LightSoftInk,
                textAlign = TextAlign.Center,
            )
        }
        if (loaded && item.blurry && !redrawn && bitmap != null && onOpenPaper != null) {
            OutlineButton("Open paper", Modifier.fillMaxWidth(), color = LightInk, onClick = onOpenPaper)
        }
    }
}

/**
 * Top card on the trip page displaying one or more swipeable boarding passes / tickets.
 * "Add to Wallet" is intentionally omitted on Android because Google Wallet's Save API
 * requires a server-signed issuer JWT and Caboose has no server component.
 */
@Composable
internal fun BoardingPassCard(
    deck: BoardingPassDeck,
    files: List<FolderFile>,
    onOpenFull: (String) -> Unit,
    onOpenPaper: (Long) -> Unit,
) {
    val passes = deck.passes
    if (passes.isEmpty()) return
    Panel {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TicketPages(passes, deck.initialIndex, label = { it.kindLabel }, page = { item ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    BoardingCodeBox(item, files, onClick = { onOpenFull(item.id) }, onOpenPaper = { onOpenPaper(item.paperId) })
                    TicketWords(item, C.text, C.text2, C.amberText, 18.sp, TextAlign.Start, Alignment.Start, Modifier.fillMaxWidth())
                }
            }) { OutlineButton("Show full screen", Modifier.fillMaxWidth()) { onOpenFull(it.id) } }
        }
    }
}

/** The tickets that the next booking card shows itself, and the ways to open them. */
internal class CardTickets(val items: List<BoardingPassItem>, val files: List<FolderFile>, val open: (String) -> Unit, val openPaper: (Long) -> Unit)

/** The code of [card] on the card itself, with who is on it and its main button. */
@Composable
internal fun CardTicket(card: MomentCard.Card, tickets: CardTickets, state: FolderState, acts: TripActs) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TicketPages(tickets.items, 0, label = null, page = { item ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                BoardingCodeBox(item, tickets.files, maxSide = CARD_CODE, onClick = { tickets.open(item.id) }, onOpenPaper = { tickets.openPaper(item.paperId) })
                if (item.party.isNotEmpty()) Text(item.party, style = T.bold, color = C.text)
                if (TicketDesk.compare(card, item)) {
                    val notes = TicketDesk.notes(item, card.sources)
                    if (notes.isEmpty()) Text(TicketDesk.says(item, card.sources), style = T.small.copy(fontWeight = FontWeight.Bold), color = C.amberText)
                    notes.forEach { (id, n) -> state.given.firstOrNull { it.id == id }?.let { CompareNote(it, n, acts) } }
                }
            }
        }) { item -> PrimaryButton(TicketDesk.button(card), Modifier.fillMaxWidth(), spoken = TicketDesk.spoken(card, item)) { tickets.open(item.id) } }
    }
}

/** On the next booking card the time and the buttons share the screen with the code, so it is smaller there. */
private val CARD_CODE = 220.dp

/**
 * [passes] one at a time. What the person turned to stays when the list changes, and until they turn it the first ticket that is not over
 * shows. [foot] is for the one that shows.
 */
@Composable
private fun TicketPages(passes: List<BoardingPassItem>, initial: Int, label: ((BoardingPassItem) -> String)?, page: @Composable (BoardingPassItem) -> Unit, foot: @Composable (BoardingPassItem) -> Unit) {
    val ids = passes.map { it.id }; var turned by rememberSaveable { mutableStateOf<String?>(null) }
    val first = initial.coerceIn(0, passes.lastIndex)
    key(ids) {
        val pager = rememberPager(ids, ids.indexOf(turned).takeIf { it >= 0 } ?: first) { if (turned != null || it != ids[first]) turned = it }
        LaunchedEffect(first) { if (turned !in ids) pager.scrollToPage(first) }
        val scope = rememberCoroutineScope(); val current = pager.currentPage.coerceIn(0, passes.lastIndex)
        if (label != null || passes.size > 1) BoardingPassHeader(
            label = label?.invoke(passes[current]).orEmpty(),
            current = current,
            total = passes.size,
            stacked = bigText() && label != null && passes.size > 1,
            ink = C.text,
            disabledInk = C.text3.copy(alpha = 0.45f),
            onPrev = { scope.launch { pager.animateScrollToPage((current - 1).coerceAtLeast(0)) } },
            onNext = { scope.launch { pager.animateScrollToPage((current + 1).coerceAtMost(passes.lastIndex)) } },
        )
        if (passes.size == 1) page(passes[0]) else {
            val actions = buildList {
                if (current > 0) add(CustomAccessibilityAction("Previous pass") { scope.launch { pager.animateScrollToPage(current - 1) }; true })
                if (current < passes.lastIndex) add(CustomAccessibilityAction("Next pass") { scope.launch { pager.animateScrollToPage(current + 1) }; true })
            }
            HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth().semantics { customActions = actions },
                verticalAlignment = Alignment.Top,
            ) { page(passes[it]) }
        }
        foot(passes[current])
    }
}

/** A pager over the tickets [ids] that tells which ticket the person turned to. It is made new for another list, so a place in it is never taken for a ticket. */
@Composable
private fun rememberPager(ids: List<String>, start: Int, onTurn: (String) -> Unit): PagerState {
    val pager = remember { PagerState(start) { ids.size } }; val turn by rememberUpdatedState(onTurn)
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.drop(1).collect { p -> ids.getOrNull(p)?.let { turn(it) } } }
    return pager
}

@Composable
private fun BoardingPassHeader(
    label: String,
    current: Int,
    total: Int,
    stacked: Boolean,
    ink: Color,
    disabledInk: Color,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    if (stacked) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Stencil(label, ink)
            BoardingPagerControls(current, total, ink, disabledInk, onPrev, onNext)
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (label.isNotEmpty()) Stencil(label, ink, modifier = Modifier.weight(1f, fill = false)) else Spacer(Modifier)
            if (total > 1) {
                BoardingPagerControls(current, total, ink, disabledInk, onPrev, onNext)
            }
        }
    }
}

@Composable
private fun BoardingPagerControls(
    current: Int,
    total: Int,
    ink: Color,
    disabledInk: Color,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        IconButton(
            onClick = onPrev,
            enabled = current > 0,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Ic.Chevron,
                contentDescription = "Previous pass",
                tint = if (current > 0) ink else disabledInk,
                modifier = Modifier.size(20.dp).rotate(180f),
            )
        }
        // The name says which ticket it is. Only a screen reader, which sees no second page, hears the place.
        Spacer(Modifier.size(8.dp, 48.dp).semantics { contentDescription = "Pass ${current + 1} of $total" })
        IconButton(
            onClick = onNext,
            enabled = current < total - 1,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                imageVector = Ic.Chevron,
                contentDescription = "Next pass",
                tint = if (current < total - 1) ink else disabledInk,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/**
 * Full-screen pass view: always pure white in both light and dark mode, wraps inner UI
 * in `CabooseTheme("light")` for dark-on-white controls, boosts screen brightness to max
 * and keeps screen awake while active (restoring both on pause/dispose), adapts to rotation
 * and largest text (placing the code above metadata when text is enlarged). It holds on to the ticket [at] and not to its place in [passes],
 * and closes when that ticket is gone.
 */
@Composable
internal fun BoardingPassFullDialog(
    passes: List<BoardingPassItem>,
    at: String,
    onTurn: (String) -> Unit,
    files: List<FolderFile>,
    onOpenPaper: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val ids = passes.map { it.id }; val start = ids.indexOf(at)
    if (start < 0) { LaunchedEffect(at) { onDismiss() }; return }
    CodeDialog(onDismiss) { key(ids) {
            val pager = rememberPager(ids, start, onTurn)
            // A notice can ask for another ticket than the one that is open.
            LaunchedEffect(start) { if (!pager.isScrollInProgress && pager.settledPage != start) pager.scrollToPage(start) }
            val scope = rememberCoroutineScope()
            val current = pager.currentPage.coerceIn(0, passes.lastIndex)
            val active = passes[current]
            val big = bigText()

            Column(
                Modifier
                    .fillMaxSize()
                    .background(PureCodeWhite)
                    .safeDrawingPadding(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconBtn(Ic.Close, "Close", tint = LightInk, onClick = onDismiss)
                    if (passes.size > 1) {
                        BoardingPagerControls(
                            current = current,
                            total = passes.size,
                            ink = LightInk,
                            disabledInk = LightSoftInk.copy(alpha = 0.4f),
                            onPrev = { scope.launch { pager.animateScrollToPage((current - 1).coerceAtLeast(0)) } },
                            onNext = { scope.launch { pager.animateScrollToPage((current + 1).coerceAtMost(passes.lastIndex)) } },
                        )
                    }
                }

                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val landscape = maxWidth > maxHeight
                    val availH = maxHeight
                    val codeMax = if (landscape) (availH - 64.dp).coerceAtLeast(120.dp) else Dp.Unspecified

                    if (passes.size == 1) {
                        Box(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            BoardingPassFullPage(passes[0], files, landscape, big, codeMax)
                        }
                    } else {
                        HorizontalPager(
                            state = pager,
                            modifier = Modifier.fillMaxSize(),
                        ) { i ->
                            Box(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                                contentAlignment = Alignment.TopCenter,
                            ) {
                                BoardingPassFullPage(passes[i], files, landscape, big, codeMax)
                            }
                        }
                    }
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(PureCodeWhite)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    OutlineButton("Open paper", Modifier.fillMaxWidth()) {
                        val paperId = active.paperId
                        onDismiss()
                        onOpenPaper(paperId)
                    }
                }
            }
    } }
}

/** A white full screen for a code in both light and dark mode, as bright as the screen gets and awake for as long as it is open. */
@Composable
internal fun CodeDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val outerDensity = LocalDensity.current
    val outerConfig = LocalConfiguration.current
    FullScreenDialog(ground = PureCodeWhite, onDismiss = onDismiss) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        val hostWindow = LocalContext.current.findActivity()?.window
        LifecycleResumeEffect(dialogWindow, hostWindow) {
            val savedDialog = dialogWindow?.attributes?.screenBrightness
            val savedHost = hostWindow?.attributes?.screenBrightness
            dialogWindow?.let { w ->
                w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
                w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            hostWindow?.let { w ->
                w.attributes = w.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
                w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            onPauseOrDispose {
                dialogWindow?.let { w ->
                    w.attributes = w.attributes.apply {
                        screenBrightness = savedDialog ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    }
                    w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                hostWindow?.let { w ->
                    w.attributes = w.attributes.apply {
                        screenBrightness = savedHost ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    }
                    w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        val lightScheme = lightColorScheme().copy(
            primary = LightC.accentText,
            onPrimary = LightC.bg,
            background = PureCodeWhite,
            onBackground = LightC.text,
            surface = PureCodeWhite,
            onSurface = LightC.text,
            surfaceVariant = LightC.surface2,
            onSurfaceVariant = LightC.text2,
            outline = LightC.edge,
            secondary = LightC.text,
            error = LightC.accentText,
        )
        CompositionLocalProvider(
            LocalDensity provides outerDensity,
            LocalConfiguration provides outerConfig,
            LocalC provides LightC,
        ) {
            MaterialTheme(
                colorScheme = lightScheme,
                typography = Typography().copy(bodyLarge = T.body, bodyMedium = T.small),
            ) { content() }
        }
    }
}

@Composable
private fun BoardingPassFullPage(
    item: BoardingPassItem,
    files: List<FolderFile>,
    landscape: Boolean,
    big: Boolean,
    codeMax: Dp,
) {
    val align = if (landscape && !big) Alignment.Start else Alignment.CenterHorizontally
    val textAlign = if (landscape && !big) TextAlign.Start else TextAlign.Center

    val info: @Composable (Modifier) -> Unit = { mod ->
        Column(
            modifier = mod,
            horizontalAlignment = align,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = item.kindLabel.uppercase(),
                style = T.small.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
                color = LightSoftInk,
                textAlign = textAlign,
            )
            TicketWords(item, LightInk, LightSoftInk, LightC.amberText, 22.sp, textAlign, align)
            if (item.bring.isNotEmpty() || item.order.isNotEmpty()) Column(
                Modifier.padding(top = 10.dp).semantics(mergeDescendants = true) {}, horizontalAlignment = align, verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("Also have ready", style = T.small.copy(fontWeight = FontWeight.Bold), color = LightSoftInk, textAlign = textAlign)
                item.bring.forEach { Text(it, style = T.body, color = LightInk, textAlign = textAlign) }
                if (item.order.isNotEmpty()) Text((if (item.kindLabel == "Boarding pass") "Booking number " else "Order number ") + item.order, style = T.body, color = LightInk, textAlign = textAlign)
            }
            // Open paper stands under it on this screen.
            if (item.link) Text(BoardingPassDeck.LINK_NOTE, Modifier.padding(top = 10.dp), style = T.body, color = LightSoftInk, textAlign = textAlign)
        }
    }

    val code: @Composable (Modifier) -> Unit = { mod ->
        BoardingCodeBox(
            item = item,
            files = files,
            maxSide = codeMax,
            modifier = mod,
        )
    }

    when {
        landscape && !big -> Row(
            Modifier.fillMaxWidth(),
            // Longer words beside it do not push the code down behind the bar.
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            code(Modifier.weight(0.58f))
            info(Modifier.weight(0.42f))
        }
        else -> Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (big) 14.dp else 18.dp),
        ) {
            code(Modifier.fillMaxWidth())
            info(Modifier.fillMaxWidth())
        }
    }
}
