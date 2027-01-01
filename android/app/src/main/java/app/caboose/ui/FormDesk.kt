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
import app.caboose.forms.FormLanguagePackPrompt
import app.caboose.forms.FormNote
import app.caboose.forms.FormOnDeviceHub
import app.caboose.forms.FormPdf
import app.caboose.forms.FormRules
import app.caboose.forms.FormRun
import app.caboose.forms.FormSay
import app.caboose.forms.FormTranslate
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
    val settings get() = prefs.flow
    private var job: Job? = null
    private val lock = Mutex()

    fun stop() { job?.cancel() }

    /** Cancels an active translation run while keeping every finished batch already stored. */
    fun cancelTranslation(m: Message) {
        job?.cancel()
        // If no job is active (e.g., after a process restart), mark any lingering progress banner stopped.
        if (job?.isActive != true) {
            change(m) { n, _ ->
                val p = n.translationProgress ?: return@change n
                if (p.stopped) n
                else FormTranslate.applyLanguage(n.copy(translationProgress = p.copy(stopped = true)), n.setLanguage)
            }
        }
    }

    /** Reads up to [FormNote.MAX_PAGES] photos or PDFs into a single form card in chat, updating progressively per batch. */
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
            var insertedId = 0L
            var chatId = ""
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
                        onProgress = { partial ->
                            lock.withLock {
                                withContext(NonCancellable) {
                                    if (insertedId == 0L) {
                                        chatId = p.chat(CHAT_TITLE)
                                        val firstPath = partial.pages.firstOrNull { it.file.isNotEmpty() }?.file?.let { File(p.dir, it).path }
                                        insertedId = p.db.dao().insert(partial.row(chatId, System.currentTimeMillis(), firstPath))
                                        shown(chatId, insertedId)
                                    } else {
                                        val cur = p.db.dao().message(insertedId) ?: return@withContext
                                        val curNote = FormNote.of(cur) ?: return@withContext
                                        p.db.dao().update(mergeTranslationUpdate(curNote, partial, prefs.value.formPackAsked).on(cur))
                                    }
                                }
                            }
                        },
                    )
                }
                if (made == null) {
                    if (insertedId == 0L) say("Could not read this form. Take the photo again, or pick a PDF.")
                    return@launch
                }
                lock.withLock {
                    withContext(NonCancellable) {
                        if (insertedId == 0L) {
                            chatId = p.chat(CHAT_TITLE)
                            insertedId = p.db.dao().insert(made.note.row(chatId, System.currentTimeMillis(), made.firstPageFile?.path))
                            shown(chatId, insertedId)
                        } else {
                            val cur = p.db.dao().message(insertedId) ?: return@withContext
                            val curNote = FormNote.of(cur) ?: return@withContext
                            p.db.dao().update(mergeTranslationUpdate(curNote, made.note, prefs.value.formPackAsked).on(cur))
                        }
                    }
                }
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
            var insertedId = 0L
            var chatId = ""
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
                        onProgress = { partial ->
                            lock.withLock {
                                withContext(NonCancellable) {
                                    if (insertedId == 0L) {
                                        chatId = p.chat(CHAT_TITLE)
                                        val firstPath = partial.pages.firstOrNull { it.file.isNotEmpty() }?.file?.let { File(p.dir, it).path }
                                        insertedId = p.db.dao().insert(partial.row(chatId, System.currentTimeMillis(), firstPath))
                                        shown(chatId, insertedId)
                                    } else {
                                        val cur = p.db.dao().message(insertedId) ?: return@withContext
                                        val curNote = FormNote.of(cur) ?: return@withContext
                                        p.db.dao().update(mergeTranslationUpdate(curNote, partial, prefs.value.formPackAsked).on(cur))
                                    }
                                }
                            }
                        },
                    )
                }
                if (made == null) {
                    if (insertedId == 0L) say("Could not read this form. Take the photo again, or pick a PDF.")
                    return@launch
                }
                lock.withLock {
                    withContext(NonCancellable) {
                        if (insertedId == 0L) {
                            chatId = p.chat(CHAT_TITLE)
                            insertedId = p.db.dao().insert(made.note.row(chatId, System.currentTimeMillis(), made.firstPageFile?.path))
                            shown(chatId, insertedId)
                        } else {
                            val cur = p.db.dao().message(insertedId) ?: return@withContext
                            val curNote = FormNote.of(cur) ?: return@withContext
                            p.db.dao().update(mergeTranslationUpdate(curNote, made.note, prefs.value.formPackAsked).on(cur))
                        }
                    }
                }
            } finally {
                reading.value = null
                withContext(NonCancellable + Dispatchers.IO) { copies.forEach { it.delete() } }
            }
        }
    }

    /** Adds more pages (up to [FormNote.MAX_PAGES]) to an existing form card in order. */
    fun addPages(m: Message, uris: List<Uri>, done: () -> Unit = {}) {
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
                withContext(NonCancellable + Dispatchers.IO) {
                    copies.forEach { it.delete() }
                    done()
                }
            }
        }
    }

    /** Replaces the crop of one blurry field after Retake. */
    fun retakeField(m: Message, fieldId: String, uri: Uri, done: () -> Unit = {}) {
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
                withContext(NonCancellable + Dispatchers.IO) {
                    copy?.delete()
                    done()
                }
            }
        }
    }

    /** Retries missing/flagged translations (zero images, no re-extraction when cached) or a failed page. */
    fun retry(m: Message, onlyPage: Int? = null, onlyFieldIds: Set<String>? = null, preferChatModel: Boolean = false) {
        val p = here()
        val before = job
        reading.value = Reading(NAME)
        job = scope.launch {
            before?.join()
            try {
                val now = p.db.dao().message(m.id) ?: return@launch
                val old = FormNote.of(now) ?: return@launch
                val next = safely {
                    FormRun.retry(
                        ctx = ctx,
                        existing = old,
                        s = prefs.value,
                        db = p.db,
                        dir = p.dir,
                        temp = p.temp,
                        onlyPage = onlyPage,
                        onlyFieldIds = onlyFieldIds,
                        preferChatModel = preferChatModel,
                        onProgress = { partial ->
                            lock.withLock {
                                withContext(NonCancellable) {
                                    val cur = p.db.dao().message(m.id) ?: return@withContext
                                    val curNote = FormNote.of(cur) ?: return@withContext
                                    p.db.dao().update(mergeTranslationUpdate(curNote, partial, prefs.value.formPackAsked).on(cur))
                                }
                            }
                        },
                    )
                } ?: return@launch
                lock.withLock {
                    withContext(NonCancellable) {
                        val cur = p.db.dao().message(m.id) ?: return@withContext
                        val curNote = FormNote.of(cur) ?: return@withContext
                        p.db.dao().update(mergeTranslationUpdate(curNote, next, prefs.value.formPackAsked).on(cur))
                    }
                }
            } finally {
                reading.value = null
            }
        }
    }

    /** Switches a cached extracted form to [targetLanguage] without re-extracting or resending images. */
    fun switchLanguage(m: Message, targetLanguage: String) {
        val p = here()
        val before = job
        reading.value = Reading(NAME)
        job = scope.launch {
            before?.join()
            try {
                val now = p.db.dao().message(m.id) ?: return@launch
                val old = FormNote.of(now) ?: return@launch
                if (!old.extractionDone || FormRules.sameLanguage(old.setLanguage, targetLanguage)) return@launch
                val next = safely {
                    FormRun.switchLanguage(
                        ctx = ctx,
                        existing = old,
                        targetLanguage = targetLanguage,
                        s = prefs.value,
                        db = p.db,
                        temp = p.temp,
                        onProgress = { partial ->
                            lock.withLock {
                                withContext(NonCancellable) {
                                    val cur = p.db.dao().message(m.id) ?: return@withContext
                                    val curNote = FormNote.of(cur) ?: return@withContext
                                    p.db.dao().update(mergeTranslationUpdate(curNote, partial, prefs.value.formPackAsked).on(cur))
                                }
                            }
                        },
                    )
                } ?: return@launch
                lock.withLock {
                    withContext(NonCancellable) {
                        val cur = p.db.dao().message(m.id) ?: return@withContext
                        val curNote = FormNote.of(cur) ?: return@withContext
                        p.db.dao().update(mergeTranslationUpdate(curNote, next, prefs.value.formPackAsked).on(cur))
                    }
                }
            } finally {
                reading.value = null
            }
        }
    }

    /** Retries one flagged field label (text only, zero images) using the chat model fallback when needed. */
    fun retryField(m: Message, fieldId: String) =
        retry(m, onlyPage = null, onlyFieldIds = setOf(fieldId), preferChatModel = true)

    /** Accepts the one-time prompt to download an on-device ML Kit language model and translates offline. */
    fun downloadLanguagePack(m: Message, prompt: FormLanguagePackPrompt) {
        val pairKey = "${prompt.sourceCode}->${prompt.targetCode}"
        prefs.update { it.copy(formPackAsked = it.formPackAsked + pairKey) }
        change(m) { n, _ -> n.copy(packPrompt = null) }
        val langName = FormSay.languageName(prompt.language)
        scope.launch {
            say("Downloading $langName language model\u2026")
            val ok = withContext(Dispatchers.IO) {
                FormOnDeviceHub.current.download(prompt.sourceCode, prompt.targetCode)
            }
            if (ok) {
                retry(m, onlyPage = null)
            } else {
                say("Could not download the $langName language model.")
            }
        }
    }

    /** Dismisses the one-time language model prompt for this language pair without blocking form review. */
    fun dismissLanguagePack(m: Message, prompt: FormLanguagePackPrompt) {
        val pairKey = "${prompt.sourceCode}->${prompt.targetCode}"
        prefs.update { it.copy(formPackAsked = it.formPackAsked + pairKey) }
        change(m) { n, _ -> n.copy(packPrompt = null) }
    }

    fun copyField(m: Message, fieldId: String) = change(m) { n, _ -> FormRules.applyCopy(n, fieldId) }

    fun copyAllReady(m: Message) = change(m) { n, _ -> FormRules.applyCopyAllReady(n) }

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
                    val (firstNote, secondNote) = FormRules.splitBatch(note, System.currentTimeMillis()) ?: return@withContext
                    val dir = nowMsg.mediaPath?.substringBeforeLast('/')
                    val secondFirstPath = secondNote.pages.firstOrNull { it.file.isNotEmpty() }?.file?.let { f ->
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
                        savedPdfFile = outFile.name,
                        savedPdfId = fileId,
                        savedPdfName = displayName,
                    )
                    p.db.dao().update(updated.on(nowMsg))
                    displayName
                }
            }
            if (savedName != null) {
                say(if (p.temp) FormSay.COPY_READY_TEMP else "${FormSay.COPY_SAVED_PREFIX}$savedName")
            } else {
                say("Could not save the copy.")
            }
        }
    }

    /** Second tap: opens the Android share sheet for the already-saved filled copy PDF. */
    fun shareSavedCopy(m: Message) {
        val note = FormNote.of(m) ?: return
        val dir = m.mediaPath?.substringBeforeLast('/')?.takeIf { it.isNotEmpty() }?.let(::File) ?: here().dir
        val file = note.savedPdfFile.takeIf { it.isNotEmpty() }?.let { saved ->
            val direct = File(saved)
            if (direct.isAbsolute && direct.isFile) direct else File(dir, direct.name).takeIf(File::isFile)
        }
        if (file == null) {
            say(ShareFiles.GONE)
            return
        }
        val p = here()
        val kept = runCatching {
            val diskName = app.caboose.share.ChatText.fileName(note.savedPdfName.substringBeforeLast('.'), or = file.nameWithoutExtension) + ".pdf"
            ShareFiles.copyStripped(ctx, ShareFiles.folder(ctx, p.out), diskName, ShareFiles.PDF, file)
        }.getOrNull() ?: run {
            say(ShareFiles.Sent.NO_FILE.why)
            return
        }
        if (p.temp) app.caboose.agent.TempResidue.recordExport(app.caboose.agent.TempResidue.ExportKind.SHARE, true)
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

    companion object {
        private const val NAME = "the form"
        private const val CHAT_TITLE = "Form"

        /**
         * Merges progressive translation updates onto [current] so live user edits, toggles,
         * child choices, saved PDF metadata, and dismissals are never clobbered.
         */
        internal fun mergeTranslationUpdate(
            current: FormNote,
            incoming: FormNote,
            askedPacks: Set<String> = emptySet(),
        ): FormNote {
            val splitHappened = current.splitBatch == null && incoming.splitBatch != null
            val newlyExtracted = !current.extractionDone && incoming.extractionDone
            val incomingById = incoming.fields.associateBy { it.id }
            val currentIds = current.fields.map { it.id }.toSet()
            val mergedFields = current.fields.map { cur ->
                val inc = incomingById[cur.id] ?: return@map cur
                val userTouched = cur.typedNow || cur.confirmed || cur.copied || cur.markedDone || cur.remembered || cur.dismissedValues.isNotEmpty()
                val replaceFromExtraction = (newlyExtracted || (cur.notInPhoto && !inc.notInPhoto)) && !userTouched
                if (replaceFromExtraction) {
                    FormRules.enforcePrivacy(inc)
                } else {
                    FormRules.enforcePrivacy(
                        cur.copy(
                            translatedLabel = inc.translatedLabel,
                            translatedOptions = inc.translatedOptions,
                            translationSource = inc.translationSource,
                            translationFlag = inc.translationFlag,
                            translationReason = inc.translationReason,
                            matchedOptions = inc.matchedOptions,
                            expectedOptions = inc.expectedOptions,
                        ),
                    )
                }
            }
            val addedFields = if (splitHappened) emptyList() else incoming.fields
                .filter { it.id !in currentIds }
                .map(FormRules::enforcePrivacy)
            val allFields = if (addedFields.isEmpty()) mergedFields else {
                (mergedFields + addedFields)
                    .sortedWith(compareBy({ it.page }, { it.number }))
                    .mapIndexed { idx, f -> f.copy(number = idx + 1) }
            }
            val shouldMergePages = !splitHappened && (
                incoming.pages.size > current.pages.size ||
                    (current.pages.any { it.failed } && incoming.pages.any { !it.failed })
                )
            val mergedPages = if (shouldMergePages) {
                (current.pages.associateBy { it.number } + incoming.pages.filter { !it.failed }.associateBy { it.number })
                    .values.sortedBy { it.number }
            } else {
                current.pages
            }
            val nextPackPrompt = incoming.packPrompt?.takeUnless { "${it.sourceCode}->${it.targetCode}" in askedPacks }
            return current.copy(
                title = if (current.title == "Paper form" && incoming.title.isNotBlank()) incoming.title else current.title,
                subtitle = current.subtitle.ifBlank { incoming.subtitle },
                pages = mergedPages,
                totalPages = maxOf(current.totalPages, incoming.totalPages, mergedPages.maxOfOrNull { it.number } ?: 1),
                fields = allFields,
                setLanguage = incoming.setLanguage,
                serverState = incoming.serverState,
                extractionDone = current.extractionDone || incoming.extractionDone,
                sourceHash = incoming.sourceHash.ifBlank { current.sourceHash },
                glossary = incoming.glossary,
                translations = incoming.translations,
                translationStatus = incoming.translationStatus,
                translationSource = incoming.translationSource,
                translationProgress = incoming.translationProgress,
                packPrompt = nextPackPrompt,
                onDeviceHint = incoming.onDeviceHint,
            )
        }
    }
}
