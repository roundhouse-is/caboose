package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.forms.*
import app.caboose.scan.Spot
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/**
 * UI, accessibility, PDF omission, and shot tests for Fill a form (#461).
 * Invented data only. Pass `-e shots true` to write PNGs into external files `shots/`.
 */
class FormUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private lateinit var tempDir: File

    @Before
    fun setup() {
        tempDir = File(ctx.cacheDir, "form-ui-test").apply { deleteRecursively(); mkdirs() }
        writeSamplePage("p1.jpg", "Musikschule Auenfeld")
        writeSamplePage("p2.jpg", "Musikschule Auenfeld - Page 2")
        writeCrop("c1.jpg", "Name des Kindes")
        writeCrop("c2.jpg", "Geburtsdatum")
        writeCrop("c3.jpg", "Anschrift")
        writeCrop("c4.jpg", "Telefon")
        writeCrop("c5.jpg", "E-Mail (optional)")
        writeCrop("c6.jpg", "Wunschinstrument")
        writeCrop("c7.jpg", "Bisherige Erfahrung")
        writeCrop("c9.jpg", "Unterschrift")
    }

    private fun writeSamplePage(name: String, title: String) {
        val bmp = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 26f }
        c.drawText(title, 36f, 64f, p)
        val line = Paint().apply { color = Color.GRAY; strokeWidth = 2f }
        (1..6).forEach { i ->
            val y = 120f + i * 95f
            c.drawLine(36f, y, 560f, y, line)
            c.drawText("Field line $i", 36f, y - 12f, p)
        }
        File(tempDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bmp.recycle()
    }

    private fun writeCrop(name: String, label: String) {
        val bmp = Bitmap.createBitmap(480, 110, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.rgb(250, 248, 242))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(20, 20, 18); textSize = 24f }
        c.drawText(label, 20f, 44f, p)
        val line = Paint().apply { color = Color.rgb(120, 120, 110); strokeWidth = 2f }
        c.drawLine(20f, 84f, 460f, 84f, line)
        File(tempDir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        bmp.recycle()
    }

    private fun inventedNineFieldForm(): FormNote = FormNote(
        title = "Music school enrolment",
        subtitle = "Musikschule Auenfeld",
        sourceKind = FormSay.SOURCE_PHOTO,
        totalPages = 2,
        pages = listOf(
            FormPage(1, file = "p1.jpg", width = 600, height = 800, language = "German"),
            FormPage(2, file = "p2.jpg", width = 600, height = 800, language = "German"),
        ),
        setLanguage = "English",
        fields = listOf(
            FormField("f1", 1, 1, "Name des Kindes", "Child's name", "German", kind = FormKind.ChildName, state = FormState.Ready, spot = Spot(0.06f, 0.14f, 0.94f, 0.24f), cropFile = "c1.jpg", value = "Mila Hartwig", sourceKind = FormSourceKind.People, sourceLabel = "From People: Mila, your daughter", sourceProof = "Born 12 May 2019."),
            FormField("f2", 1, 2, "Geburtsdatum", "Date of birth", "German", kind = FormKind.BirthDate, state = FormState.Ready, spot = Spot(0.06f, 0.26f, 0.94f, 0.36f), cropFile = "c2.jpg", value = "12 May 2019", sourceKind = FormSourceKind.People, sourceLabel = "From People: Mila, your daughter"),
            FormField("f3", 1, 3, "Anschrift", "Address", "German", kind = FormKind.Address, state = FormState.Ready, spot = Spot(0.06f, 0.38f, 0.94f, 0.48f), cropFile = "c3.jpg", value = "Kastanienring 14, 21073 Auenfeld", sourceKind = FormSourceKind.AboutMe, sourceLabel = "From About me: Home address"),
            FormField("f4", 1, 4, "Telefon", "Phone", "German", kind = FormKind.Phone, state = FormState.Ready, spot = Spot(0.06f, 0.50f, 0.94f, 0.60f), cropFile = "c4.jpg", value = "+49 151 555 0142", sourceKind = FormSourceKind.AboutMe, sourceLabel = "From About me: Phone"),
            FormField("f5", 1, 5, "E-Mail (optional)", "E-Mail (optional)", "English", kind = FormKind.Email, state = FormState.Ready, spot = Spot(0.06f, 0.62f, 0.94f, 0.72f), cropFile = "c5.jpg", value = "lena.hartwig@example.test", sourceKind = FormSourceKind.AboutMe, sourceLabel = "From About me: Email"),
            FormField("f6", 1, 6, "Wunschinstrument", "Preferred instrument", "German", kind = FormKind.Text, state = FormState.Unknown, spot = Spot(0.06f, 0.74f, 0.94f, 0.84f), cropFile = "c6.jpg"),
            FormField("f7", 2, 7, "Bisherige Erfahrung", "Previous experience", "German", handwrittenLabel = true, kind = FormKind.Text, state = FormState.Check, spot = Spot(0.06f, 0.14f, 0.94f, 0.24f), cropFile = "c7.jpg", value = "2 years", sourceKind = FormSourceKind.EarlierForm, sourceLabel = "From your last form, 4 Nov 2026"),
            FormRules.enforcePrivacy(FormField("f8", 2, 8, "Ausweisnummer", "ID document number", "German", kind = FormKind.Locked, state = FormState.Locked, spot = Spot(0.06f, 0.30f, 0.94f, 0.40f))),
            FormRules.enforcePrivacy(FormField("f9", 2, 9, "Unterschrift", "Signature", "German", kind = FormKind.Signature, state = FormState.SignByHand, spot = Spot(0.06f, 0.46f, 0.94f, 0.56f), cropFile = "c9.jpg")),
        ),
    )

    private fun waits(text: String) {
        page.waitUntil(5_000) {
            page.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() ||
                page.onAllNodesWithContentDescription(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        inst.uiAutomation.waitForIdle(400, 8_000)
        val bmp = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }
            .resolve("$name.png")
            .outputStream()
            .use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun lockedAndSignatureHaveNoCopyAndShowOriginalFlipsLocally() {
        val note = mutableStateOf(inventedNineFieldForm())
        page.setContent {
            CabooseTheme("dark") {
                Box(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState())) {
                    FormReviewBody(
                        note = note.value,
                        dir = tempDir.path,
                        counts = FormRules.counts(note.value.fields),
                        missingPages = emptyList(),
                        failedPages = emptyList(),
                        hasTranslation = true,
                        temporary = false,
                        splitLayout = false,
                        selectedFieldId = "f1",
                        onToggleOriginal = { note.value = FormRules.toggleOriginal(note.value) },
                    )
                }
            }
        }
        page.onNodeWithText("Save filled copy").assertIsNotEnabled()
        page.onNodeWithContentDescription("field 1 of 9, Ready, Child's name", substring = true).assertExists()
        page.onNodeWithText("Show original").performClick()
        page.onAllNodesWithContentDescription("Child's name", substring = true).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        page.onNodeWithContentDescription("field 1 of 9, Ready, Name des Kindes", substring = true).assertExists()
        page.onNodeWithContentDescription("Ausweisnummer", substring = true).performScrollTo().assertExists()
        page.onNodeWithContentDescription("Unterschrift", substring = true).performScrollTo().assertExists()
        assertEquals(5, page.onAllNodesWithText("Copy").fetchSemanticsNodes().size)
    }

    @Test
    fun pdfWritesValidOnePageDocumentWithoutLockedOrSignature() {
        val base = inventedNineFieldForm()
        val withRawSecrets = base.copy(
            fields = base.fields.map { f ->
                when (f.id) {
                    "f8" -> f.copy(value = "ID-SECRET-999", handwrittenValue = "HW-ID")
                    "f9" -> f.copy(value = "Lena Sign", handwrittenValue = "Lena Sign")
                    else -> f
                }
            },
        )
        val withoutRestricted = base.copy(fields = base.fields.take(7))
        assertTrue(FormRules.pdfFields(withRawSecrets.fields).none { it.id == "f8" || it.id == "f9" })

        val today = LocalDate.of(2026, 12, 30)
        val fWith = File(tempDir, "with.pdf")
        val fWithout = File(tempDir, "without.pdf")
        val pagesWith = fWith.outputStream().use { FormPdf.write(withRawSecrets, tempDir, it, today) }
        val pagesWithout = fWithout.outputStream().use { FormPdf.write(withoutRestricted, tempDir, it, today) }
        assertEquals(1, pagesWith)
        assertEquals(1, pagesWithout)
        assertEquals("%PDF-", fWith.inputStream().use { ByteArray(5).also { buf -> it.read(buf) }.decodeToString() })
        val rawPdf = String(fWith.readBytes(), Charsets.ISO_8859_1)
        for (tag in listOf("/Producer", "/Creator", "/Author", "/Subject", "/Keywords", "/CreationDate", "/ModDate", "Skia", "PDFium", "ID-SECRET-999", "HW-ID", "Lena Sign")) {
            assertFalse("form PDF leaked $tag", tag in rawPdf)
        }

        fun render(file: File): Bitmap =
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { r ->
                    assertEquals(1, r.pageCount)
                    r.openPage(0).use { p ->
                        Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888).also { bmp ->
                            bmp.eraseColor(Color.WHITE)
                            p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        }
                    }
                }
            }
        val bWith = render(fWith)
        val bWithout = render(fWithout)
        try {
            assertTrue("Locked and signature fields must produce identical rendered PDF output", bWith.sameAs(bWithout))
        } finally {
            bWith.recycle()
            bWithout.recycle()
        }
    }

    @Test
    fun largestTextStacksButtonsWithMinTargetsAndScrollsCapture() {
        val screen = mutableStateOf("review")
        val form = inventedNineFieldForm()
        val scale = 2f
        val pxPerDp = ctx.resources.displayMetrics.density
        page.setContent {
            val d = LocalDensity.current
            val cfg = Configuration(LocalConfiguration.current).apply {
                fontScale = scale
                screenWidthDp = 360
                screenHeightDp = 640
            }
            CompositionLocalProvider(LocalConfiguration provides cfg, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme("light") {
                    key(screen.value) {
                        Box(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState())) {
                            when (screen.value) {
                                "review" -> FormReviewBody(form, tempDir.path, FormRules.counts(form.fields), emptyList(), emptyList(), true, false, false, "f1")
                                "capture" -> FormCaptureSheet(false, {}, {}, {}, {})
                            }
                        }
                    }
                }
            }
        }
        waits("Child's name")
        val rootBounds = page.onRoot().fetchSemanticsNode().boundsInRoot
        val copyBounds = page.onAllNodesWithText(FormSay.COPY)[0].fetchSemanticsNode().boundsInRoot
        val editBounds = page.onAllNodesWithText(FormSay.EDIT)[0].fetchSemanticsNode().boundsInRoot
        val notSureBounds = page.onAllNodesWithText(FormSay.NOT_SURE)[0].fetchSemanticsNode().boundsInRoot
        val minPx = 48f * pxPerDp - 1f
        assertTrue("Copy target >= 48dp", copyBounds.height >= minPx)
        assertTrue("Edit target >= 48dp", editBounds.height >= minPx)
        assertTrue("Not sure target >= 48dp", notSureBounds.height >= minPx)
        assertTrue("Copy stacked above Edit", copyBounds.bottom <= editBounds.top + 1f)
        assertTrue("Edit stacked above Not sure", editBounds.bottom <= notSureBounds.top + 1f)
        assertEquals(copyBounds.width, editBounds.width, 2f)
        assertTrue("No sideways overflow", notSureBounds.right <= rootBounds.right + 1f)
        val countsBounds = page.onNodeWithContentDescription("5 ready, 1 to check, 3 by hand").fetchSemanticsNode().boundsInRoot
        assertTrue("Counts wrap within screen width", countsBounds.right <= rootBounds.right + 1f)

        page.runOnIdle { screen.value = "capture" }
        waits(FormSay.CAPTURE_TITLE)
        page.onNodeWithText(FormSay.CAPTURE_PDF).performScrollTo().assertIsDisplayed()
        page.onNodeWithText(FormSay.CAPTURE_PRIVACY).performScrollTo().assertIsDisplayed()
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        if (!shots) return
        val state = mutableStateOf("review")
        val form = inventedNineFieldForm()
        val lockedOnly = form.copy(fields = listOf(form.fields[7], form.fields[8]))
        val missing = form.copy(
            pages = listOf(form.pages.first()),
            fields = listOf(
                form.fields[6].copy(state = FormState.NeedsLook, blurry = true, value = "", sourceLabel = ""),
                form.fields[5].copy(page = 2, notInPhoto = true, printedLabel = "Bemerkungen", translatedLabel = "Notes"),
            ),
        )
        val away = form.copy(
            serverState = FormServerState.Away,
            fields = form.fields.take(3).map { it.copy(translatedLabel = "", value = "", sourceLabel = "", state = FormState.Unknown) },
        )
        val noModel = form.copy(
            serverState = FormServerState.NoModel,
            fields = form.fields.take(3).map { it.copy(translatedLabel = "", value = "", sourceLabel = "", state = FormState.Unknown) },
        )
        val tempForm = form.copy(temporary = true)
        val translating = inventedFiftyFivePreview().copy(
            translationProgress = FormTranslationProgress(doneBatches = 2, totalBatches = 3, doneFields = 36, totalFields = 55, keptFields = 36, totalTranslatable = 55),
            translationSource = TranslationSource.Server,
        )
        val flaggedServerOk = inventedFlaggedPreview()
        val updating = flaggedServerOk.copy(
            translationProgress = FormTranslationProgress(doneBatches = 0, totalBatches = 1, doneFields = 52, totalFields = 55, updating = true, keptFields = 52, totalTranslatable = 55),
        )
        val truncated = inventedFiftyFivePreview().copy(
            serverState = FormServerState.Truncated,
            translationSource = TranslationSource.Server,
            translations = mapOf(
                "english" to mapOf(
                    "p1-c1-f03" to CachedTranslation(label = "New address", source = TranslationSource.Server, status = TranslationStatus.Ready),
                    "p1-c2-f04" to CachedTranslation(label = "Previous address", source = TranslationSource.Server, status = TranslationStatus.Ready),
                ),
            ),
        )
        val onDevice = inventedFiftyFivePreview().copy(
            translationSource = TranslationSource.OnDevice,
            onDeviceHint = true,
            packPrompt = FormLanguagePackPrompt("German", "de", "en"),
        )
        val written = form.copy(
            fields = listOf(form.fields[5].copy(state = FormState.AlreadyWritten, handwrittenValue = "Gitarre", handwrittenTranslation = "Guitar")),
        )
        val twoChild = form.copy(
            fields = listOf(
                form.fields[0].copy(
                    state = FormState.Unknown,
                    value = "",
                    sourceLabel = "",
                    chooserQuestion = FormSay.WHICH_CHILD,
                    choices = listOf(
                        FormCandidate("Mila Hartwig", "Mila Hartwig", "From People: Mila, your daughter"),
                        FormCandidate("Theo Hartwig", "Theo Hartwig", "From People: Theo, your son"),
                    ),
                ),
            ),
        )

        page.setContent {
            val d = LocalDensity.current
            val cfg = Configuration(LocalConfiguration.current).apply {
                fontScale = scale
                screenWidthDp = if (state.value == "landscape") 720 else 390
            }
            CompositionLocalProvider(LocalConfiguration provides cfg, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    key(state.value) {
                        Box(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState())) {
                            when (state.value) {
                                "menu" -> AddSheet({}, true, true, {}, {}, {}, {}, emptyList(), {}, onForm = {})
                                "capture" -> FormCaptureSheet(false, {}, {}, {}, {})
                                "review" -> FormReviewBody(form, tempDir.path, FormRules.counts(form.fields), emptyList(), emptyList(), true, false, false, "f1")
                                "review2" -> FormReviewBody(form, tempDir.path, FormRules.counts(form.fields), emptyList(), emptyList(), true, false, false, "f7")
                                "locked" -> FormReviewBody(lockedOnly, tempDir.path, FormRules.counts(lockedOnly.fields), emptyList(), emptyList(), true, false, false, null)
                                "detail" -> FormFieldDetailSheet(form, form.fields[0], tempDir.path, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                                "edit" -> FormEditSheet(form, form.fields[3], false, {}) { _, _ -> }
                                "teach" -> FormTeachSheet(form, form.fields[5].copy(value = "Violin"), onNotNow = {}, onKeep = {})
                                "blurry" -> FormReviewBody(missing, tempDir.path, FormRules.counts(missing.fields), listOf(2), emptyList(), true, false, false, null)
                                "away" -> FormReviewBody(away, tempDir.path, FormRules.counts(away.fields), emptyList(), emptyList(), false, false, false, null)
                                "nomodel" -> FormReviewBody(noModel, tempDir.path, FormRules.counts(noModel.fields), emptyList(), emptyList(), false, false, false, null)
                                "translating" -> FormReviewBody(translating, tempDir.path, FormRules.counts(translating.fields), emptyList(), emptyList(), true, false, false, null)
                                "flagged" -> FormReviewBody(flaggedServerOk, tempDir.path, FormRules.counts(flaggedServerOk.fields), emptyList(), emptyList(), true, false, false, null)
                                "updating" -> FormReviewBody(updating, tempDir.path, FormRules.counts(updating.fields), emptyList(), emptyList(), true, false, false, null)
                                "truncated" -> FormReviewBody(truncated, tempDir.path, FormRules.counts(truncated.fields), emptyList(), emptyList(), true, false, false, null)
                                "ondevice" -> FormReviewBody(onDevice, tempDir.path, FormRules.counts(onDevice.fields), emptyList(), emptyList(), true, false, false, null)
                                "temp" -> FormReviewBody(tempForm, tempDir.path, FormRules.counts(tempForm.fields), emptyList(), emptyList(), true, true, false, "f1")
                                "written" -> FormReviewBody(written, tempDir.path, FormRules.counts(written.fields), emptyList(), emptyList(), true, false, false, null)
                                "chooser" -> FormReviewBody(twoChild, tempDir.path, FormRules.counts(twoChild.fields), emptyList(), emptyList(), true, false, false, null)
                                "landscape" -> FormReviewBody(form, tempDir.path, FormRules.counts(form.fields), emptyList(), emptyList(), true, false, splitLayout = true, selectedFieldId = "f4")
                            }
                        }
                    }
                }
            }
        }

        val steps = if (scale <= 1.3f) {
            listOf(
                "menu" to FormSay.MENU_ROW,
                "capture" to FormSay.CAPTURE_PDF,
                "review" to "Child's name",
                "review2" to "Unterschrift",
                "locked" to "ID document number",
                "detail" to "Write this",
                "edit" to FormSay.EDIT_ANSWER,
                "teach" to FormSay.TEACH_TITLE,
                "blurry" to "Page 2 of 2 is not added yet.",
                "away" to "Your server is not answering.",
                "nomodel" to FormSay.CHOOSE_A_MODEL,
                "translating" to "Translating labels",
                "flagged" to FormSay.TRANSLATE_AGAIN,
                "updating" to FormSay.UPDATING_TRANSLATIONS,
                "truncated" to FormSay.TRUNCATED_TITLE,
                "ondevice" to FormSay.PACK_PROMPT_TITLE,
                "temp" to FormSay.TEMPORARY_NOTICE,
                "written" to "Gitarre (Guitar)",
                "chooser" to FormSay.WHICH_CHILD,
                "landscape" to "Music school enrolment",
            )
        } else {
            listOf(
                "review" to "Child's name",
                "detail" to "Write this",
                "locked" to "ID document number",
                "away" to "Your server is not answering.",
                "translating" to "Translating labels",
                "flagged" to FormSay.TRANSLATE_AGAIN,
                "truncated" to FormSay.TRUNCATED_TITLE,
                "ondevice" to FormSay.PACK_PROMPT_TITLE,
            )
        }
        steps.forEach { (s, marker) ->
            page.runOnIdle { state.value = s }
            waits(marker)
            if (s == "review2") {
                page.onNodeWithContentDescription("Unterschrift", substring = true).performScrollTo()
            }
            shot("form-$s-$tag")
        }
    }

    private fun inventedFiftyFivePreview(): FormNote = FormNote(
        title = "Residence registration",
        subtitle = "Bürgeramt Auenfeld",
        sourceKind = FormSay.SOURCE_PDF,
        totalPages = 1,
        pages = listOf(FormPage(1, language = "German", fromPicture = false)),
        setLanguage = "English",
        extractionDone = true,
        fields = listOf(
            FormField("p1-c1-f03", 1, 1, "Neue Wohnung", "New address", "German", kind = FormKind.Address, state = FormState.Ready, value = "Birkenweg 22, 21073 Auenfeld", sourceKind = FormSourceKind.AboutMe, sourceLabel = "From About me: Home address", column = 1, translationSource = TranslationSource.Server),
            FormField("p1-c2-f04", 1, 2, "Bisherige Wohnung", "Previous address", "German", kind = FormKind.Address, state = FormState.Unknown, column = 2, translationSource = TranslationSource.Server),
            FormField("p1-c1-f05", 1, 3, "Einzugsdatum", "", "German", kind = FormKind.Text, state = FormState.Unknown, column = 1),
            FormRules.enforcePrivacy(FormField("p1-c1-f29", 1, 4, "Ausweisnummer", "", "German", kind = FormKind.Locked, state = FormState.Locked, column = 1)),
        ),
    )

    private fun inventedFlaggedPreview(): FormNote = FormNote(
        title = "Residence registration",
        subtitle = "Bürgeramt Auenfeld",
        sourceKind = FormSay.SOURCE_PDF,
        totalPages = 1,
        pages = listOf(FormPage(1, language = "German", fromPicture = false)),
        setLanguage = "English",
        extractionDone = true,
        translationSource = TranslationSource.Mixed,
        fields = listOf(
            FormField("p1-c2-f02", 1, 1, "Amtl. Vermerke", "", "German", kind = FormKind.Text, state = FormState.Unknown, column = 2, translationSource = TranslationSource.Server, translationFlag = TranslationFlag.NotTranslated, translationReason = TranslationReason.SameAsSource),
            FormField("p1-c1-f22", 1, 2, "E-Mail (optional)", "", "German", kind = FormKind.Email, state = FormState.Ready, value = "jonas@example.test", sourceKind = FormSourceKind.AboutMe, sourceLabel = "From About me: Email", column = 1, translationSource = TranslationSource.OnDevice),
            FormField("p1-c2-f14", 1, 3, "Familienstand", "Marital status", "German", options = listOf("ledig", "verheiratet", "geschieden"), translatedOptions = listOf("single", "married"), kind = FormKind.Choice, state = FormState.Unknown, column = 2, translationSource = TranslationSource.Server, translationFlag = TranslationFlag.CheckTranslation, translationReason = TranslationReason.OptionCountMismatch, matchedOptions = 2, expectedOptions = 3),
        ),
    )

    @Test
    fun translationStatesShowHonestErrorsAndFlaggedRetryWithoutOverflow() {
        val screen = mutableStateOf("flagged")
        val flagged = inventedFlaggedPreview()
        val truncated = inventedFiftyFivePreview().copy(serverState = FormServerState.Truncated, translationSource = TranslationSource.Server)
        val scale = 2f
        val pxPerDp = ctx.resources.displayMetrics.density
        page.setContent {
            val d = LocalDensity.current
            val cfg = Configuration(LocalConfiguration.current).apply {
                fontScale = scale
                screenWidthDp = 360
                screenHeightDp = 640
            }
            CompositionLocalProvider(LocalConfiguration provides cfg, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme("dark") {
                    key(screen.value) {
                        Box(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState())) {
                            when (screen.value) {
                                "flagged" -> FormReviewBody(flagged, tempDir.path, FormRules.counts(flagged.fields), emptyList(), emptyList(), true, false, false, null)
                                "truncated" -> FormReviewBody(truncated, tempDir.path, FormRules.counts(truncated.fields), emptyList(), emptyList(), true, false, false, null)
                            }
                        }
                    }
                }
            }
        }
        waits(FormSay.TRANSLATE_AGAIN)
        val rootBounds = page.onRoot().fetchSemanticsNode().boundsInRoot
        val retryBtn = page.onAllNodesWithText(FormSay.RETRY)[0].fetchSemanticsNode().boundsInRoot
        assertTrue("Retry target >= 48dp", retryBtn.height >= 48f * pxPerDp - 1f)
        assertTrue("No sideways overflow on Retry", retryBtn.right <= rootBounds.right + 1f)
        page.onNodeWithContentDescription(FormSay.PILL_NOT_TRANSLATED, substring = true).assertExists()
        page.onNodeWithContentDescription(FormSay.PILL_CHECK_TRANSLATION, substring = true).performScrollTo().assertExists()
        page.onNodeWithContentDescription("2 of 3 options matched", substring = true).performScrollTo().assertExists()
        assertTrue(page.onAllNodesWithText(FormSay.TRY_AGAIN).fetchSemanticsNodes().isEmpty())

        page.runOnIdle { screen.value = "truncated" }
        waits(FormSay.TRUNCATED_TITLE)
        page.onNodeWithText(FormSay.TRANSLATE_AGAIN).assertExists()
        assertTrue(page.onAllNodesWithText(FormSay.TRY_AGAIN).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun detailSheetWrapsWholeWordsAtLargestTextInLightAndDark() {
        val base = inventedNineFieldForm()
        val field = base.fields[0].copy(
            state = FormState.AlreadyWritten,
            handwrittenValue = "Mila Hartwig",
            printedLanguage = "Portuguese",
        )
        val form = base.copy(fields = listOf(field) + base.fields.drop(1))
        val theme = mutableStateOf("light")
        val scale = 2f
        val pxPerDp = ctx.resources.displayMetrics.density
        page.setContent {
            val d = LocalDensity.current
            val cfg = Configuration(LocalConfiguration.current).apply {
                fontScale = scale
                screenWidthDp = 360
                screenHeightDp = 640
            }
            CompositionLocalProvider(LocalConfiguration provides cfg, LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme.value) {
                    key(theme.value) {
                        FormFieldDetailSheet(form, field, tempDir.path, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                    }
                }
            }
        }
        fun assertWholeWords(label: String, t: String) {
            val node = page.onNodeWithText(label).performScrollTo().fetchSemanticsNode()
            val layouts = mutableListOf<TextLayoutResult>()
            val got = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true
            assertTrue("$t: $label exposes text layout", got && layouts.isNotEmpty())
            val layout = layouts.first()
            assertFalse("$t: $label must not overflow", layout.didOverflowWidth)
            assertFalse("$t: $label must not ellipsize", (0 until layout.lineCount).any { layout.isLineEllipsized(it) })
            for (line in 0 until layout.lineCount - 1) {
                val end = layout.getLineEnd(line, visibleEnd = true)
                if (end > 0 && end < label.length) {
                    assertTrue("$t: $label broke mid-word at $end", label[end - 1].isWhitespace() || label[end].isWhitespace())
                }
            }
        }
        listOf("light", "dark").forEach { t ->
            page.runOnIdle { theme.value = t }
            waits(FormState.AlreadyWritten.label)
            assertWholeWords(FormState.AlreadyWritten.label, t)
            assertWholeWords("Portuguese", t)
            assertWholeWords(FormSay.SHOW_ORIGINAL, t)
            val stateBounds = page.onNodeWithText(FormState.AlreadyWritten.label).fetchSemanticsNode().boundsInRoot
            val langBounds = page.onNodeWithText("Portuguese").fetchSemanticsNode().boundsInRoot
            val chipBounds = page.onNodeWithText(FormSay.SHOW_ORIGINAL).fetchSemanticsNode().boundsInRoot
            assertTrue("$t: state and language do not overlap", langBounds.top >= stateBounds.bottom - 1f || langBounds.left >= stateBounds.right - 1f)
            assertTrue("$t: Show original target >= 48dp", chipBounds.height >= 48f * pxPerDp - 1f)
        }
    }

    @Test fun shotsLightNormal() = tour("light", 1f, "light-normal")
    @Test fun shotsDarkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun shotsLightLargest() = tour("light", 2f, "light-largest")
    @Test fun shotsDarkLargest() = tour("dark", 2f, "dark-largest")
}
