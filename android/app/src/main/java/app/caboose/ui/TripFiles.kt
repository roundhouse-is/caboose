package app.caboose.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.FileProvider
import app.caboose.docs.DocScan
import app.caboose.folders.*
import app.caboose.mail.MailFiles
import app.caboose.share.Kept
import app.caboose.share.ShareFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What a file is in a word or two, then its name. */
internal fun kind(f: FolderFile) = when (f.mime) { FolderFile.PDF -> "PDF"; FolderFile.PASS -> "Pass"; else -> "Picture" }

/** Opens [f]. Its name is said only where there are two of a kind. */
@Composable
internal fun FileAction(f: FolderFile, named: Boolean, onOpen: (FolderFile) -> Unit) {
    val short = kind(f).let { if (it == "PDF") it else it.lowercase() }
    TextAction("Open " + if (!named || f.name.isBlank()) short else if (f.name.length > 28) f.name.take(18) + "…" + f.name.takeLast(8) else f.name, C.text, "Open $short ${f.name}") { onOpen(f) }
}

/** [l] without a file that is gone: nothing can open it, and the words of its paper stay. */
@Composable
internal fun there(l: List<FolderFile>): List<FolderFile> { val ctx = LocalContext.current; return remember(l) { l.filter { FolderFiles.file(ctx, it).isFile } } }

/** Shows [file] in another app, or says why it does not. An app that got a file that is gone would show nothing. */
internal fun openElsewhere(ctx: android.content.Context, file: File, f: FolderFile) {
    val k = try {
        require(file.isFile)
        if (f.mime == FolderFile.PDF || f.mime.startsWith("image/")) {
            val diskName = app.caboose.share.ChatText.fileName(f.name.substringBeforeLast('.'), or = file.nameWithoutExtension) + file.extension.let { if (it.isEmpty()) "" else ".$it" }
            ShareFiles.copyStripped(ctx, ShareFiles.folder(ctx, null), diskName, f.mime, file)
        } else {
            Kept(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file, f.name.ifBlank { file.name }), f.name, f.mime)
        }
    } catch (_: Exception) {
        ShareFiles.tell(ctx, ShareFiles.GONE); return
    }
    ShareFiles.startOrSay(ctx, ShareFiles.view(k), false)
}

/** A paper over the whole screen, from the phone alone. */
@Composable
internal fun FolderFileView(f: FolderFile, onClose: () -> Unit) {
    val ctx = LocalContext.current; val file = remember(f.id) { FolderFiles.file(ctx, f) }; var large by rememberSaveable { mutableStateOf(false) }
    FullScreenDialog(C.bg, onClose) {
        Column(Modifier.fillMaxSize().background(C.bg).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Ic.Close, "Close", onClick = onClose)
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                    if (f.mime != FolderFile.PASS) TextAction(if (large) "Smaller" else "Larger", C.text) { large = !large }
                    TextAction("Open in another app", C.text) { openElsewhere(ctx, file, f) }
                }
            }
            when (f.mime) { FolderFile.PASS -> PassView(file); FolderFile.PDF -> Sheets(file, large); else -> Sheet(large) { w -> FileImage(file.path, Modifier.width(w), 2048, f.name) } }
        }
    }
}

@Composable
private fun Broken() = Text("This file cannot be shown here. Try another app.", style = T.body, color = C.text, modifier = Modifier.padding(16.dp))

@Composable
private fun Sheet(large: Boolean, content: @Composable (androidx.compose.ui.unit.Dp) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val w = if (large) maxWidth * 2 else maxWidth
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) { content(w) }
}

@Composable
internal fun Sheets(file: File, large: Boolean) {
    val pages by produceState<Int?>(null, file) { value = withContext(Dispatchers.IO) { runCatching { DocScan.opened(file) { it.pageCount } }.getOrDefault(0) } }
    if (pages == 0) { Broken(); return }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val w = if (large) maxWidth * 2 else maxWidth; val px = with(LocalDensity.current) { w.roundToPx() }
        LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).width(w), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items((0 until (pages ?: 0)).toList()) { i ->
                val page by produceState<Bitmap?>(null, file, i, px) { value = withContext(Dispatchers.IO) { runCatching { DocScan.opened(file) { r -> r.openPage(i).use { p ->
                    Bitmap.createBitmap(px, (px.toLong() * p.height / p.width.coerceAtLeast(1)).toInt().coerceIn(1, px * 4), Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(AndroidColor.WHITE); p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                } } }.getOrNull() } }
                page?.let { Image(it.asImageBitmap(), "Page ${i + 1} of $pages", Modifier.width(w), contentScale = ContentScale.FillWidth) } ?: Box(Modifier.width(w).height(w * 1.4f).background(Color.White))
            }
        }
    }
}

/** The code is black on white in both themes, with the light of the screen turned up, so that a scanner reads it. */
@Composable
internal fun PassView(file: File) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(window) { window?.attributes = window?.attributes?.apply { screenBrightness = 1f }; onDispose { } }
    val got by produceState<Pair<Boolean, Pass?>>(false to null, file) { value = true to withContext(Dispatchers.IO) { Pass.of(file) } }
    val (done, p) = got
    if (p == null) { if (done) Broken(); return }
    val code = remember(p) { p.code()?.let { m -> Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888).apply { setPixels(IntArray(m.width * m.height) { if (m[it % m.width, it / m.width]) AndroidColor.BLACK else AndroidColor.WHITE }, 0, m.width, 0, 0, m.width, m.height) } } }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column { Text(p.from, style = T.small, color = C.text2); Text(p.title, style = T.bold, color = C.text) }
        if (code != null) Column(Modifier.fillMaxWidth().background(Color.White).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // One line of a bar code is as high as it is drawn.
            if (code.height == 1) Image(code.asImageBitmap(), "The code to scan", Modifier.fillMaxWidth().height(110.dp), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None)
            else Image(code.asImageBitmap(), "The code to scan", Modifier.fillMaxWidth(if (code.width > code.height * 3 / 2) 1f else 0.85f).aspectRatio(code.width.toFloat() / code.height), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.None)
            if (p.alt.isNotEmpty()) Text(p.alt, style = T.body, color = Color.Black, textAlign = TextAlign.Center)
        } else Text("This pass has no code to scan.", style = T.body, color = C.text)
        Panel { p.fields.forEachIndexed { i, (k, v) -> if (i > 0) Rule(); Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) { if (k.isNotEmpty()) Text(k, style = T.small, color = C.text2); Text(v, style = T.bold, color = C.text) } } }
    }
}
