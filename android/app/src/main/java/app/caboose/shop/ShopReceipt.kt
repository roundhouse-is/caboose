package app.caboose.shop

import app.caboose.folders.FolderPapers

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.caboose.agent.Catalog
import app.caboose.agent.Router
import app.caboose.agent.Tri
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.MailText
import app.caboose.scan.ScanPlan
import app.caboose.scan.rememberPaperScanner
import app.caboose.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Keeps a receipt photo or PDF on the phone first; its reading waits in the small list. */
object ShopReceipt {
    data class Kept(val id: Long, val existed: Boolean)

    /** Repair and adding a receipt take turns, so a half-made row is never repaired while it is being added. */
    private val one = Mutex()
    private const val NOT_KEPT = "Nothing was kept. Make some room, then add it again."

    private fun hash(bytes: List<ByteArray>): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        bytes.forEach { md.update(it) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun read(ctx: Context, from: List<Uri>): List<ByteArray> = from.map { u ->
        val stream = runCatching { ctx.contentResolver.openInputStream(u) }.getOrNull()
            ?: throw PaperFault("This file could not be opened.")
        val b = runCatching { stream.use { it.readBytes() } }.getOrNull()
            ?: throw PaperFault("Only PDF files, pictures and passes can be kept here.")
        if (b.size > FolderPapers.MAX_MB * 1024L * 1024L) throw PaperFault("This file is larger than ${FolderPapers.MAX_MB} MB, so it cannot be kept here.")
        b
    }

    private suspend fun existing(ctx: Context, key: String): Long? {
        val dao = FolderDesk.dao(ctx); val shop = ShopDesk.dao(ctx)
        shop.pageByReceiptKey(key)?.let { p -> if (dao.one(p.folderId)?.state == Folder.KEPT) return p.folderId }
        shop.waitingByKey(key)?.let { w -> if (dao.one(w.ref)?.state == Folder.KEPT) return w.ref }
        return null
    }

    /** Puts back rows that a kill during adding left half made: an empty receipt row goes, a kept file without its waiting entry gets one. */
    suspend fun repair(ctx: Context) = one.withLock {
        val app = ctx.applicationContext
        val folderDao = FolderDesk.dao(app)
        val shop = ShopDesk.dao(app)
        var changed = false
        for (page in shop.allPages()) {
            if (page.role != ShopPage.ORDER) continue
            val f = folderDao.one(page.folderId) ?: continue
            if (f.state != Folder.KEPT) continue
            val mails = folderDao.mailsOnce(f.id)
            val papers = mails.filter { it.isPaper && it.added && it.place == FolderMail.IN }
            val receipt = page.receiptKey.isNotEmpty() || (f.name == "Receipt" && mails.all { it.isPaper })
            if (!receipt || shop.waitingFor(f.id) != null) continue
            if (papers.isEmpty()) {
                if (mails.isEmpty() && FolderPapers.counted(mails, folderDao.entriesOnce(f.id)).isEmpty()) {
                    folderDao.setState(f.id, Folder.REMOVED)
                    changed = true
                }
            } else if (papers.all { it.readAt == 0L }) {
                val at = papers.maxOf { it.at }
                val key = page.receiptKey.ifBlank { "repair:${f.id}" }
                shop.insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = f.id, key = key, since = at, failures = 0, nextAt = at))
                changed = true
            }
        }
        if (changed) runCatching { FolderFiles.tidy(app) }
    }

    /** Stores the file in its own order row and adds one waiting entry for it. A failure leaves no row behind. */
    suspend fun keep(ctx: Context, shoppingId: Long, how: String, from: List<Uri>, name: String): Kept = one.withLock {
        val app = ctx.applicationContext
        val bytes = read(ctx, from)
        val key = hash(bytes)
        val existed = withContext(Dispatchers.IO) { existing(app, key) }
        if (existed != null) return@withLock Kept(existed, true)
        val folderDao = FolderDesk.dao(app)
        val shopDao = ShopDesk.dao(app)
        val now = System.currentTimeMillis()
        val id = folderDao.insert(Folder(name = "Receipt", state = Folder.KEPT, createdAt = now, checkedAt = now))
        shopDao.putPage(ShopPage(folderId = id, role = ShopPage.ORDER, parentId = shoppingId, number = "", shop = "", receiptKey = key))
        try {
            FolderFiles.add(app, id, how, from, name, rest = false)
            val paper = folderDao.mailsOnce(id).filter { it.isPaper && it.place == FolderMail.IN }.maxByOrNull { it.at }
                ?: throw PaperFault(NOT_KEPT)
            if (shopDao.waitingFor(id) == null) {
                shopDao.insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = id, key = key, since = now, failures = 0, nextAt = now))
            }
            WaitingJob.kick(app)
            Kept(id, false)
        } catch (e: CancellationException) {
            folderDao.setState(id, Folder.REMOVED)
            runCatching { FolderFiles.tidy(app) }
            throw e
        } catch (e: Exception) {
            folderDao.setState(id, Folder.REMOVED)
            runCatching { FolderFiles.tidy(app) }
            throw when {
                e is PaperFault && !e.message.orEmpty().startsWith("This phone has too little free space") -> e
                else -> PaperFault(NOT_KEPT)
            }
        }
    }

    /** Takes a waiting receipt and its file out, with Undo that restores both the row and its waiting entry. */
    suspend fun takeOut(ctx: Context, folderId: Long): (suspend () -> Unit)? {
        val app = ctx.applicationContext
        val dao = FolderDesk.dao(app); val shop = ShopDesk.dao(app)
        val f = dao.one(folderId) ?: return null
        if (f.state != Folder.KEPT) return null
        val waiting = shop.waitingFor(folderId) ?: return null
        if (dao.mailsOnce(folderId).any { !it.isPaper }) return null
        val restored = WaitingDesk.withoutCountedTry(waiting)
        dao.setState(folderId, Folder.REMOVED)
        shop.dropWaitingFor(folderId)
        runCatching { FolderFiles.tidy(app) }
        WaitingJob.resume(app)
        return {
            dao.setState(folderId, Folder.KEPT)
            shop.insertWaiting(restored.copy(id = 0))
            WaitingJob.kick(app)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShopReceiptSheet(shoppingId: Long, onClose: () -> Unit, onAdded: (ShopReceipt.Kept) -> Unit, onOpenOrder: (Long) -> Unit, onFault: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val canPictures = Router.vision(settings.chatModel, lists[settings.of(ModelJob.Chat).id]) != Tri.No
    var busy by remember { mutableStateOf(false) }
    var fault by remember { mutableStateOf("") }
    var duplicate by remember { mutableStateOf<Long?>(null) }
    var duplicateTitle by remember { mutableStateOf("") }
    var pages by rememberSaveable { mutableStateOf(listOf<String>()) }
    var nextPhoto by rememberSaveable { mutableStateOf("") }

    fun put(how: String, from: List<Uri>, name: String = "", after: () -> Unit = {}) {
        if (from.isEmpty()) return
        busy = true
        fault = ""
        scope.launch {
            try {
                // Closing the sheet while the file is kept must not cancel the keeping or remove the file.
                val kept = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { ShopReceipt.keep(ctx, shoppingId, how, from, name) }
                if (kept.existed) {
                    duplicateTitle = withContext(Dispatchers.IO) {
                        val app = ctx.applicationContext
                        val folderDao = FolderDesk.dao(app)
                        val shopDao = ShopDesk.dao(app)
                        val f = folderDao.one(kept.id)
                        val page = shopDao.page(kept.id)
                        val mails = folderDao.mailsOnce(kept.id)
                        if (f != null && page != null) ShopOrders.rowTitle(f, page, mails, FolderPapers.counted(mails, folderDao.entriesOnce(kept.id)), shopDao.waitingFor(kept.id) != null)
                        else f?.shown.orEmpty()
                    }
                    duplicate = kept.id
                    busy = false
                    after()
                    return@launch
                }
                after()
                onClose()
                onAdded(kept)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { fault = e.message.orEmpty().ifBlank { "Nothing was kept. Make some room, then add it again." }; busy = false }
        }
    }
    val take = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) pages = pages + nextPhoto }
    fun camera() {
        val f = File(ctx.cacheDir, "camera").apply { mkdirs() }.resolve("page-${System.nanoTime()}.jpg")
        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        nextPhoto = f.path
        try { take.launch(u) } catch (_: Exception) { onFault("No camera app found.") }
    }
    val allowCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) camera() else onFault("Camera is blocked. You can allow it in the settings of Android.")
    }
    fun shootPlain() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera()
        else allowCamera.launch(Manifest.permission.CAMERA)
    }
    val scanPaper = rememberPaperScanner(
        onDelivered = { res -> put(FolderMail.CAMERA, ScanPlan.paperInputs(res.pdf, res.pages, FolderPapers.PER_MAIL)) },
        onFallback = ::shootPlain,
    )
    fun shoot() = scanPaper(ScanPlan.requestForReceipt(FolderPapers.PER_MAIL))
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(FolderPapers.PER_MAIL)) { l ->
        put(FolderMail.SHARED, l, if (l.size == 1) fileName(ctx, l[0]) else "")
    }
    val filePick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        u?.let { put(FolderMail.SHARED, listOf(it), fileName(ctx, it)) }
    }

    if (pages.isNotEmpty() && !busy) {
        fun clear() { pages.forEach { File(it).delete() }; pages = emptyList() }
        PickSheet(if (pages.size == 1) "1 page" else "${pages.size} pages", ::clear) {
            PrimaryButton("Put it in", Modifier.fillMaxWidth()) { put(FolderMail.CAMERA, pages.map { Uri.fromFile(File(it)) }, after = ::clear) }
            if (pages.size < FolderPapers.PER_MAIL) OutlineButton("Another page", Modifier.fillMaxWidth()) { shootPlain() }
            OutlineButton("Take the last one again", Modifier.fillMaxWidth()) { File(pages.last()).delete(); pages = pages.dropLast(1); shootPlain() }
        }
        return
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = wholeSheet(), containerColor = C.bg, contentColor = C.text, shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (duplicate != null) {
                    Display("This receipt is here already", 28)
                    if (duplicateTitle.isNotBlank()) Text(duplicateTitle, style = T.body, color = C.text2)
                    ButtonPair(Modifier.padding(vertical = 8.dp)) {
                        OutlineButton("Close") { onClose() }
                        PrimaryButton("Open it") { onClose(); onOpenOrder(duplicate!!) }
                    }
                } else {
                    Display("A receipt or invoice", 28)
                    if (busy) TaskLine("Keeping the receipt")
                    else {
                        Text("It stays on your phone. Your server gets the picture once, to read it.", style = T.small, color = C.text2)
                        if (fault.isNotBlank()) Text(fault, style = T.body, color = C.accentText)
                        if (canPictures) {
                            SheetRow("Camera", "One page after the other") { shoot() }
                            SheetRow("Photos", "A receipt you photographed before") { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                        }
                        SheetRow("File", "A PDF or a picture") { filePick.launch(arrayOf("*/*")) }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            if (duplicate == null && !busy) {
                Spacer(Modifier.height(8.dp))
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
