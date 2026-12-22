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
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.folders.BoardingPassDeck
import app.caboose.folders.BoardingPassItem
import app.caboose.folders.FolderFile
import app.caboose.folders.FolderFiles
import app.caboose.folders.Pass
import app.caboose.folders.TravelCodeFormat
import app.caboose.folders.TravelCodeScanner
import com.google.zxing.common.BitMatrix
import kotlinx.coroutines.Dispatchers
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

private fun boardingWhoLine(item: BoardingPassItem): String = when {
    item.who.isNotEmpty() && item.seat.isNotEmpty() -> "${item.who}, seat ${item.seat}"
    item.who.isNotEmpty() -> item.who
    item.seat.isNotEmpty() -> "Seat ${item.seat}"
    else -> ""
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
    onOpenFull: (Int) -> Unit,
    onOpenPaper: (Long) -> Unit,
) {
    val passes = deck.passes
    if (passes.isEmpty()) return
    val pager = rememberPagerState(
        initialPage = deck.initialIndex.coerceIn(0, passes.lastIndex),
        pageCount = { passes.size },
    )
    val scope = rememberCoroutineScope()
    val current = pager.currentPage.coerceIn(0, passes.lastIndex)
    val active = passes[current]
    val big = bigText()

    Panel {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BoardingPassHeader(
                label = active.kindLabel,
                current = current,
                total = passes.size,
                stacked = big && passes.size > 1,
                ink = C.text,
                softInk = C.text2,
                disabledInk = C.text3.copy(alpha = 0.45f),
                onPrev = { scope.launch { pager.animateScrollToPage((current - 1).coerceAtLeast(0)) } },
                onNext = { scope.launch { pager.animateScrollToPage((current + 1).coerceAtMost(passes.lastIndex)) } },
            )

            if (passes.size == 1) {
                BoardingPassCardContent(passes[0], files, { onOpenFull(0) }) { onOpenPaper(passes[0].paperId) }
            } else {
                val actions = buildList {
                    if (current > 0) add(CustomAccessibilityAction("Previous pass") { scope.launch { pager.animateScrollToPage(current - 1) }; true })
                    if (current < passes.lastIndex) add(CustomAccessibilityAction("Next pass") { scope.launch { pager.animateScrollToPage(current + 1) }; true })
                }
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxWidth().semantics { customActions = actions },
                    verticalAlignment = Alignment.Top,
                ) { i ->
                    BoardingPassCardContent(passes[i], files, { onOpenFull(i) }) { onOpenPaper(passes[i].paperId) }
                }
            }

            OutlineButton("Show full screen", Modifier.fillMaxWidth()) { onOpenFull(current) }
        }
    }
}

@Composable
private fun BoardingPassHeader(
    label: String,
    current: Int,
    total: Int,
    stacked: Boolean,
    ink: Color,
    softInk: Color,
    disabledInk: Color,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    if (stacked) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Stencil(label, ink)
            BoardingPagerControls(current, total, ink, softInk, disabledInk, onPrev, onNext)
        }
    } else {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Stencil(label, ink, modifier = Modifier.weight(1f, fill = false))
            if (total > 1) {
                BoardingPagerControls(current, total, ink, softInk, disabledInk, onPrev, onNext)
            }
        }
    }
}

@Composable
private fun BoardingPagerControls(
    current: Int,
    total: Int,
    ink: Color,
    softInk: Color,
    disabledInk: Color,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    val countText = "${current + 1} of $total"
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
        Text(
            text = countText,
            style = T.small.copy(fontWeight = FontWeight.SemiBold),
            color = softInk,
            modifier = Modifier.semantics { contentDescription = "Pass $countText" },
        )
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

@Composable
private fun BoardingPassCardContent(
    item: BoardingPassItem,
    files: List<FolderFile>,
    onOpenFull: () -> Unit,
    onOpenPaper: () -> Unit,
) {
    val whoLine = boardingWhoLine(item)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BoardingCodeBox(
            item = item,
            files = files,
            maxSide = Dp.Unspecified,
            onClick = onOpenFull,
            onOpenPaper = onOpenPaper,
        )
        if (item.title.isNotEmpty() || item.whenLine.isNotEmpty() || item.placeLine.isNotEmpty() || whoLine.isNotEmpty()) {
            Column(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (item.title.isNotEmpty()) {
                    Text(item.title, style = T.bold.copy(fontSize = 18.sp, lineHeight = 23.sp), color = C.text)
                }
                if (item.whenLine.isNotEmpty()) {
                    Text(nbsp(item.whenLine), style = T.body, color = C.text)
                }
                if (item.placeLine.isNotEmpty()) {
                    Text(item.placeLine, style = T.body, color = C.text2)
                }
                if (whoLine.isNotEmpty()) {
                    Text(whoLine, style = T.bold, color = C.text)
                }
            }
        }
    }
}

/**
 * Full-screen pass view: always pure white in both light and dark mode, wraps inner UI
 * in `CabooseTheme("light")` for dark-on-white controls, boosts screen brightness to max
 * and keeps screen awake while active (restoring both on pause/dispose), adapts to rotation
 * and largest text (placing the code above metadata when text is enlarged).
 */
@Composable
internal fun BoardingPassFullDialog(
    passes: List<BoardingPassItem>,
    start: Int,
    files: List<FolderFile>,
    onOpenPaper: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    if (passes.isEmpty()) return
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
            ) {
            val pager = rememberPagerState(
                initialPage = start.coerceIn(0, passes.lastIndex),
                pageCount = { passes.size },
            )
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
                            softInk = LightSoftInk,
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
            }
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
    val whoLine = boardingWhoLine(item)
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
            if (item.title.isNotEmpty()) {
                Text(
                    text = item.title,
                    style = T.bold.copy(fontSize = 22.sp, lineHeight = 28.sp),
                    color = LightInk,
                    textAlign = textAlign,
                )
            }
            if (item.whenLine.isNotEmpty()) {
                Text(
                    text = nbsp(item.whenLine),
                    style = T.body,
                    color = LightInk,
                    textAlign = textAlign,
                )
            }
            if (item.placeLine.isNotEmpty()) {
                Text(
                    text = item.placeLine,
                    style = T.small,
                    color = LightSoftInk,
                    textAlign = textAlign,
                )
            }
            if (whoLine.isNotEmpty()) {
                Text(
                    text = whoLine,
                    style = T.bold.copy(fontSize = 18.sp, lineHeight = 24.sp),
                    color = LightInk,
                    textAlign = textAlign,
                )
            }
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
            verticalAlignment = Alignment.CenterVertically,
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
