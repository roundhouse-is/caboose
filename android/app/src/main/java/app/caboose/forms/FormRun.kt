package app.caboose.forms

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import app.caboose.agent.Catalog
import app.caboose.agent.Jobs
import app.caboose.agent.Router
import app.caboose.agent.SavedList
import app.caboose.agent.Tally
import app.caboose.agent.Tri
import app.caboose.agent.converseDetailed
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.PersonLanguage
import app.caboose.data.Settings
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.People
import app.caboose.net.Rh
import app.caboose.scan.ColumnLine
import app.caboose.scan.PageLines
import app.caboose.scan.PaperPage
import app.caboose.scan.PaperPages
import app.caboose.scan.Spot
import app.caboose.ui.GatewayLink
import app.caboose.vision.Photo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.Base64

/**
 * Orchestrates reading a paper or PDF form on the phone first (column-aware OCR), extracting
 * structure once (cached on the FormNote), masking locked/signature fields in code, translating
 * text-only in bounded parallel batches (or on device via ML Kit when enabled and available),
 * and matching saved answers strictly on the phone.
 */
object FormRun {
    private const val EXTRACT_SESSION = "form-extract"
    private const val TRANSLATE_SESSION = "form-translate"
    private const val WAIT_MS = 90_000L
    private const val PAGE_EDGE = 1800
    private const val CROP_EDGE = 1200

    class Made(val note: FormNote, val firstPageFile: File?)

    /**
     * Clean embedded-text PDF pages skip image upload completely; only photos, scanned PDF pages,
     * and poor/empty OCR pages attach a resized JPEG.
     */
    fun shouldAttachPageImage(page: FormPage, hasVision: Boolean): Boolean =
        hasVision && !page.failed && (page.fromPicture || page.poor || page.lines.isEmpty())

    /** Reads up to [FormNote.MAX_PAGES] input files (photos or PDFs) into one [FormNote]. */
    suspend fun read(
        ctx: Context,
        files: List<File>,
        s: Settings,
        db: AppDb,
        dir: File,
        temp: Boolean,
        today: LocalDate = LocalDate.now(),
        step: (Int, Int) -> Unit = { _, _ -> },
        onProgress: suspend (FormNote) -> Unit = {},
        onDevice: OnDeviceTranslator = FormOnDeviceHub.current,
        lists: Map<String, SavedList> = Catalog.lists.value,
        languageDetector: suspend (String) -> String? = { FormLanguageDetect.detect(ctx, it) },
        askExtract: (suspend (model: String, msgs: JsonArray, maxTokens: Int) -> Pair<String, String?>)? = null,
        askTranslate: (suspend (model: String, msgs: JsonArray, maxTokens: Int) -> Pair<String, String?>)? = null,
    ): Made = withContext(Dispatchers.IO) {
        val stamp = System.nanoTime()
        dir.mkdirs()
        val setLanguage = PersonLanguage.name(s)
        val hasPdf = files.any { runCatching { PaperPages.isPdf(it) }.getOrDefault(false) }

        val ocrStart = System.currentTimeMillis()
        val pages = readInputPages(ctx, files, dir, stamp, startNumber = 1, maxPages = FormNote.MAX_PAGES, step = step)
        val ocrMs = System.currentTimeMillis() - ocrStart
        val srcHash = FormTranslate.sourceHash(pages)

        val extractStart = System.currentTimeMillis()
        val extract = extractOnce(pages, dir, s, setLanguage, lists, askExtract)
        val extractMs = System.currentTimeMillis() - extractStart
        FormTrace.emit(
            stage = "extract",
            sourceHash = srcHash,
            ocrMs = ocrMs,
            extractMs = extractMs,
            extractReqBytes = extract.reqBytes,
            extractOutTokens = extract.outTokens,
            truncated = extract.error == FormCallError.Truncated || extract.error == FormCallError.BrokenJson,
        )

        val assembled = assembleNote(
            pages = pages,
            parsed = extract.parsed,
            serverState = extract.serverState,
            setLanguage = setLanguage,
            sourceKind = if (hasPdf) FormSay.SOURCE_PDF else FormSay.SOURCE_PHOTO,
            dir = dir,
            stamp = stamp,
            temporary = temp,
            createdAt = System.currentTimeMillis(),
            extractionDone = extract.parsed != null,
            sourceHash = srcHash,
        )
        val initialGlossary = FormTranslate.buildGlossary(assembled.fields)
        val matchedBase = matchOnPhone(ctx, assembled.copy(glossary = initialGlossary), db, temp, today)
        val firstFile = matchedBase.pages.firstOrNull { it.file.isNotEmpty() }?.let { File(dir, it.file) }

        if (extract.serverState == FormServerState.Truncated) {
            return@withContext Made(matchedBase, firstFile)
        }

        val serverBlocked = extract.serverState == FormServerState.Away || extract.serverState == FormServerState.NoModel
        val translated = translatePipeline(
            ctx = ctx,
            note = matchedBase,
            setLanguage = setLanguage,
            s = s,
            lists = lists,
            onlyIds = null,
            updating = false,
            preferChatModel = false,
            onDeviceOnly = serverBlocked,
            onDevice = onDevice,
            languageDetector = languageDetector,
            onProgress = { partial ->
                onProgress(matchOnPhone(ctx, partial, db, temp, today))
            },
            askTranslate = askTranslate,
        )
        val finalNote = matchOnPhone(ctx, translated, db, temp, today)
        Made(finalNote, firstFile)
    }

