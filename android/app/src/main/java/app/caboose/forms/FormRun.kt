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
import app.caboose.agent.SavedList
import app.caboose.agent.Tally
import app.caboose.agent.converse
import app.caboose.data.AppDb
import app.caboose.data.ModelJob
import app.caboose.data.PersonLanguage
import app.caboose.data.Settings
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.People
import app.caboose.net.Rh
import app.caboose.scan.PaperPage
import app.caboose.scan.PaperPages
import app.caboose.scan.Spot
import app.caboose.ui.GatewayLink
import app.caboose.vision.Photo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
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
 * Orchestrates reading a paper or PDF form on the phone first, optionally asking the person's
 * own server once for fields/options/translations, saving upright page images and cropped field
 * images (with locked fields masked BEFORE saving), and matching saved answers on the phone.
 */
object FormRun {
    private const val SESSION = "form-read"
    private const val WAIT_MS = 90_000L
    private const val PAGE_EDGE = 1800
    private const val CROP_EDGE = 1200

    class Made(val note: FormNote, val firstPageFile: File?)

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
    ): Made = withContext(Dispatchers.IO) {
        val stamp = System.nanoTime()
        dir.mkdirs()
        val setLanguage = PersonLanguage.name(s)
        val hasPdf = files.any { runCatching { PaperPages.isPdf(it) }.getOrDefault(false) }

        val pages = readInputPages(ctx, files, dir, stamp, startNumber = 1, maxPages = FormNote.MAX_PAGES, step = step)
        val (serverState, parsed) = askServerOnce(pages, dir, s, setLanguage)

        val baseNote = assembleNote(
            pages = pages,
            parsed = parsed,
            serverState = serverState,
            setLanguage = setLanguage,
            sourceKind = if (hasPdf) FormSay.SOURCE_PDF else FormSay.SOURCE_PHOTO,
            dir = dir,
            stamp = stamp,
            temporary = temp,
            createdAt = System.currentTimeMillis(),
        )
        val matched = matchOnPhone(ctx, baseNote, db, temp, today)
        val firstFile = matched.pages.firstOrNull { it.file.isNotEmpty() }?.let { File(dir, it.file) }
        Made(matched, firstFile)
    }

    /** Retries the server read on missing translations/fields (or one failed page) without duplicating fields or dropping typed answers. */
    suspend fun retry(
        ctx: Context,
        existing: FormNote,
        s: Settings,
        db: AppDb,
        dir: File,
        temp: Boolean,
        onlyPage: Int? = null,
        today: LocalDate = LocalDate.now(),
    ): FormNote = withContext(Dispatchers.IO) {
        val setLanguage = existing.setLanguage.ifBlank { PersonLanguage.name(s) }
        val targets = if (onlyPage != null) existing.pages.filter { it.number == onlyPage } else existing.pages
        if (targets.isEmpty()) return@withContext existing

        val refreshedPages = targets.map { p ->
            if (!p.failed || p.file.isEmpty()) p
            else {
                val f = File(dir, p.file)
                if (!f.isFile) p else reReadSinglePage(ctx, f, p.number, dir, System.nanoTime())
            }
        }
        val (serverState, parsed) = askServerOnce(refreshedPages, dir, s, setLanguage)
        val stamp = System.nanoTime()
        val fresh = assembleNote(
            pages = refreshedPages,
            parsed = parsed,
            serverState = serverState,
            setLanguage = setLanguage,
            sourceKind = existing.sourceKind,
            dir = dir,
            stamp = stamp,
            temporary = temp,
            createdAt = existing.createdAt,
        )
        val merged = FormRules.mergeRetry(existing, fresh, onlyPage = onlyPage)
        matchOnPhone(ctx, merged, db, temp, today)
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
    ): FormNote = withContext(Dispatchers.IO) {
        val remaining = (FormNote.MAX_PAGES - existing.pages.size).coerceAtLeast(0)
        if (remaining == 0 || files.isEmpty()) return@withContext existing
        val stamp = System.nanoTime()
        dir.mkdirs()
        val startNum = (existing.pages.maxOfOrNull { it.number } ?: 0) + 1
        val addedPages = readInputPages(ctx, files, dir, stamp, startNumber = startNum, maxPages = remaining, step = step)
        val setLanguage = existing.setLanguage.ifBlank { PersonLanguage.name(s) }
        val (serverState, parsed) = askServerOnce(addedPages, dir, s, setLanguage)
        val fresh = assembleNote(
            pages = addedPages,
            parsed = parsed,
            serverState = serverState,
            setLanguage = setLanguage,
            sourceKind = existing.sourceKind,
            dir = dir,
            stamp = stamp,
            temporary = temp,
            createdAt = existing.createdAt,
        )
        var merged = existing.copy(serverState = serverState)
        for (p in fresh.pages) {
            merged = FormRules.mergeAddedPage(merged, p, fresh.fields.filter { it.page == p.number })
        }
        matchOnPhone(ctx, merged, db, temp, today)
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
                PaperPages.read(ctx, file, false, words = true, eye = null).firstOrNull()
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
                PaperPages.read(ctx, f, isPdf, words = true, eye = null) { p, n ->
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
                val lines = pp.lines.map { FormLine(it.text, it.spot) }
                out += FormPage(
                    number = pNum,
                    file = if (dims != null) fileName else "",
                    width = dims?.first ?: 0,
                    height = dims?.second ?: 0,
                    failed = false,
                    poor = pp.poor,
                    by = pp.by,
                    lines = lines,
                )
            }
        }
        return out
    }

    private fun reReadSinglePage(ctx: Context, f: File, pageNumber: Int, dir: File, stamp: Long): FormPage {
        val pp = runCatching { PaperPages.read(ctx, f, false, words = true, eye = null).firstOrNull() }.getOrNull()
            ?: return FormPage(number = pageNumber, file = f.name, failed = true, poor = true)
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
            lines = pp.lines.map { FormLine(it.text, it.spot) },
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

    private suspend fun askServerOnce(
        pages: List<FormPage>,
        dir: File,
        s: Settings,
        setLanguage: String,
        lists: Map<String, SavedList> = Catalog.lists.value,
    ): Pair<FormServerState, FormRead.ParsedForm?> {
        val usable = pages.filter { !it.failed }
        if (usable.isEmpty()) return FormServerState.PhoneOnly to null

        val chatUse = Jobs.use(s, ModelJob.Chat, lists)
        if (s.servers.isEmpty() || chatUse == null || chatUse.model.isBlank()) {
            return FormServerState.NoModel to null
        }
        if (!chatUse.server.ready || GatewayLink.down(s, ModelJob.Chat)) {
            return FormServerState.Away to null
        }

        val eyes = app.caboose.scan.PaperServer.eyes(s, lists)
        val visionModel = (eyes as? app.caboose.scan.PaperServer.Eyes.Model)?.takeUnless { it.reader }
        val hasVision = visionModel != null
        val model = visionModel?.id ?: chatUse.model
        val ocrReader = eyes is app.caboose.scan.PaperServer.Eyes.Model && eyes.reader

        val pageTexts = usable.map { p ->
            val phoneText = p.lines.joinToString("\n") { it.text }
            val text = if (!hasVision && ocrReader && p.poor && p.file.isNotEmpty()) {
                val f = File(dir, p.file)
                val ocr = if (f.isFile) runCatching { f.readBytes() }.getOrNull()?.let { app.caboose.scan.PaperServer.read(s, it, lists) } else null
                ocr?.takeIf { it.isNotBlank() } ?: phoneText
            } else {
                phoneText
            }
            p.number to text
        }
        val promptText = FormRead.userPrompt(setLanguage, pageTexts, hasImages = hasVision)

        val userMsg = buildJsonObject {
            put("role", "user")
            if (hasVision) {
                put(
                    "content",
                    JsonArray(
                        buildList {
                            add(buildJsonObject { put("type", "text"); put("text", promptText) })
                            for (p in usable) {
                                if (p.file.isEmpty()) continue
                                val f = File(dir, p.file)
                                if (!f.isFile) continue
                                val b64 = encodeResized(f, 1600) ?: continue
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
                buildJsonObject { put("role", "system"); put("content", FormRead.ASK) },
                userMsg,
            ),
        )

        val raw = try {
            withTimeoutOrNull(WAIT_MS) {
                Rh(s).converse(model, msgs, null, SESSION, "interactive", 4_000, Tally(24_000)).first
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return FormServerState.Away to null
        } ?: return FormServerState.Away to null

        val parsed = FormRead.parse(
            raw = raw,
            pageTexts = pageTexts.toMap(),
            pageLines = usable.associate { it.number to it.lines },
            setLanguage = setLanguage,
            // Verify printed quotes verbatim on clean pages; only skip poor pages when vision read the image directly.
            verifyQuotes = true,
            poorPages = if (hasVision) usable.filter { it.poor }.map { it.number }.toSet() else emptySet(),
        )
        return if (parsed != null) FormServerState.Ok to parsed else FormServerState.Away to null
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

    private fun encodeResized(file: File, maxEdge: Int): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        bmp.recycle()
        Base64.getEncoder().encodeToString(out.toByteArray())
    }.getOrNull()
}
