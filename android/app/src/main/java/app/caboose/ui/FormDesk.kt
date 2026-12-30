package app.caboose.ui

import android.content.Context
import android.net.Uri
import app.caboose.agent.AboutMe
import app.caboose.agent.TempChat
import app.caboose.data.AppDb
import app.caboose.data.Memory
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.StoredFile
import app.caboose.docs.Reading
import app.caboose.forms.FormCandidate
import app.caboose.forms.FormField
import app.caboose.forms.FormKind
import app.caboose.forms.FormNote
import app.caboose.forms.FormPdf
import app.caboose.forms.FormRules
import app.caboose.forms.FormRun
import app.caboose.forms.FormSay
import app.caboose.share.Kept
import app.caboose.share.ShareFiles
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/**
 * Controller for **Fill a form** cards in chat, mirroring [BillDesk].
 * All matching runs on the phone, edits never change About me unless Remember/Keep is tapped,
 * and Save filled copy writes a PDF to Files first with Share only on a second tap.
 */
class FormDesk(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val say: (String) -> Unit,
    private val shown: (String, Long) -> Unit,
    private val here: () -> BillDesk.Place,
) {
    val reading = MutableStateFlow<Reading?>(null)
    private var job: Job? = null
    private val lock = Mutex()

    fun stop() { job?.cancel() }

    /** Reads up to [FormNote.MAX_PAGES] photos or PDFs into a single form card in chat. */
    fun read(uris: List<Uri>, done: () -> Unit = {}) {
        if (uris.isEmpty()) return
        val capped = uris.take(FormNote.MAX_PAGES)
        if (uris.size > FormNote.MAX_PAGES) say("Up to ${FormNote.MAX_PAGES} pages per form.")
        val p = here()
        val before = job
        reading.value = Reading(NAME)
        job = scope.launch {
            before?.join()
            var copies: List<File> = emptyList()
            try {
                copies = withContext(Dispatchers.IO) { capped.mapNotNull(::copyTemp) }
                if (copies.size < capped.size) say("A picture could not be opened.")
                if (copies.isEmpty()) return@launch
                val made = safely {
                    FormRun.read(
                        ctx = ctx,
                        files = copies,
                        s = prefs.value,
                        db = p.db,
                        dir = p.dir,
                        temp = p.temp,
                        step = { n, of -> reading.value = Reading(NAME, n, of) },
                    )
                }
                if (made == null) {
                    say("Could not read this form. Take the photo again, or pick a PDF.")
                    return@launch
                }
                val chat = p.chat(CHAT_TITLE)
                val id = p.db.dao().insert(made.note.row(chat, System.currentTimeMillis(), made.firstPageFile?.path))
                shown(chat, id)
            } finally {
                reading.value = null
                withContext(NonCancellable + Dispatchers.IO) {
                    copies.forEach { it.delete() }
                    done()
                }
            }
        }
    }

    /** Reads what waits beside the text box as a form (images or PDFs from a share or Library). */
    fun attached(l: List<Attachment>) {
        if (l.isEmpty()) return
        val p = here()
        val before = job
        reading.value = Reading(NAME)
        job = scope.launch {
            before?.join()
            var copies: List<File> = emptyList()
            try {
                val docs = l.filterIsInstance<Attachment.Doc>()
                val imgs = l.filterIsInstance<Attachment.Image>().filter { i -> docs.none { it.id == i.of } }
                copies = withContext(Dispatchers.IO) { imgs.mapNotNull { copyTemp(it.uri) } }
                val pdfs = docs.mapNotNull { p.whole(it.id) }
                val all = (copies + pdfs).take(FormNote.MAX_PAGES)
                if (all.isEmpty()) { say("A picture or PDF could not be opened."); return@launch }
                val made = safely {
                    FormRun.read(
                        ctx = ctx,
                        files = all,
                        s = prefs.value,
                        db = p.db,
                        dir = p.dir,
                        temp = p.temp,
                        step = { n, of -> reading.value = Reading(NAME, n, of) },
                    )
                }
                if (made == null) {
                    say("Could not read this form. Take the photo again, or pick a PDF.")
                    return@launch
                }
                val chat = p.chat(CHAT_TITLE)
                val id = p.db.dao().insert(made.note.row(chat, System.currentTimeMillis(), made.firstPageFile?.path))
                shown(chat, id)
            } finally {
                reading.value = null
                withContext(NonCancellable + Dispatchers.IO) { copies.forEach { it.delete() } }
            }
        }
    }

    /** Adds more pages (up to [FormNote.MAX_PAGES]) to an existing form card in order. */
    fun addPages(m: Message, uris: List<Uri>) {
        if (uris.isEmpty()) return
        val p = here()
        val before = job
        reading.value = Reading(NAME)
        job = scope.launch {
            before?.join()
            var copies: List<File> = emptyList()
            try {
                copies = withContext(Dispatchers.IO) { uris.mapNotNull(::copyTemp) }
                if (copies.isEmpty()) { say("A picture could not be opened."); return@launch }
                lock.withLock {
                    withContext(NonCancellable) {
                        val now = p.db.dao().message(m.id) ?: return@withContext
                        val old = FormNote.of(now) ?: return@withContext
                        val next = safely {
                            FormRun.addPages(
                                ctx = ctx,
                                existing = old,
                                files = copies,
                                s = prefs.value,
                                db = p.db,
                                dir = p.dir,
                                temp = p.temp,
                                step = { n, of -> reading.value = Reading(NAME, n, of) },
                            )
                        } ?: return@withContext
                        p.db.dao().update(next.on(now))
                    }
                }
            } finally {
                reading.value = null
                withContext(NonCancellable + Dispatchers.IO) { copies.forEach { it.delete() } }
            }
        }
    }

    /** Replaces the crop of one blurry field after Retake. */
    fun retakeField(m: Message, fieldId: String, uri: Uri) {
        val p = here()
        reading.value = Reading("the field")
        scope.launch {
            var copy: File? = null
            try {
                copy = withContext(Dispatchers.IO) { copyTemp(uri) }
                val file = copy ?: run { say("A picture could not be opened."); return@launch }
                change(m) { old, place ->
                    FormRun.retakeField(ctx, old, fieldId, file, prefs.value, place.db, place.dir, place.temp)
                }
            } finally {
                reading.value = null
                withContext(NonCancellable + Dispatchers.IO) { copy?.delete() }
            }
        }
    }

    /** Retries the server read or a single failed page without duplicates or dropping typed answers. */
    fun retry(m: Message, onlyPage: Int? = null) {
        val p = here()
        val before = job
        reading.value = Reading(NAME)
        job = scope.launch {
            before?.join()
            try {
                lock.withLock {
                    withContext(NonCancellable) {
                        val now = p.db.dao().message(m.id) ?: return@withContext
                        val old = FormNote.of(now) ?: return@withContext
                        val next = safely {
                            FormRun.retry(ctx, old, prefs.value, p.db, p.dir, p.temp, onlyPage = onlyPage)
                        } ?: return@withContext
                        p.db.dao().update(next.on(now))
                    }
                }
            } finally {
                reading.value = null
            }
        }
    }

    fun copyField(m: Message, fieldId: String) = change(m) { n, _ -> FormRules.applyCopy(n, fieldId) }

    fun confirmAndCopy(m: Message, fieldId: String) = change(m) { n, _ -> FormRules.applyConfirmAndCopy(n, fieldId) }

    fun notSure(m: Message, fieldId: String) = change(m) { n, _ -> FormRules.applyNotSure(n, fieldId) }

    fun markDone(m: Message, fieldId: String) = change(m) { n, _ -> FormRules.applyMarkDone(n, fieldId) }

    fun toggleOriginal(m: Message) = change(m) { n, _ -> FormRules.toggleOriginal(n) }

    fun pickChild(m: Message, fieldId: String, candidate: FormCandidate) = change(m) { n, p ->
        val picked = FormRules.applyPickChild(n, fieldId, candidate)
        FormRun.matchOnPhone(ctx, picked, p.db, p.temp, LocalDate.now(), excludeMessageId = m.id)
    }

    /**
     * Saves an edited or typed answer on this form. Updates About me ONLY when [remember] is true
     * and the chat is not temporary, and returns an Undo callback through [onUndo].
     */
    fun edit(
        m: Message,
        fieldId: String,
        newValue: String,
        remember: Boolean,
        markCopied: Boolean = true,
        onUndo: (String, suspend () -> Unit) -> Unit = { _, _ -> },
    ) {
        val p = here()
        scope.launch {
            var undoText = ""
            var undoAction: (suspend () -> Unit)? = null
            lock.withLock {
                withContext(NonCancellable) {
                    val nowMsg = p.db.dao().message(m.id) ?: return@withContext
                    val note = FormNote.of(nowMsg) ?: return@withContext
                    val oldField = note.fields.firstOrNull { it.id == fieldId } ?: return@withContext
                    val safeOld = FormRules.enforcePrivacy(oldField)
                    val today = LocalDate.now()
                    val cleaned = newValue.trim()
                    val canSaveMemory = remember && !p.temp && cleaned.isNotEmpty() &&
                        safeOld.state != app.caboose.forms.FormState.Locked &&
                        safeOld.state != app.caboose.forms.FormState.SignByHand

                    var memoryId = 0L
                    var previousMemory: Memory? = null
                    var insertedNew = false

                    if (canSaveMemory) {
                        val label = FormRules.displayLabel(safeOld, note.setLanguage, false).first
                        val dao = p.db.dao()
                        val existing = dao.memoriesOnce()
                        val match = existing.firstOrNull { !it.never && it.id == safeOld.sourceMemoryId && safeOld.sourceMemoryId > 0 }
                            ?: existing.firstOrNull {
                                !it.never && !AboutMe.packs(it) &&
                                    FormRules.normalize(it.text.substringBefore(':')) == FormRules.normalize(label)
                            }
                        val topic = if (safeOld.kind == FormKind.Address) "home" else AboutMe.OTHER
                        val text = "$label: $cleaned"
                        val ts = System.currentTimeMillis()
                        if (match != null) {
                            previousMemory = match
                            memoryId = match.id
                            dao.update(match.copy(text = text, source = "you", createdAt = ts, chat = m.conversationId))
                        } else {
                            insertedNew = true
                            memoryId = dao.insert(Memory(text = text, source = "you", createdAt = ts, topic = topic, chat = m.conversationId))
                        }
                        undoText = "Saved \"$label\" to About me."
                        val capturedInserted = insertedNew
                        val capturedMemId = memoryId
                        val capturedPrev = previousMemory
                        val capturedOldField: FormField = safeOld
                        undoAction = {
                            lock.withLock {
                                withContext(NonCancellable) {
                                    if (capturedInserted) p.db.dao().deleteMemory(capturedMemId)
                                    else if (capturedPrev != null) p.db.dao().update(capturedPrev)
                                    val freshMsg = p.db.dao().message(m.id) ?: return@withContext
                                    val freshNote = FormNote.of(freshMsg) ?: return@withContext
                                    p.db.dao().update(FormRules.applyUndoRemember(freshNote, fieldId, capturedOldField).on(freshMsg))
                                }
                            }
                        }
                    }

                    val updated = FormRules.applyEdit(
                        note = note,
                        fieldId = fieldId,
                        newValue = cleaned,
                        remember = canSaveMemory,
                        today = today,
                        memoryId = memoryId,
                        markCopied = markCopied,
                    )
                    p.db.dao().update(updated.on(nowMsg))
                }
            }
            val act = undoAction
            if (act != null && undoText.isNotEmpty()) onUndo(undoText, act)
        }
    }

    /** Splits a two-form batch into two separate cards so pages from different forms are never mixed. */
    fun splitBatch(m: Message) {
        val p = here()
        scope.launch {
            lock.withLock {
                withContext(NonCancellable) {
                    val nowMsg = p.db.dao().message(m.id) ?: return@withContext
                    val note = FormNote.of(nowMsg) ?: return@withContext
                    val split = note.splitBatch ?: return@withContext
                    val firstSet = split.firstPages.toSet()
                    val secondSet = split.secondPages.toSet()

                    val firstPages = note.pages.filter { it.number in firstSet }.sortedBy { it.number }
                    val secondPages = note.pages.filter { it.number in secondSet }.sortedBy { it.number }

                    val firstFields = note.fields.filter { it.page in firstSet }
                        .sortedWith(compareBy({ it.page }, { it.number }))
                        .mapIndexed { idx, f -> f.copy(number = idx + 1) }
                    val secondFields = note.fields.filter { it.page in secondSet }
                        .sortedWith(compareBy({ it.page }, { it.number }))
                        .mapIndexed { idx, f -> f.copy(number = idx + 1) }

                    val firstNote = note.copy(
                        title = split.firstTitle.ifBlank { note.title },
                        totalPages = firstPages.size.coerceAtLeast(1),
                        pages = firstPages,
                        fields = firstFields,
                        splitBatch = null,
                    )
                    val secondNote = note.copy(
                        title = split.secondTitle.ifBlank { "Paper form" },
                        totalPages = secondPages.size.coerceAtLeast(1),
                        pages = secondPages,
                        fields = secondFields,
                        splitBatch = null,
                        createdAt = System.currentTimeMillis(),
                    )
                    val dir = nowMsg.mediaPath?.substringBeforeLast('/')
                    val secondFirstPath = secondPages.firstOrNull { it.file.isNotEmpty() }?.file?.let { f ->
                        if (dir != null) "$dir/$f" else null
                    }
                    p.db.dao().update(firstNote.on(nowMsg))
                    p.db.dao().insert(secondNote.row(nowMsg.conversationId, System.currentTimeMillis(), secondFirstPath))
                }
            }
        }
    }

    /**
     * Generates a reference PDF on this phone and saves it to Files (never auto-filled, never signed,
     * omitting locked fields and signature boxes). Does not open the share sheet until a second tap.
     */
    fun saveFilledCopy(m: Message) {
        val p = here()
        scope.launch {
            val savedName = lock.withLock {
                withContext(NonCancellable + Dispatchers.IO) {
                    val nowMsg = p.db.dao().message(m.id) ?: return@withContext null
                    val note = FormNote.of(nowMsg) ?: return@withContext null
                    if (!FormRules.canSaveFilledCopy(note.fields)) return@withContext null

                    val today = LocalDate.now()
                    val baseName = FormRules.pdfFileName(note.title, today)
                    val displayName = "$baseName.pdf"
                    val fileName = "form_copy_${System.nanoTime()}.pdf"
                    val dir = p.dir.apply { mkdirs() }
                    val outFile = File(dir, fileName)
                    val ok = runCatching {
                        outFile.outputStream().use { out -> FormPdf.write(note, dir, out, today) }
                    }.isSuccess
                    if (!ok) {
                        outFile.delete()
                        return@withContext null
                    }

                    val fileId = if (p.temp) {
                        0L
                    } else {
                        p.db.dao().insert(
                            StoredFile(
                                path = outFile.path,
                                name = displayName,
                                mime = ShareFiles.PDF,
                                size = outFile.length(),
                                source = "saved",
                                createdAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    val updated = note.copy(
                        savedPdfFile = outFile.path,
                        savedPdfId = fileId,
                        savedPdfName = displayName,
                    )
                    p.db.dao().update(updated.on(nowMsg))
                    displayName
                }
            }
            if (savedName != null) {
                say("${FormSay.COPY_SAVED_PREFIX}$savedName")
            } else {
                say("Could not save the copy.")
            }
        }
    }

    /** Second tap: opens the Android share sheet for the already-saved filled copy PDF. */
    fun shareSavedCopy(m: Message) {
        val note = FormNote.of(m) ?: return
        val file = note.savedPdfFile.takeIf { it.isNotEmpty() }?.let(::File)?.takeIf(File::isFile)
        if (file == null) {
            say(ShareFiles.GONE)
            return
        }
        val kept = runCatching {
            Kept(
                uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", file),
                name = note.savedPdfName.ifBlank { file.name },
                mime = ShareFiles.PDF,
            )
        }.getOrNull() ?: run {
            say(ShareFiles.Sent.NO_FILE.why)
            return
        }
        ShareFiles.startOrSay(ctx, ShareFiles.send(ctx, kept), choose = true, say = say)
    }

    fun tell(s: String) = say(s)

    private fun change(m: Message, f: suspend (FormNote, BillDesk.Place) -> FormNote) {
        val p = here()
        scope.launch {
            lock.withLock {
                withContext(NonCancellable) {
                    val now = p.db.dao().message(m.id) ?: return@withContext
                    val old = FormNote.of(now) ?: return@withContext
                    val next = f(old, p)
                    if (next != old) p.db.dao().update(next.on(now))
                }
            }
        }
    }

    private suspend fun <T> safely(f: suspend () -> T): T? =
        try { f() } catch (e: CancellationException) { throw e } catch (_: OutOfMemoryError) { null } catch (_: Exception) { null }

    private fun copyTemp(uri: Uri): File? = runCatching {
        File(ctx.cacheDir, "${TempChat.SHARED}form-${System.nanoTime()}").also { f ->
            (ctx.contentResolver.openInputStream(uri) ?: error("closed")).use { input ->
                f.outputStream().use { input.copyTo(it) }
            }
        }
    }.getOrNull()

    private companion object {
        const val NAME = "the form"
        const val CHAT_TITLE = "Form"
    }
}