    /**
     * Retries missing or flagged translations without re-extracting or re-sending images when
     * [existing.extractionDone] is true and [onlyPage] is null.
     */
    suspend fun retry(
        ctx: Context,
        existing: FormNote,
        s: Settings,
        db: AppDb,
        dir: File,
        temp: Boolean,
        onlyPage: Int? = null,
        onlyFieldIds: Set<String>? = null,
        preferChatModel: Boolean = false,
        today: LocalDate = LocalDate.now(),
        onProgress: suspend (FormNote) -> Unit = {},
        onDevice: OnDeviceTranslator = FormOnDeviceHub.current,
        lists: Map<String, SavedList> = Catalog.lists.value,
        languageDetector: suspend (String) -> String? = { FormLanguageDetect.detect(ctx, it) },
        askExtract: (suspend (model: String, msgs: JsonArray, maxTokens: Int) -> Pair<String, String?>)? = null,
        askTranslate: (suspend (model: String, msgs: JsonArray, maxTokens: Int) -> Pair<String, String?>)? = null,
    ): FormNote = withContext(Dispatchers.IO) {
        val setLanguage = PersonLanguage.name(s)
        val prepared = if (!FormRules.sameLanguage(existing.setLanguage, setLanguage)) {
            FormTranslate.applyLanguage(existing, setLanguage)
        } else {
            existing
        }

        // Fast path: extraction is cached and no failed page needs OCR; send only missing/flagged IDs as text.
        if (existing.extractionDone && onlyPage == null && existing.pages.none { it.failed }) {
            val targets = onlyFieldIds ?: FormTranslate.missingOrFlaggedIds(prepared, setLanguage)
            if (targets.isEmpty()) {
                return@withContext matchOnPhone(ctx, prepared.copy(translationProgress = null), db, temp, today)
            }
            val updated = translatePipeline(
                ctx = ctx,
                note = prepared.copy(serverState = serverStateNow(s, lists)),
                setLanguage = setLanguage,
                s = s,
                lists = lists,
                onlyIds = targets,
                updating = true,
                preferChatModel = preferChatModel,
                onDevice = onDevice,
                languageDetector = languageDetector,
                onProgress = { partial ->
                    onProgress(matchOnPhone(ctx, partial, db, temp, today))
                },
                askTranslate = askTranslate,
            )
            return@withContext matchOnPhone(ctx, updated, db, temp, today)
        }

        val targetPages = if (onlyPage != null) existing.pages.filter { it.number == onlyPage } else existing.pages
        if (targetPages.isEmpty()) return@withContext existing

        val refreshedPages = targetPages.map { p ->
            if (!p.failed || p.file.isEmpty()) p
            else {
                val f = File(dir, p.file)
                if (!f.isFile) p else reReadSinglePage(ctx, f, p.number, dir, System.nanoTime())
            }
        }
        val extract = extractOnce(refreshedPages, dir, s, setLanguage, lists, askExtract)
        val stamp = System.nanoTime()
        val fresh = assembleNote(
            pages = refreshedPages,
            parsed = extract.parsed,
            serverState = extract.serverState,
            setLanguage = setLanguage,
            sourceKind = existing.sourceKind,
            dir = dir,
            stamp = stamp,
            temporary = temp,
            createdAt = existing.createdAt,
            extractionDone = extract.parsed != null,
            sourceHash = FormTranslate.sourceHash(refreshedPages),
        )
        val merged = FormRules.mergeRetry(existing, fresh, onlyPage = onlyPage)
        val withGlossary = merged.copy(glossary = FormTranslate.buildGlossary(merged.fields, merged.glossary))
        val targetIds = onlyFieldIds ?: FormTranslate.missingOrFlaggedIds(withGlossary, setLanguage)
        val translated = if (targetIds.isNotEmpty() && extract.serverState != FormServerState.Truncated) {
            val serverBlocked = extract.serverState == FormServerState.Away || extract.serverState == FormServerState.NoModel
            translatePipeline(
                ctx = ctx,
                note = withGlossary,
                setLanguage = setLanguage,
                s = s,
                lists = lists,
                onlyIds = targetIds,
                updating = true,
                preferChatModel = preferChatModel,
                onDeviceOnly = serverBlocked,
                onDevice = onDevice,
                languageDetector = languageDetector,
                onProgress = { partial -> onProgress(matchOnPhone(ctx, partial, db, temp, today)) },
                askTranslate = askTranslate,
            )
        } else {
            withGlossary
        }
        matchOnPhone(ctx, translated, db, temp, today)
    }

    /** Changes the form's target language without re-extracting or resending images. */
    suspend fun switchLanguage(
        ctx: Context,
        existing: FormNote,
        targetLanguage: String,
        s: Settings,
        db: AppDb,
        temp: Boolean,
        today: LocalDate = LocalDate.now(),
        onProgress: suspend (FormNote) -> Unit = {},
        onDevice: OnDeviceTranslator = FormOnDeviceHub.current,
        lists: Map<String, SavedList> = Catalog.lists.value,
        languageDetector: suspend (String) -> String? = { FormLanguageDetect.detect(ctx, it) },
        askTranslate: (suspend (model: String, msgs: JsonArray, maxTokens: Int) -> Pair<String, String?>)? = null,
    ): FormNote = withContext(Dispatchers.IO) {
        val projected = FormTranslate.applyLanguage(existing, targetLanguage)
        val missing = FormTranslate.missingOrFlaggedIds(projected, targetLanguage)
        if (missing.isEmpty()) {
            return@withContext matchOnPhone(ctx, projected, db, temp, today)
        }
        val translated = translatePipeline(
            ctx = ctx,
            note = projected,
            setLanguage = targetLanguage,
            s = s,
            lists = lists,
            onlyIds = missing,
            updating = true,
            preferChatModel = false,
            onDevice = onDevice,
            languageDetector = languageDetector,
            onProgress = { partial -> onProgress(matchOnPhone(ctx, partial, db, temp, today)) },
            askTranslate = askTranslate,
        )
        matchOnPhone(ctx, translated, db, temp, today)
    }

    /** Adds new page(s) to an existing form card (up to [FormNote.MAX_PAGES]) in order. */
    suspend fun addPages(
        ctx: Context,
        existing: FormNote,
        files: List<File>,
        s: Settings,
        db: AppDb,
        dir: File,
        temp: Boolean,
        today: LocalDate = LocalDate.now(),
        step: (Int, Int) -> Unit = { _, _ -> },
        onProgress: suspend (FormNote) -> Unit = {},
        onDevice: OnDeviceTranslator = FormOnDeviceHub.current,
        lists: Map<String, SavedList> = Catalog.lists.value,
        languageDetector: suspend (String) -> String? = { FormLanguageDetect.detect(ctx, it) },
        askExtract: (suspend (model: String, msgs: JsonArray, maxTokens: Int) -> Pair<String, String?>)? = null,
        askTranslate: (suspend (model: String, msgs: JsonArray, maxTokens: Int) -> Pair<String, String?>)? = null,
        readPages: (suspend (startNumber: Int, maxPages: Int) -> List<FormPage>)? = null,
    ): FormNote = withContext(Dispatchers.IO) {
        val remaining = (FormNote.MAX_PAGES - existing.pages.size).coerceAtLeast(0)
        if (remaining == 0 || files.isEmpty()) return@withContext existing
        val stamp = System.nanoTime()
        dir.mkdirs()
        val startNum = (existing.pages.maxOfOrNull { it.number } ?: 0) + 1
        val addedPages = if (readPages != null) {
            readPages(startNum, remaining)
        } else {
            readInputPages(ctx, files, dir, stamp, startNumber = startNum, maxPages = remaining, step = step)
        }
        val setLanguage = existing.setLanguage.ifBlank { PersonLanguage.name(s) }
        val extract = extractOnce(addedPages, dir, s, setLanguage, lists, askExtract)
        val fresh = assembleNote(
            pages = addedPages,
            parsed = extract.parsed,
            serverState = extract.serverState,
            setLanguage = setLanguage,
            sourceKind = existing.sourceKind,
            dir = dir,
            stamp = stamp,
            temporary = temp,
            createdAt = existing.createdAt,
            extractionDone = extract.parsed != null,
            sourceHash = FormTranslate.sourceHash(existing.pages + addedPages),
        )
        var merged = existing.copy(
            serverState = extract.serverState,
            extractionDone = existing.extractionDone || extract.parsed != null,
        )
        for (p in fresh.pages) {
            merged = FormRules.mergeAddedPage(merged, p, fresh.fields.filter { it.page == p.number })
        }
        val withGlossary = merged.copy(glossary = FormTranslate.buildGlossary(merged.fields, merged.glossary))
        val newFieldIds = fresh.fields.map { it.id }.toSet()
        if (extract.serverState == FormServerState.Truncated || newFieldIds.isEmpty()) {
            return@withContext matchOnPhone(ctx, withGlossary, db, temp, today)
        }
        val serverBlocked = extract.serverState == FormServerState.Away || extract.serverState == FormServerState.NoModel
        val translated = translatePipeline(
            ctx = ctx,
            note = withGlossary,
            setLanguage = setLanguage,
            s = s,
            lists = lists,
            onlyIds = newFieldIds,
            updating = true,
            preferChatModel = false,
            onDeviceOnly = serverBlocked,
            onDevice = onDevice,
            languageDetector = languageDetector,
            onProgress = { partial -> onProgress(matchOnPhone(ctx, partial, db, temp, today)) },
            askTranslate = askTranslate,
        )
        matchOnPhone(ctx, translated, db, temp, today)
    }

