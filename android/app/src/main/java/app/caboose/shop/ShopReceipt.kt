package app.caboose.shop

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
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Turns a photo or PDF of a shop receipt into an order page with no delivery parts. */
object ShopReceipt {
    suspend fun add(ctx: Context, shoppingId: Long, how: String, from: List<Uri>, name: String): Long {
        val app = ctx.applicationContext
        val folderDao = FolderDesk.dao(app)
        val now = System.currentTimeMillis()
        val id = folderDao.insert(Folder(name = "Receipt", state = Folder.KEPT, createdAt = now, checkedAt = now))
        ShopDesk.dao(app).putPage(ShopPage(folderId = id, role = ShopPage.ORDER, parentId = shoppingId, number = "", shop = ""))
        try {
            FolderFiles.add(app, id, how, from, name)
            FolderDesk.rest(app, id).join()
            val paper = folderDao.mailsOnce(id).filter { it.isPaper && it.place == FolderMail.IN }.maxByOrNull { it.at }
            if (paper == null || paper.text.isBlank()) throw IllegalStateException("Could not read the receipt.")
            val work = FolderDesk.work(app)
            val model = work.model()
            val input = ReceiptRead.input(paper.text)
            val raw = model.ask(ReceiptRead.ASK, input) ?: model.ask(ReceiptRead.ASK, input)
                ?: throw IllegalStateException("Your server could not read the receipt.")
            val answer = runCatching {
                val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
                if (a < 0 || b < a) null else Json.parseToJsonElement(raw.substring(a, b + 1)).jsonObject
            }.getOrNull() ?: throw IllegalStateException("Your server could not read the receipt.")
            val accepted = ReceiptRead.accept(paper.text, answer, id, paper.id, paper.at)
            if (accepted.entries.isNotEmpty()) folderDao.insertEntries(accepted.entries)
            folderDao.setSaid(id, Folder.NONE)
            val item = accepted.entries.firstOrNull { it.kind == "item" }?.words?.ifBlank { null }
            val shown = listOf(accepted.shop.ifBlank { "Receipt" }, item).filterNotNull().joinToString(": ").take(120)
            work.rename(id, shown)
            return id
        } catch (e: CancellationException) {
            folderDao.setState(id, Folder.REMOVED)
            throw e
        } catch (e: Exception) {
            folderDao.setState(id, Folder.REMOVED)
            throw e
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShopReceiptSheet(shoppingId: Long, onClose: () -> Unit, onAdded: (Long) -> Unit, onFault: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by Prefs.get(ctx).flow.collectAsStateWithLifecycle()
    val lists by Catalog.lists.collectAsStateWithLifecycle()
    val canPictures = Router.vision(settings.chatModel, lists[settings.of(ModelJob.Chat).id]) != Tri.No
    var step by rememberSaveable { mutableStateOf("menu") }
    var busy by remember { mutableStateOf(false) }
    var pages by rememberSaveable { mutableStateOf(listOf<String>()) }
    var nextPhoto by rememberSaveable { mutableStateOf("") }

    fun put(how: String, from: List<Uri>, name: String = "", after: () -> Unit = {}) {
        if (from.isEmpty()) return
        scope.launch {
            busy = true
            try {
                val id = withContext(Dispatchers.IO) { ShopReceipt.add(ctx, shoppingId, how, from, name) }
                after()
                onClose()
                onAdded(id)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onFault(e.message.orEmpty().ifBlank { "The receipt could not be read." }) }
            finally { busy = false }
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
                when (step) {
                    "menu" -> {
                        Display("Add to Your shopping", 28)
                        SheetRow("A receipt", "A photo or a PDF from a shop") { step = "receipt" }
                    }
                    else -> {
                        Display("A receipt", 28)
                        if (busy) TaskLine("Reading the receipt")
                        else {
                            if (canPictures) {
                                SheetRow("Camera", "A photo of a receipt") { shoot() }
                                SheetRow("Photos", "A receipt you photographed before") { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                            }
                            SheetRow("File", "A PDF or a picture of a receipt") { filePick.launch(arrayOf("*/*")) }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            if (step != "menu" && !busy) {
                OutlineButton("Back", Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) { step = "menu" }
            } else {
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