    /** Replaces the crop and OCR reading for a single blurry field after Retake. */
    suspend fun retakeField(
        ctx: Context,
        existing: FormNote,
        fieldId: String,
        file: File,
        s: Settings,
        db: AppDb,
        dir: File,
        temp: Boolean,
        today: LocalDate = LocalDate.now(),
    ): FormNote = withContext(Dispatchers.IO) {
        val target = existing.fields.firstOrNull { it.id == fieldId } ?: return@withContext existing
        val safeTarget = FormRules.enforcePrivacy(target)
        val stamp = System.nanoTime()
        dir.mkdirs()
        val cropName = "form_${stamp}_retake_${target.number}.jpg"
        val cropFile = File(dir, cropName)
        val pageRead = runCatching {
            val bmp = Photo.decode(ctx, Uri.fromFile(file), CROP_EDGE)
            if (safeTarget.state == FormState.Locked) {
                writeMaskedCrop(bmp.width.coerceAtLeast(320), bmp.height.coerceAtLeast(96), cropFile)
                bmp.recycle()
                null
            } else {
                cropFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                bmp.recycle()
                PaperPages.read(ctx, file, false, words = true, eye = null, forms = true).firstOrNull()
            }
        }.getOrNull()

        val updatedFields = existing.fields.map { raw ->
            if (raw.id != fieldId) raw
            else {
                val safe = FormRules.enforcePrivacy(raw)
                if (safe.state == FormState.Locked || safe.state == FormState.SignByHand) {
                    safe.copy(cropFile = if (cropFile.isFile) cropName else safe.cropFile)
                } else {
                    val text = pageRead?.text.orEmpty().trim()
                    val stillPoor = pageRead == null || pageRead.poor
                    safe.copy(
                        cropFile = if (cropFile.isFile) cropName else safe.cropFile,
                        blurry = stillPoor,
                        state = when {
                            stillPoor -> FormState.NeedsLook
                            text.isNotBlank() && safe.value.isBlank() -> FormState.Unknown
                            else -> safe.state
                        },
                        printedLabel = if (safe.printedLabel.isBlank() && text.isNotBlank()) text.lines().first().trim() else safe.printedLabel,
                    )
                }
            }
        }
        matchOnPhone(
            ctx,
            existing.copy(fields = updatedFields, savedPdfFile = "", savedPdfId = 0, savedPdfName = ""),
            db,
            temp,
            today,
        )
    }

    /** Matches saved answers from About me, People, and earlier forms strictly on the phone. */
    suspend fun matchOnPhone(
        ctx: Context,
        note: FormNote,
        db: AppDb,
        temp: Boolean,
        today: LocalDate,
        excludeMessageId: Long = 0,
    ): FormNote = withContext(Dispatchers.IO) {
        if (temp) {
            return@withContext note.copy(fields = note.fields.map(FormRules::enforcePrivacy))
        }
        val memories = runCatching { db.dao().memoriesOnce() }.getOrDefault(emptyList())
        val people = loadPeopleBook(ctx, today)
        val earlier = runCatching {
            db.dao().ofKind(FormNote.KIND)
                .filter { it.id != excludeMessageId }
                .mapNotNull(FormNote::of)
                .filter { !it.temporary && it.createdAt != note.createdAt }
        }.getOrDefault(emptyList())
        FormMatcher.matchNote(note, memories, people, earlier, today)
    }

    suspend fun loadPeopleBook(ctx: Context, today: LocalDate): People.Book? = withContext(Dispatchers.IO) {
        runCatching {
            val dao = FolderDesk.dao(ctx)
            val folder = dao.allOnce().firstOrNull { it.isPeople && it.state == Folder.KEPT } ?: return@runCatching null
            val entries = dao.entriesOnce(folder.id)
            People.Book(entries, today)
        }.getOrNull()
    }

    private suspend fun translatePipeline(
        ctx: Context,
        note: FormNote,
        setLanguage: String,
        s: Settings,
        lists: Map<String, SavedList>,
        onlyIds: Set<String>?,
        updating: Boolean,
        preferChatModel: Boolean,
        onDeviceOnly: Boolean = false,
        onDevice: OnDeviceTranslator,
        languageDetector: suspend (String) -> String?,
        onProgress: suspend (FormNote) -> Unit,
        askTranslate: (suspend (model: String, msgs: JsonArray, maxTokens: Int) -> Pair<String, String?>)? = null,
    ): FormNote {
        val langKey = FormTranslate.languageKey(setLanguage)
        val eligible = FormTranslate.translatableFields(note.fields, setLanguage, onlyIds)
        if (eligible.isEmpty()) {
            return FormTranslate.applyLanguage(note.copy(translationProgress = null), setLanguage)
        }
        val srcLang = FormTranslate.sourceLanguage(note.pages, eligible, setLanguage)

        var working = note
        var cache = working.translations[langKey].orEmpty().toMutableMap()
        var pendingFields = eligible

        // Slice 5: On-device translation default on with opt-out.
        if (s.formsOnDevice && !FormRules.sameLanguage(srcLang, setLanguage)) {
            val readyPlay = onDevice.playServicesReady(ctx)
            val srcCode = if (readyPlay) onDevice.supportsLanguage(srcLang) else null
            val dstCode = if (readyPlay) onDevice.supportsLanguage(setLanguage) else null
            if (srcCode != null && dstCode != null && srcCode != dstCode) {
                when (onDevice.availability(srcCode, dstCode)) {
                    OnDeviceAvailability.Ready -> {
                        val res = onDevice.translate(srcCode, dstCode, pendingFields)
                        val byId = pendingFields.associateBy { it.id }
                        val stillNeeded = mutableListOf<FormField>()
                        for (f in pendingFields) {
                            val raw = res.translated[f.id]
                            if (raw == null || f.id in res.failedIds) {
                                stillNeeded += f
                                continue
                            }
                            val detected = if (raw.label.length >= 6) languageDetector(raw.label) else null
                            val validated = FormTranslate.validate(
                                field = f,
                                rawLabel = raw.label,
                                rawOptions = raw.options,
                                targetLanguage = setLanguage,
                                source = TranslationSource.OnDevice,
                                detectedLanguage = detected,
                            )
                            cache[f.id] = validated
                            if (validated.status != TranslationStatus.Ready) {
                                stillNeeded += byId.getValue(f.id)
                            }
                        }
                        working = FormTranslate.applyLanguage(
                            working.copy(
                                translations = working.translations + (langKey to cache.toMap()),
                                packPrompt = null,
                            ),
                            setLanguage,
                        )
                        onProgress(working)
                        if (stillNeeded.isEmpty()) {
                            val resolvedState = if (working.serverState == FormServerState.Away || working.serverState == FormServerState.NoModel) {
                                FormServerState.Ok
                            } else {
                                working.serverState
                            }
                            return working.copy(serverState = resolvedState, translationProgress = null)
                        }
                        pendingFields = stillNeeded
                    }
                    OnDeviceAvailability.NeedsDownload -> {
                        val pairKey = "$srcCode->$dstCode"
                        if (pairKey !in s.formPackAsked) {
                            working = working.copy(packPrompt = FormLanguagePackPrompt(FormSay.languageName(srcLang).ifBlank { srcLang }, srcCode, dstCode))
                            onProgress(working)
                        }
                    }
                    OnDeviceAvailability.Unavailable -> Unit
                }
            }
        }

        // Fall back to server translation for remaining fields when reachable.
        val chatUse = Jobs.use(s, ModelJob.Chat, lists)
        val serverAvailable = !onDeviceOnly && (askTranslate != null || (s.servers.isNotEmpty() && chatUse != null && chatUse.model.isNotBlank() && chatUse.server.ready && !GatewayLink.down(s, ModelJob.Chat)))
        if (!serverAvailable) {
            val nextState = when {
                onDeviceOnly -> working.serverState
                s.servers.isEmpty() || (chatUse == null && askTranslate == null) -> FormServerState.NoModel
                else -> FormServerState.Away
            }
            return FormTranslate.applyLanguage(
                working.copy(
                    serverState = if (working.translationSource == TranslationSource.OnDevice && pendingFields.isEmpty()) FormServerState.Ok else nextState,
                    translations = working.translations + (langKey to cache.toMap()),
                    translationProgress = null,
                ),
                setLanguage,
            )
        }

        val roleModel = if (askTranslate != null) {
            ResolvedFormModel(FormModelRole.TranslateText, chatUse?.model.orEmpty().ifBlank { "test-model" }, usedFallback = false, source = "test")
        } else {
            FormModelRoles.resolve(
                role = FormModelRole.TranslateText,
                settings = s,
                lists = lists,
                needVision = false,
                preferChatModel = preferChatModel,
            ) ?: return FormTranslate.applyLanguage(working.copy(serverState = FormServerState.NoModel, translationProgress = null), setLanguage)
        }

        val serverId = chatUse?.server?.id.orEmpty()
        val list = lists[serverId]
        val parallelism = FormParallelism.resolve(serverId, roleModel.modelId, list?.program, s)
        val batches = FormTranslate.buildBatches(pendingFields)
        val totalTranslatable = FormTranslate.translatableFields(working.fields, setLanguage).size
        val initialDoneFields = cache.values.count { it.status == TranslationStatus.Ready }
        val sharedGlossary = FormTranslate.buildGlossary(working.fields, working.glossary)
        working = working.copy(
            glossary = sharedGlossary,
            translationProgress = FormTranslationProgress(
                doneBatches = 0,
                totalBatches = batches.size,
                doneFields = initialDoneFields,
                totalFields = totalTranslatable,
                updating = updating,
                keptFields = initialDoneFields,
                totalTranslatable = totalTranslatable,
            ),
        )
        onProgress(working)

        val mutex = Mutex()
        val gate = Semaphore(parallelism)
        val translateStart = System.currentTimeMillis()
        var doneBatches = 0
        var totalReqBytes = 0
        var anyTruncated = false
        var anyOffline = false
        var failedIds = 0
        val formTitle = working.title
        val baseFields = working.fields
        val byId = baseFields.associateBy { it.id }

        try {
            coroutineScope {
                batches.map { batch ->
                    async {
                        gate.withPermit {
                            val expectedIds = batch.map { it.id }.toSet()
                            val userJson = FormTranslate.buildBatchPayload(
                                formTitle = formTitle,
                                sourceLanguage = srcLang,
                                targetLanguage = setLanguage,
                                glossary = sharedGlossary,
                                allFields = baseFields,
                                batch = batch,
                            )
                            val reqBytes = userJson.toByteArray(Charsets.UTF_8).size
                            val msgs = JsonArray(
                                listOf(
                                    buildJsonObject { put("role", "system"); put("content", FormTranslate.SYSTEM) },
                                    buildJsonObject { put("role", "user"); put("content", userJson) },
                                ),
                            )
                            val reply = try {
                                if (askTranslate != null) {
                                    askTranslate(roleModel.modelId, msgs, FormTranslate.TRANSLATE_BATCH_MAX_TOKENS)
                                } else {
                                    val detail = withTimeoutOrNull(WAIT_MS) {
                                        Rh(s).converseDetailed(
                                            roleModel.modelId,
                                            msgs,
                                            null,
                                            TRANSLATE_SESSION,
                                            "interactive",
                                            FormTranslate.TRANSLATE_BATCH_MAX_TOKENS,
                                            Tally(16_000),
                                        )
                                    }
                                    if (detail == null) null else detail.text to detail.finish
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }

                            val batchResult = if (reply == null) {
                                FormTranslate.BatchParseResult(emptyMap(), emptyList(), FormCallError.Away)
                            } else {
                                FormTranslate.parseBatchReply(reply.first, reply.second, expectedIds)
                            }

                            val preGlossary = mutex.withLock {
                                FormTranslate.buildGlossary(baseFields, working.glossary + batchResult.glossary)
                            }
                            val aligned = FormTranslate.enforceGlossaryConsistency(preGlossary, batchResult.items, byId)

                            val validatedEntries = mutableMapOf<String, CachedTranslation>()
                            for (f in batch) {
                                val raw = aligned[f.id]
                                if (raw == null) {
                                    val reason = when (batchResult.error) {
                                        FormCallError.Truncated, FormCallError.BrokenJson -> TranslationReason.Truncated
                                        FormCallError.Away -> TranslationReason.Offline
                                        else -> TranslationReason.Empty
                                    }
                                    validatedEntries[f.id] = CachedTranslation(
                                        label = "",
                                        options = emptyList(),
                                        source = TranslationSource.Server,
                                        status = TranslationStatus.Failed,
                                        flag = TranslationFlag.NotTranslated,
                                        reason = reason,
                                        expectedOptions = f.options.size,
                                        at = System.currentTimeMillis(),
                                    )
                                } else {
                                    val detected = if (raw.label.length >= 6) languageDetector(raw.label) else null
                                    validatedEntries[f.id] = FormTranslate.validate(
                                        field = f,
                                        rawLabel = raw.label,
                                        rawOptions = raw.options,
                                        targetLanguage = setLanguage,
                                        source = TranslationSource.Server,
                                        detectedLanguage = detected,
                                    )
                                }
                            }

                            val snapshot = mutex.withLock {
                                totalReqBytes += reqBytes
                                doneBatches++
                                if (batchResult.error == FormCallError.Truncated || batchResult.error == FormCallError.BrokenJson) {
                                    anyTruncated = true
                                } else if (batchResult.error == FormCallError.Away) {
                                    anyOffline = true
                                }
                                validatedEntries.forEach { (id, entry) ->
                                    if (entry.status != TranslationStatus.Ready) failedIds++
                                    // Keep an existing Ready on-device translation if the server failed on fallback.
                                    val prev = cache[id]
                                    if (prev == null || entry.status == TranslationStatus.Ready || prev.status != TranslationStatus.Ready) {
                                        cache[id] = entry
                                    }
                                }
                                val mergedGlossary = FormTranslate.buildGlossary(baseFields, working.glossary + batchResult.glossary)
                                val doneNow = cache.values.count { it.status == TranslationStatus.Ready }
                                working = FormTranslate.applyLanguage(
                                    working.copy(
                                        glossary = mergedGlossary,
                                        translations = working.translations + (langKey to cache.toMap()),
                                        translationProgress = FormTranslationProgress(
                                            doneBatches = doneBatches,
                                            totalBatches = batches.size,
                                            doneFields = doneNow,
                                            totalFields = totalTranslatable,
                                            updating = updating,
                                            keptFields = doneNow,
                                            totalTranslatable = totalTranslatable,
                                        ),
                                    ),
                                    setLanguage,
                                )
                                working
                            }
                            onProgress(snapshot)
                        }
                    }
                }.awaitAll()
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val keptCount = cache.values.count { it.status == TranslationStatus.Ready }
                val stopped = FormTranslate.applyLanguage(
                    working.copy(
                        translations = working.translations + (langKey to cache.toMap()),
                        translationProgress = FormTranslationProgress(
                            doneBatches = doneBatches,
                            totalBatches = batches.size,
                            doneFields = keptCount,
                            totalFields = totalTranslatable,
                            updating = updating,
                            stopped = true,
                            keptFields = keptCount,
                            totalTranslatable = totalTranslatable,
                        ),
                    ),
                    setLanguage,
                )
                onProgress(stopped)
            }
            throw e
        }

        val translateMs = System.currentTimeMillis() - translateStart
        FormTrace.emit(
            stage = if (updating) "retry" else "translate",
            sourceHash = working.sourceHash,
            translateMs = translateMs,
            translateBatches = batches.size,
            translateFailedIds = failedIds,
            retryReqBytes = if (updating) totalReqBytes else -1,
            truncated = anyTruncated,
        )

        val finalServerState = when {
            anyTruncated -> FormServerState.Truncated
            anyOffline && cache.values.none { it.status == TranslationStatus.Ready } -> FormServerState.Away
            else -> FormServerState.Ok
        }
        return FormTranslate.applyLanguage(
            working.copy(
                serverState = finalServerState,
                translations = working.translations + (langKey to cache.toMap()),
                translationProgress = null,
            ),
            setLanguage,
        )
    }

    private fun serverStateNow(s: Settings, lists: Map<String, SavedList>): FormServerState {
        val chatUse = Jobs.use(s, ModelJob.Chat, lists)
        return when {
            s.servers.isEmpty() || chatUse == null || chatUse.model.isBlank() -> FormServerState.NoModel
            !chatUse.server.ready || GatewayLink.down(s, ModelJob.Chat) -> FormServerState.Away
            else -> FormServerState.Ok
        }
    }

    private suspend fun readInputPages(
        ctx: Context,
        files: List<File>,
        dir: File,
        stamp: Long,
        startNumber: Int,
        maxPages: Int,
        step: (Int, Int) -> Unit,
    ): List<FormPage> {
        val out = mutableListOf<FormPage>()
        var nextNum = startNumber
        val estimate = files.size.coerceAtMost(maxPages)
        for (f in files) {
            if (out.size >= maxPages) break
            kotlin.coroutines.coroutineContext.ensureActive()
            val isPdf = runCatching { PaperPages.isPdf(f) }.getOrDefault(false)
            val readPages: List<PaperPage>? = runCatching {
                PaperPages.read(ctx, f, isPdf, words = true, eye = null, forms = true) { p, n ->
                    step(out.size + p, maxOf(estimate, out.size + n).coerceAtMost(FormNote.MAX_PAGES))
                }
            }.getOrNull()

            if (readPages.isNullOrEmpty()) {
                val fallbackFile = "form_${stamp}_p$nextNum.jpg"
                val saved = runCatching { copyUpright(ctx, f, File(dir, fallbackFile)) }.getOrNull()
                out += FormPage(
                    number = nextNum,
                    file = if (saved != null) fallbackFile else "",
                    width = saved?.first ?: 0,
                    height = saved?.second ?: 0,
                    failed = true,
                    poor = true,
                    fromPicture = true,
                )
                nextNum++
                continue
            }

            for (pp in readPages) {
                if (out.size >= maxPages) break
                val pNum = nextNum++
                val fileName = "form_${stamp}_p$pNum.jpg"
                val dest = File(dir, fileName)
                val dims = savePageJpeg(ctx, if (isPdf) null else f, pp, dest)
                val lines = toFormLines(pp)
                out += FormPage(
                    number = pNum,
                    file = if (dims != null) fileName else "",
                    width = dims?.first ?: 0,
                    height = dims?.second ?: 0,
                    failed = false,
                    poor = pp.poor,
                    by = pp.by,
                    lines = lines,
                    fromPicture = pp.fromPicture,
                )
            }
        }
        return out
    }

    private fun toFormLines(pp: PaperPage): List<FormLine> {
        if (pp.rawPieces.isNotEmpty() && pp.rawPieces.any { it.spot != PaperPages.NOWHERE }) {
            return PageLines.ofColumns(pp.rawPieces).map { cl: ColumnLine ->
                FormLine(cl.text, cl.spot, cl.column, cl.row)
            }
        }
        // Embedded text PDFs without bounding boxes (API < 35): split wide multi-space column gaps on forms path.
        val out = mutableListOf<FormLine>()
        pp.lines.forEachIndexed { rowIdx, piece ->
            val parts = FormRead.splitTextColumns(piece.text)
            if (parts.size <= 1) {
                out += FormLine(piece.text, piece.spot, column = 1, row = rowIdx + 1)
            } else {
                parts.forEachIndexed { colIdx, text ->
                    out += FormLine(text, piece.spot, column = colIdx + 1, row = rowIdx + 1)
                }
            }
        }
        return out
    }

    private fun reReadSinglePage(ctx: Context, f: File, pageNumber: Int, dir: File, stamp: Long): FormPage {
        val pp = runCatching { PaperPages.read(ctx, f, false, words = true, eye = null, forms = true).firstOrNull() }.getOrNull()
            ?: return FormPage(number = pageNumber, file = f.name, failed = true, poor = true, fromPicture = true)
        val fileName = "form_${stamp}_p$pageNumber.jpg"
        val dest = File(dir, fileName)
        val dims = savePageJpeg(ctx, f, pp, dest)
        return FormPage(
            number = pageNumber,
            file = if (dims != null) fileName else f.name,
            width = dims?.first ?: 0,
            height = dims?.second ?: 0,
            failed = false,
            poor = pp.poor,
            by = pp.by,
            lines = toFormLines(pp),
            fromPicture = pp.fromPicture,
        )
    }

    private fun savePageJpeg(ctx: Context, original: File?, page: PaperPage, dest: File): Pair<Int, Int>? {
        val fromLook = runCatching { page.look() }.getOrNull()
        if (fromLook != null && fromLook.isNotEmpty()) {
            val saved = runCatching {
                dest.writeBytes(fromLook)
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(fromLook, 0, fromLook.size, o)
                if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
            }.getOrNull()
            if (saved != null) return saved
        }
        if (original != null) return runCatching { copyUpright(ctx, original, dest) }.getOrNull()
        return null
    }

    private fun copyUpright(ctx: Context, src: File, dest: File): Pair<Int, Int> {
        val b = Photo.decode(ctx, Uri.fromFile(src), PAGE_EDGE)
        dest.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        val dims = b.width to b.height
        b.recycle()
        return dims
    }

    private class ExtractOutcome(
        val serverState: FormServerState,
        val parsed: FormRead.ParsedForm?,
        val error: FormCallError,
        val reqBytes: Int = 0,
        val outTokens: Int = 0,
    )

    internal data class ExtractRoute(
        val resolved: ResolvedFormModel,
        val hasVision: Boolean,
        val imagePages: List<FormPage>,
    )

    internal fun resolveExtractRoute(
        usable: List<FormPage>,
        s: Settings,
        lists: Map<String, SavedList>,
        askExtractPresent: Boolean,
    ): ExtractRoute? {
        val wantsImages = usable.any { shouldAttachPageImage(it, hasVision = true) }
        val chatUse = Jobs.use(s, ModelJob.Chat, lists)
        val resolved = if (askExtractPresent) {
            ResolvedFormModel(
                FormModelRole.ExtractVision,
                chatUse?.model.orEmpty().ifBlank { "test-model" },
                usedFallback = false,
                source = "test",
            )
        } else {
            FormModelRoles.resolve(FormModelRole.ExtractVision, s, lists, needVision = wantsImages)
                ?: return null
        }
        val list = if (chatUse != null) lists[chatUse.server.id] else null
        val hasVision = if (askExtractPresent) wantsImages else resolvedModelCanSee(resolved, list)
        val imagePages = usable.filter { shouldAttachPageImage(it, hasVision) }
        return ExtractRoute(resolved, hasVision, imagePages)
    }

    private fun resolvedModelCanSee(resolved: ResolvedFormModel, list: SavedList?): Boolean {
        if (list == null) return resolved.source == "override"
        if (list.models.any { it.id == resolved.modelId && it.ocr }) return false
        val vision = Router.vision(resolved.modelId, list)
        return vision == Tri.Yes || (resolved.source == "override" && vision != Tri.No)
    }

    private suspend fun extractOnce(
        pages: List<FormPage>,
        dir: File,
        s: Settings,
        setLanguage: String,
        lists: Map<String, SavedList> = Catalog.lists.value,
        askExtract: (suspend (model: String, msgs: JsonArray, maxTokens: Int) -> Pair<String, String?>)? = null,
    ): ExtractOutcome {
        val usable = pages.filter { !it.failed }
        if (usable.isEmpty()) return ExtractOutcome(FormServerState.PhoneOnly, null, FormCallError.None)

        val chatUse = Jobs.use(s, ModelJob.Chat, lists)
        if (askExtract == null && (s.servers.isEmpty() || chatUse == null || chatUse.model.isBlank())) {
            return ExtractOutcome(FormServerState.NoModel, null, FormCallError.NoModel)
        }
        if (askExtract == null && (!chatUse!!.server.ready || GatewayLink.down(s, ModelJob.Chat))) {
            return ExtractOutcome(FormServerState.Away, null, FormCallError.Away)
        }

        val route = resolveExtractRoute(usable, s, lists, askExtractPresent = askExtract != null)
            ?: return ExtractOutcome(FormServerState.NoModel, null, FormCallError.NoModel)
        val resolved = route.resolved
        val hasVision = route.hasVision
        val imagePages = route.imagePages
        val needsImages = imagePages.isNotEmpty()
        val eyes = if (askExtract == null && !hasVision) app.caboose.scan.PaperServer.eyes(s, lists) else app.caboose.scan.PaperServer.Eyes.None
        val ocrReader = eyes is app.caboose.scan.PaperServer.Eyes.Model && eyes.reader

        val maskedLinesByPage = usable.associate { it.number to maskLockedLines(it.lines) }
        val pageTexts = usable.map { p ->
            val maskedPhoneText = maskedLinesByPage.getValue(p.number).joinToString("\n") { it.text }
            val text = if (!hasVision && ocrReader && p.poor && p.file.isNotEmpty()) {
                val f = File(dir, p.file)
                val ocr = if (f.isFile) runCatching { encodeResizedBytes(f, PAGE_EDGE, p.lines) }.getOrNull()?.let { app.caboose.scan.PaperServer.read(s, it, lists) } else null
                ocr?.takeIf { it.isNotBlank() }?.let(::maskLockedRawText) ?: maskedPhoneText
            } else {
                maskedPhoneText
            }
            p.number to text
        }
        val promptText = FormRead.extractUserPrompt(pageTexts, maskedLinesByPage, hasImages = needsImages)

        val userMsg = buildJsonObject {
            put("role", "user")
            if (needsImages) {
                put(
                    "content",
                    JsonArray(
                        buildList {
                            add(buildJsonObject { put("type", "text"); put("text", promptText) })
                            for (p in imagePages) {
                                if (p.file.isEmpty()) continue
                                val f = File(dir, p.file)
                                if (!f.isFile) continue
                                val b64 = encodeResized(f, FormImageMath.MAX_IMAGE_EDGE, p.lines) ?: continue
                                add(
                                    buildJsonObject {
                                        put("type", "image_url")
                                        put("image_url", buildJsonObject { put("url", "data:image/jpeg;base64,$b64") })
                                    },
                                )
                            }
                        },
                    ),
                )
            } else {
                put("content", promptText)
            }
        }

        val msgs = JsonArray(
            listOf(
                buildJsonObject { put("role", "system"); put("content", FormRead.EXTRACT_ASK) },
                userMsg,
            ),
        )
        val reqBytes = msgs.toString().toByteArray(Charsets.UTF_8).size
        val maxTokens = if (needsImages) FormTranslate.EXTRACT_VISION_MAX_TOKENS else FormTranslate.EXTRACT_TEXT_MAX_TOKENS

        val rawPair = try {
            if (askExtract != null) {
                askExtract(resolved.modelId, msgs, maxTokens)
            } else {
                val detail = withTimeoutOrNull(WAIT_MS) {
                    Rh(s).converseDetailed(resolved.modelId, msgs, null, EXTRACT_SESSION, "interactive", maxTokens, Tally(24_000))
                }
                if (detail == null) return ExtractOutcome(FormServerState.Away, null, FormCallError.Away, reqBytes = reqBytes)
                val out = FormRead.parseExtraction(
                    raw = detail.text,
                    finish = detail.finish,
                    pageTexts = pageTexts.toMap(),
                    pageLines = maskedLinesByPage,
                    verifyQuotes = true,
                    poorPages = if (needsImages) imagePages.filter { it.poor }.map { it.number }.toSet() else emptySet(),
                )
                val serverState = when (out.error) {
                    FormCallError.None -> FormServerState.Ok
                    FormCallError.Truncated, FormCallError.BrokenJson -> FormServerState.Truncated
                    FormCallError.NoModel -> FormServerState.NoModel
                    FormCallError.Away -> FormServerState.Away
                }
                return ExtractOutcome(serverState, out.parsed, out.error, reqBytes = reqBytes, outTokens = detail.completionTokens)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return ExtractOutcome(FormServerState.Away, null, FormCallError.Away, reqBytes = reqBytes)
        }

        val out = FormRead.parseExtraction(
            raw = rawPair.first,
            finish = rawPair.second,
            pageTexts = pageTexts.toMap(),
            pageLines = maskedLinesByPage,
            verifyQuotes = true,
            poorPages = if (needsImages) imagePages.filter { it.poor }.map { it.number }.toSet() else emptySet(),
        )
        val serverState = when (out.error) {
            FormCallError.None -> FormServerState.Ok
            FormCallError.Truncated, FormCallError.BrokenJson -> FormServerState.Truncated
            FormCallError.NoModel -> FormServerState.NoModel
            FormCallError.Away -> FormServerState.Away
        }
        return ExtractOutcome(serverState, out.parsed, out.error, reqBytes = reqBytes)
    }

    private fun assembleNote(
        pages: List<FormPage>,
        parsed: FormRead.ParsedForm?,
        serverState: FormServerState,
        setLanguage: String,
        sourceKind: String,
        dir: File,
        stamp: Long,
        temporary: Boolean,
        createdAt: Long,
        extractionDone: Boolean,
        sourceHash: String,
    ): FormNote {
        val enrichedPages = pages.map { p ->
            val pTitle = parsed?.pageTitles?.get(p.number).orEmpty()
            val pLang = parsed?.pageLanguages?.get(p.number).orEmpty().ifBlank {
                p.language.ifBlank { FormRead.guessPrintedLanguage(p.lines.map { it.text }, setLanguage) }
            }
            p.copy(title = pTitle, language = pLang)
        }
        val rawFields = if (parsed != null && parsed.fields.isNotEmpty()) {
            parsed.fields
        } else {
            FormRead.fromPhoneLines(enrichedPages, setLanguage)
        }
        val pagesByNum = enrichedPages.associateBy { it.number }
        val croppedFields = rawFields.mapIndexed { idx, raw ->
            val safe = FormRules.enforcePrivacy(raw).copy(number = idx + 1)
            val page = pagesByNum[safe.page]
            val cropName = "form_${stamp}_p${safe.page}_f${safe.number}.jpg"
            val cropFile = File(dir, cropName)
            val saved = saveFieldCrop(safe, page, dir, cropFile)
            safe.copy(cropFile = if (saved) cropName else "")
        }

        val batchQuestion = FormRules.detectTwoForms(enrichedPages)
        return FormNote(
            title = parsed?.title?.takeIf { it.isNotBlank() } ?: "Paper form",
            subtitle = parsed?.subtitle.orEmpty(),
            sourceKind = sourceKind,
            totalPages = enrichedPages.size.coerceAtLeast(1),
            pages = enrichedPages,
            fields = croppedFields,
            setLanguage = setLanguage,
            serverState = serverState,
            splitBatch = batchQuestion,
            temporary = temporary,
            createdAt = createdAt,
            extractionDone = extractionDone,
            sourceHash = sourceHash,
        )
    }

    /**
     * Cuts the field crop from the upright page JPEG. Locked fields are masked with a solid
     * charcoal block BEFORE saving so no raw sensitive pixels ever exist in the crop file.
     */
    private fun saveFieldCrop(field: FormField, page: FormPage?, dir: File, dest: File): Boolean {
        if (field.notInPhoto) return false
        if (field.state == FormState.Locked || field.lockedType != null) {
            return writeMaskedCrop(480, 120, dest)
        }
        if (page == null || page.file.isEmpty()) return false
        val srcFile = File(dir, page.file)
        if (!srcFile.isFile) return false
        val spot = field.spot ?: return false
        return runCatching {
            val whole = BitmapFactory.decodeFile(srcFile.path) ?: return@runCatching false
            val padY = ((spot.bottom - spot.top) * whole.height * 0.45f).coerceAtLeast(12f)
            val padX = (whole.width * 0.02f).coerceAtLeast(8f)
            val x = (spot.left * whole.width - padX).toInt().coerceIn(0, whole.width - 2)
            val y = (spot.top * whole.height - padY).toInt().coerceIn(0, whole.height - 2)
            val right = (spot.right * whole.width + padX).toInt().coerceIn(x + 1, whole.width)
            val bottom = (spot.bottom * whole.height + padY).toInt().coerceIn(y + 1, whole.height)
            val crop = Bitmap.createBitmap(whole, x, y, (right - x).coerceAtLeast(1), (bottom - y).coerceAtLeast(1))
            dest.outputStream().use { crop.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            crop.recycle()
            whole.recycle()
            true
        }.getOrDefault(false)
    }

    private fun writeMaskedCrop(width: Int, height: Int, dest: File): Boolean = runCatching {
        val bmp = Bitmap.createBitmap(width.coerceAtLeast(120), height.coerceAtLeast(64), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(39, 39, 35))
        val stripe = Paint().apply {
            color = Color.rgb(66, 66, 58)
            strokeWidth = 6f
        }
        var x = -bmp.height.toFloat()
        while (x < bmp.width + bmp.height) {
            canvas.drawLine(x, bmp.height.toFloat(), x + bmp.height.toFloat(), 0f, stripe)
            x += 24f
        }
        dest.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bmp.recycle()
        true
    }.getOrDefault(false)

    private fun hasInlineLockedValue(text: String): Boolean {
        val colon = text.indexOf(':')
        if (colon >= 0) {
            val tail = text.substring(colon + 1).trim()
            return tail.isNotEmpty() && !tail.all { it in "_.- \t" }
        }
        return text.trim().split(Regex("\\s+")).drop(1).any { tok -> tok.any(Char::isDigit) }
    }

    internal fun maskLockedLineText(text: String): String {
        if (FormRules.lockedTypeOf(text) == null) return text
        val colon = text.indexOf(':')
        if (colon >= 0) {
            val head = text.substring(0, colon + 1)
            val tail = text.substring(colon + 1).trim()
            return if (tail.isEmpty() || tail.all { it in "_.- \t" }) text else "$head [locked]"
        }
        val tokens = text.trim().split(Regex("\\s+"))
        val valueAt = (1 until tokens.size).firstOrNull { tokens[it].any(Char::isDigit) } ?: return text
        return tokens.take(valueAt).joinToString(" ") + " [locked]"
    }

    private fun hasValidSpot(spot: Spot): Boolean =
        spot != PaperPages.NOWHERE && spot.right > spot.left && spot.bottom > spot.top

    private fun isLockedValueContinuation(prev: FormLine, curr: FormLine): Boolean {
        if (FormRules.lockedTypeOf(prev.text) == null || hasInlineLockedValue(prev.text)) return false
        if (FormRules.lockedTypeOf(curr.text) != null || FormRules.isSignature(curr.text)) return false
        if (':' in curr.text || FormRules.classifyKind(curr.text) != FormKind.Text) return false
        if (!curr.text.any(Char::isDigit)) return false
        if (prev.column > 0 && curr.column > 0 && prev.column != curr.column) return false
        if (hasValidSpot(prev.spot) && hasValidSpot(curr.spot)) {
            val prevH = (prev.spot.bottom - prev.spot.top).coerceAtLeast(0.01f)
            val horizOverlap = minOf(prev.spot.right, curr.spot.right) > maxOf(prev.spot.left, curr.spot.left)
            val sameCol = prev.column > 0 && prev.column == curr.column
            if (!horizOverlap && !sameCol) return false
            if (curr.spot.top < prev.spot.top || curr.spot.top - prev.spot.bottom > maxOf(prevH * 2.2f, 0.04f)) return false
        }
        return true
    }

    private fun lockedLineIndices(lines: List<FormLine>): Set<Int> {
        val out = mutableSetOf<Int>()
        for (i in lines.indices) {
            if (FormRules.lockedTypeOf(lines[i].text) != null) {
                out += i
            } else if (i > 0 && isLockedValueContinuation(lines[i - 1], lines[i])) {
                out += i
            }
        }
        return out
    }

    /** Replaces locked-field values (same-line or immediate digit continuation) with `[locked]` before sending. */
    internal fun maskLockedLines(lines: List<FormLine>): List<FormLine> {
        val locked = lockedLineIndices(lines)
        return lines.mapIndexed { i, line ->
            when {
                i !in locked -> line
                FormRules.lockedTypeOf(line.text) != null -> line.copy(text = maskLockedLineText(line.text))
                else -> line.copy(text = "[locked]")
            }
        }
    }

    internal fun maskLockedRawText(raw: String): String {
        val lines = raw.split('\n').map { FormLine(it, PaperPages.NOWHERE) }
        return maskLockedLines(lines).joinToString("\n") { it.text }
    }

    /** Computes opaque mask boxes covering locked OCR lines without overlapping unlocked neighbors or columns. */
    internal fun lockedMaskSpots(lines: List<FormLine>): List<Spot> {
        val locked = lockedLineIndices(lines)
        val out = mutableListOf<Spot>()
        for (i in locked) {
            val line = lines[i]
            val spot = line.spot
            if (!hasValidSpot(spot)) continue
            val lineH = (spot.bottom - spot.top).coerceAtLeast(0.01f)
            val padX = 0.01f
            val padY = (lineH * 0.2f).coerceAtLeast(0.005f)
            val left = (spot.left - padX).coerceIn(0f, 1f)
            var top = (spot.top - padY).coerceIn(0f, 1f)
            var right = (spot.right + padX).coerceIn(0f, 1f)
            var bottom = (spot.bottom + padY).coerceIn(0f, 1f)

            var maxRight = 0.98f
            for (j in lines.indices) {
                if (j in locked) continue
                val other = lines[j]
                if (!hasValidSpot(other.spot)) continue
                val sameRow = other.spot.bottom > spot.top - lineH * 0.5f && other.spot.top < spot.bottom + lineH * 0.5f
                val nextCol = other.column > 0 && line.column > 0 && other.column > line.column
                if (other.spot.left > spot.right - 0.01f && (sameRow || nextCol)) {
                    maxRight = minOf(maxRight, other.spot.left - 0.008f)
                }
            }
            if (FormRules.lockedTypeOf(line.text) != null && !hasInlineLockedValue(line.text)) {
                right = minOf(maxRight, spot.right + 0.40f).coerceAtLeast(spot.right)
            } else {
                right = minOf(right, maxOf(maxRight, spot.right))
            }
            for (j in lines.indices) {
                if (j in locked) continue
                val other = lines[j]
                if (!hasValidSpot(other.spot)) continue
                val horizOverlap = minOf(right, other.spot.right) > maxOf(left, other.spot.left)
                if (!horizOverlap) continue
                if (other.spot.bottom <= spot.top && other.spot.bottom + 0.004f > top) {
                    top = minOf(spot.top, other.spot.bottom + 0.004f)
                }
                if (other.spot.top >= spot.bottom && other.spot.top - 0.004f < bottom) {
                    bottom = maxOf(spot.bottom, other.spot.top - 0.004f)
                }
            }
            if (right > left && bottom > top) out += Spot(left, top, right, bottom)
        }
        return out
    }

    private fun drawLockedMasks(bmp: Bitmap, spots: List<Spot>) {
        val canvas = Canvas(bmp)
        val fill = Paint().apply { color = Color.rgb(39, 39, 35) }
        val stripe = Paint().apply {
            color = Color.rgb(66, 66, 58)
            strokeWidth = 6f
        }
        for (spot in spots) {
            val l = (spot.left * bmp.width).coerceIn(0f, bmp.width.toFloat())
            val t = (spot.top * bmp.height).coerceIn(0f, bmp.height.toFloat())
            val r = (spot.right * bmp.width).coerceIn(l, bmp.width.toFloat())
            val bt = (spot.bottom * bmp.height).coerceIn(t, bmp.height.toFloat())
            if (r <= l || bt <= t) continue
            canvas.save()
            canvas.clipRect(l, t, r, bt)
            canvas.drawRect(l, t, r, bt, fill)
            val h = bt - t
            var x = l - h
            while (x < r + h) {
                canvas.drawLine(x, bt, x + h, t, stripe)
                x += 24f
            }
            canvas.restore()
        }
    }

    /** Decodes from pixels (dropping EXIF/GPS), scales to [maxEdge], masks locked boxes, and encodes JPEG bytes. */
    internal fun encodeResizedBytes(file: File, maxEdge: Int, lines: List<FormLine> = emptyList()): ByteArray? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val sample = FormImageMath.sampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
        val rawDecoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
        val decoded = app.caboose.vision.ImageMeta.applyExifOrientation(file, rawDecoded)
        val (targetW, targetH) = FormImageMath.scaledSize(decoded.width, decoded.height, maxEdge)
        val scaled = if (targetW < decoded.width || targetH < decoded.height) {
            Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also { decoded.recycle() }
        } else {
            decoded
        }
        val masks = lockedMaskSpots(lines)
        val finalBmp = if (masks.isNotEmpty()) {
            val mutable = if (scaled.isMutable) scaled else scaled.copy(Bitmap.Config.ARGB_8888, true).also { scaled.recycle() }
            if (mutable == null) return@runCatching null
            drawLockedMasks(mutable, masks)
            mutable
        } else {
            scaled
        }
        val out = ByteArrayOutputStream()
        finalBmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        finalBmp.recycle()
        out.toByteArray()
    }.getOrNull()

    /** Decodes with power-of-two subsampling, scales to [maxEdge], masks locked boxes, and base64-encodes JPEG. */
    private fun encodeResized(file: File, maxEdge: Int, lines: List<FormLine> = emptyList()): String? =
        encodeResizedBytes(file, maxEdge, lines)?.let { Base64.getEncoder().encodeToString(it) }
}
