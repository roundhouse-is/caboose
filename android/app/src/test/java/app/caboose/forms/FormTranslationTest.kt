package app.caboose.forms

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.HomeProgram
import app.caboose.net.Json
import app.caboose.net.Price
import app.caboose.net.RhModel
import app.caboose.scan.PageLines
import app.caboose.scan.Piece
import app.caboose.scan.ScanWords
import app.caboose.scan.Spot
import app.caboose.ui.FormDesk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Unit tests driven by the shared form-translation.json vector file (#468-#472). Invented data only. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class FormTranslationTest {
    private val vectors: JsonObject =
        Json.parseToJsonElement(javaClass.getResource("/form-translation.json")!!.readText()).jsonObject

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    private fun vectorFields(): List<FormField> {
        val form = vectors.getValue("form55").jsonObject
        val lang = form.getValue("language").jsonPrimitive.content
        return form.getValue("fields").jsonArray.mapIndexed { idx, el ->
            val o = el.jsonObject
            val label = o.getValue("label").jsonPrimitive.content
            val opts = o.getValue("options").jsonArray.map { it.jsonPrimitive.content }
            val kindStr = o.getValue("kind").jsonPrimitive.content
            val kind = when (kindStr) {
                "locked" -> FormKind.Locked
                "signature" -> FormKind.Signature
                "name" -> FormKind.Name
                "child_name" -> FormKind.ChildName
                "birth_date" -> FormKind.BirthDate
                "address" -> FormKind.Address
                "phone" -> FormKind.Phone
                "email" -> FormKind.Email
                "choice" -> FormKind.Choice
                else -> FormKind.Text
            }
            FormRules.enforcePrivacy(
                FormField(
                    id = o.getValue("id").jsonPrimitive.content,
                    page = o.getValue("page").jsonPrimitive.int,
                    number = idx + 1,
                    printedLabel = label,
                    printedLanguage = lang,
                    options = opts,
                    kind = kind,
                    column = o.getValue("column").jsonPrimitive.int,
                    section = o.getValue("section").jsonPrimitive.content,
                ),
            )
        }
    }

    @Test
    fun sharedVectorHas55FieldsAndImageResizeFixesSampleOneCap() {
        val fields = vectorFields()
        assertEquals(55, fields.size)
        vectors.getValue("imageResize").jsonArray.forEach { el ->
            val c = el.jsonObject
            val w = c.getValue("width").jsonPrimitive.int
            val h = c.getValue("height").jsonPrimitive.int
            val maxEdge = c.getValue("maxEdge").jsonPrimitive.int
            assertEquals(c.getValue("expectSample").jsonPrimitive.int, FormImageMath.sampleSize(w, h, maxEdge))
            val (tw, th) = FormImageMath.scaledSize(w, h, maxEdge)
            assertEquals(c.getValue("expectWidth").jsonPrimitive.int, tw)
            assertEquals(c.getValue("expectHeight").jsonPrimitive.int, th)
            assertTrue("long edge <= maxEdge", maxOf(tw, th) <= maxEdge)
        }
    }

    @Test
    fun columnAwareOcrSplitsTwoColumnsWithoutRegressingBills() {
        val section = vectors.getValue("columnOcr").jsonObject
        val gap = section.getValue("gapThreshold").jsonPrimitive.float
        fun pieces(key: String) = section.getValue(key).jsonArray.map { el ->
            val o = el.jsonObject
            Piece(
                o.getValue("text").jsonPrimitive.content,
                Spot(
                    o.getValue("left").jsonPrimitive.float,
                    o.getValue("top").jsonPrimitive.float,
                    o.getValue("right").jsonPrimitive.float,
                    o.getValue("bottom").jsonPrimitive.float,
                ),
            )
        }

        val formLines = PageLines.ofColumns(pieces("formPieces"), gap)
        val expected = section.getValue("expectFormLines").jsonArray.map { it.jsonObject }
        assertEquals(expected.size, formLines.size)
        expected.forEachIndexed { idx, exp ->
            assertEquals(exp.getValue("text").jsonPrimitive.content, formLines[idx].text)
            assertEquals(exp.getValue("column").jsonPrimitive.int, formLines[idx].column)
            assertEquals(exp.getValue("row").jsonPrimitive.int, formLines[idx].row)
        }

        // Bills path MUST stay untouched and keep joining right-edge amounts.
        val billLines = PageLines.of(pieces("billRegressionPieces")).map { it.text }
        val expectBill = section.getValue("expectBillJoined").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(expectBill, billLines)
    }

    @Test
    fun embeddedPdfSkipsImageWhilePhotoAndPoorPageAttachImage() {
        val cleanPdfPage = FormPage(
            number = 1,
            fromPicture = false,
            poor = false,
            lines = listOf(FormLine("Neue Wohnung", Spot(0.1f, 0.1f, 0.4f, 0.13f), column = 1, row = 1)),
        )
        val scannedPage = FormPage(number = 1, fromPicture = true, poor = false)
        val poorPdfPage = FormPage(number = 2, fromPicture = false, poor = true)
        assertFalse(FormRun.shouldAttachPageImage(cleanPdfPage, hasVision = true))
        assertTrue(FormRun.shouldAttachPageImage(scannedPage, hasVision = true))
        assertTrue(FormRun.shouldAttachPageImage(poorPdfPage, hasVision = true))
        assertFalse(FormRun.shouldAttachPageImage(scannedPage, hasVision = false))
    }

    @Test
    fun truncationAndBrokenJsonClassifySeparatelyFromAway() {
        vectors.getValue("errorClassification").jsonArray.forEach { el ->
            val c = el.jsonObject
            val id = c.getValue("id").jsonPrimitive.content
            val finish = c.getValue("finish").jsonPrimitive.content
            val raw = c.getValue("raw").jsonPrimitive.content
            val parsed = FormRead.parseExtraction(raw, finish, mapOf(1 to "Neue Wohnung"))
            assertNull(id, parsed.parsed)
            assertEquals(id, c.getValue("expect").jsonPrimitive.content, parsed.error.name)
            val batch = FormTranslate.parseBatchReply(raw, finish, setOf("p1-c1-f01"))
            assertEquals("$id batch", c.getValue("expect").jsonPrimitive.content, batch.error.name)
            if (parsed.error == FormCallError.Truncated || parsed.error == FormCallError.BrokenJson) {
                assertEquals(FormSay.TRUNCATED_TITLE, c.getValue("expectTitle").jsonPrimitive.content)
                assertEquals(FormSay.TRANSLATE_AGAIN, c.getValue("expectAction").jsonPrimitive.content)
            } else {
                assertTrue(FormSay.serverAway("German").startsWith(c.getValue("expectTitle").jsonPrimitive.content))
                assertEquals(FormSay.TRY_AGAIN, c.getValue("expectAction").jsonPrimitive.content)
            }
        }
        assertEquals(FormCallError.Away, FormTranslate.parseBatchReply("   \n", "stop", setOf("p1-c1-f01")).error)
    }

    @Test
    fun duplicateLabelsSurviveStableIdsAndRetryMerge() {
        val dup = vectors.getValue("duplicateKeys").jsonObject
        val existingFields = dup.getValue("existing").jsonArray.mapIndexed { idx, el ->
            val o = el.jsonObject
            FormField(
                id = o.getValue("id").jsonPrimitive.content,
                page = o.getValue("page").jsonPrimitive.int,
                number = idx + 1,
                printedLabel = o.getValue("label").jsonPrimitive.content,
                translatedLabel = o.getValue("translated").jsonPrimitive.content,
                value = o.getValue("value").jsonPrimitive.content,
                typedNow = o.getValue("typedNow").jsonPrimitive.boolean,
                state = FormState.Ready,
                column = o.getValue("column").jsonPrimitive.int,
            )
        }
        val incomingFields = dup.getValue("incoming").jsonArray.mapIndexed { idx, el ->
            val o = el.jsonObject
            FormField(
                id = o.getValue("id").jsonPrimitive.content,
                page = o.getValue("page").jsonPrimitive.int,
                number = idx + 1,
                printedLabel = o.getValue("label").jsonPrimitive.content,
                translatedLabel = o.getValue("translated").jsonPrimitive.content,
                column = o.getValue("column").jsonPrimitive.int,
            )
        }
        val merged = FormRules.mergeRetry(
            existing = FormNote(title = "Wohnungsanmeldung", fields = existingFields),
            fresh = FormNote(title = "Wohnungsanmeldung", fields = incomingFields, serverState = FormServerState.Ok),
        )
        assertEquals(dup.getValue("expectCount").jsonPrimitive.int, merged.fields.size)
        val expectVals = dup.getValue("expectValues").jsonObject
        expectVals.forEach { (id, expected) ->
            assertEquals(id, expected.jsonPrimitive.content, merged.fields.first { it.id == id }.value)
        }
    }

    @Test
    fun validationHandlesAllowlistScriptMismatchAndOptionParity() {
        vectors.getValue("validationCases").jsonArray.forEach { el ->
            val c = el.jsonObject
            val id = c.getValue("id").jsonPrimitive.content
            val opts = c.getValue("options").jsonArray.map { it.jsonPrimitive.content }
            val rawOpts = c.getValue("rawOptions").jsonArray.map { it.jsonPrimitive.content }
            val detected = (c["detectedLang"] as? JsonPrimitive)?.contentOrNull
            val field = FormField(
                id = id,
                page = 1,
                number = 1,
                printedLabel = c.getValue("printed").jsonPrimitive.content,
                printedLanguage = c.getValue("sourceLang").jsonPrimitive.content,
                options = opts,
            )
            val got = FormTranslate.validate(
                field = field,
                rawLabel = c.getValue("rawLabel").jsonPrimitive.content,
                rawOptions = rawOpts,
                targetLanguage = c.getValue("targetLang").jsonPrimitive.content,
                source = TranslationSource.Server,
                detectedLanguage = detected,
            )
            assertEquals("$id status", c.getValue("expectStatus").jsonPrimitive.content, got.status.name)
            assertEquals("$id flag", c.getValue("expectFlag").jsonPrimitive.content, got.flag.name)
            assertEquals("$id reason", c.getValue("expectReason").jsonPrimitive.content, got.reason.name)
            c["expectMatchedOptions"]?.jsonPrimitive?.int?.let { assertEquals("$id matchedOptions", it, got.matchedOptions) }
            c["expectExpectedOptions"]?.jsonPrimitive?.int?.let { assertEquals("$id expectedOptions", it, got.expectedOptions) }
        }
    }

    @Test
    fun glossaryKeepsAbbreviatedAndFullTermsIdentical() {
        val g = vectors.getValue("glossaryConsistency").jsonObject
        val entries = g.getValue("glossary").jsonArray.map {
            val o = it.jsonObject
            GlossaryEntry(o.getValue("source").jsonPrimitive.content, o.getValue("target").jsonPrimitive.content)
        }
        val fields = g.getValue("pairs").jsonArray.mapIndexed { idx, el ->
            val o = el.jsonObject
            FormField(o.getValue("id").jsonPrimitive.content, 1, idx + 1, o.getValue("printed").jsonPrimitive.content)
        }
        val raw = g.getValue("pairs").jsonArray.associate { el ->
            val o = el.jsonObject
            o.getValue("id").jsonPrimitive.content to FormTranslate.RawTranslation(o.getValue("rawLabel").jsonPrimitive.content)
        }
        val aligned = FormTranslate.enforceGlossaryConsistency(entries, raw, fields.associateBy { it.id })
        g.getValue("pairs").jsonArray.forEach { el ->
            val o = el.jsonObject
            val id = o.getValue("id").jsonPrimitive.content
            assertEquals(o.getValue("expectLabel").jsonPrimitive.content, aligned.getValue(id).label)
        }
    }

    @Test
    fun retryPayloadContainsOnlyMissingIdsZeroImagesAndZeroLockedOrSignatures() {
        val form55 = vectors.getValue("form55").jsonObject
        val fields = vectorFields()
        val missingIds = form55.getValue("retryMissingIds").jsonArray.map { it.jsonPrimitive.content }.toSet()
        val maxBytes = form55.getValue("maxRetryBytes").jsonPrimitive.int
        val lockedIds = fields.filter { it.state == FormState.Locked || it.state == FormState.SignByHand }.map { it.id }.toSet()

        // Ensure locked/signature fields include Ausweisnummer, IBAN, Steuer-ID, and Unterschrift.
        assertTrue(lockedIds.containsAll(listOf("p1-c1-f29", "p1-c1-f33", "p1-c2-f34", "p1-c1-f55")))

        // Add secret/answer fields to confirm they never appear in translation payload.
        val withAnswers = fields.map { f -> if (f.state == FormState.Locked || f.state == FormState.SignByHand) f else f.copy(value = "SECRET_ANSWER_${f.id}") }
        val toRetry = FormTranslate.translatableFields(withAnswers, "English", onlyIds = missingIds + lockedIds)
        assertEquals(missingIds, toRetry.map { it.id }.toSet())

        val payload = FormTranslate.buildBatchPayload(
            formTitle = form55.getValue("title").jsonPrimitive.content,
            sourceLanguage = "German",
            targetLanguage = "English",
            glossary = FormTranslate.buildGlossary(withAnswers),
            allFields = withAnswers,
            batch = toRetry,
        )
        assertTrue("retry payload bytes=${payload.toByteArray().size} < $maxBytes", payload.toByteArray().size < maxBytes)
        assertFalse("no image_url", "image_url" in payload)
        assertFalse("no base64", "data:image" in payload)
        assertFalse("no saved answer", "SECRET_ANSWER_" in payload)
        lockedIds.forEach { id -> assertFalse("locked/sig id $id must not leak", id in payload) }
        assertFalse("Ausweisnummer must not leak", "Ausweisnummer" in payload)
        assertFalse("Unterschrift must not leak", "Unterschrift" in payload)
        assertTrue("anti-overthinking line present", FormRead.ANTI_THINKING_LINE in FormTranslate.SYSTEM)
        assertTrue("anti-overthinking line in extract prompt", FormRead.ANTI_THINKING_LINE in FormRead.EXTRACT_ASK)
    }

    @Test
    fun parallelismDefaultsFollowSharedVector() {
        vectors.getValue("parallelismDefaults").jsonArray.forEach { el ->
            val c = el.jsonObject
            val id = c.getValue("id").jsonPrimitive.content
            val prog = (c["program"] as? JsonPrimitive)?.contentOrNull?.let { name ->
                HomeProgram.entries.first { it.label == name }
            }
            val perServer = c.getValue("perServer").jsonObject.mapValues { it.value.jsonPrimitive.int }
            val perModel = c.getValue("perModel").jsonObject.mapValues { it.value.jsonPrimitive.int }
            assertEquals(id, c.getValue("expect").jsonPrimitive.int, FormParallelism.resolve("s1", "tight-model", prog, perServer, perModel))
        }
    }

    @Test
    fun modelRolesResolveOverridesProviderDefaultsCostHintsAndChatFallback() {
        val list = SavedList(
            models = listOf(
                RhModel("chat-main", "text", "Chat Main", alias = false, ctx = 128_000, vision = false, price = Price(3.0, 12.0)),
                RhModel("vision-box", "text", "Vision Box", alias = false, ctx = 64_000, vision = true, price = Price(2.0, 8.0)),
                RhModel("cheap-text", "text", "Cheap Text", alias = false, ctx = 64_000, vision = false, reasoning = false, price = Price(0.2, 0.5)),
                RhModel("custom-alias", "text", "Custom Alias", alias = true, ctx = 64_000, vision = false),
            ),
            state = ListState.Full,
            roundhouse = false,
        )
        assertEquals("chat-main", FormModelRoles.resolveFrom(FormModelRole.ExtractVision, "chat-main", list, needVision = false).modelId)
        assertEquals("vision-box", FormModelRoles.resolveFrom(FormModelRole.ExtractVision, "chat-main", list, needVision = true).modelId)
        assertEquals("cheap-text", FormModelRoles.resolveFrom(FormModelRole.TranslateText, "chat-main", list).modelId)
        assertEquals(
            "custom-alias",
            FormModelRoles.resolveFrom(
                FormModelRole.TranslateText,
                "chat-main",
                list,
                overrides = mapOf(FormModelRole.TranslateText.key to "custom-alias"),
            ).modelId,
        )
        // Non-alias model named "fast" must never be picked as a provider default.
        val nonRh = SavedList(
            models = listOf(
                RhModel("chat-main", "text", "Chat Main", alias = false, ctx = 64_000),
                RhModel("fast", "text", "Not An Alias", alias = false, ctx = 64_000),
            ),
            state = ListState.Full,
            roundhouse = false,
        )
        assertEquals("chat-main", FormModelRoles.resolveFrom(FormModelRole.TranslateText, "chat-main", nonRh).modelId)
    }

    @Test
    fun batchesChunk55FieldsIntoThreeAndRetrySkipsExtractionWithFakeOnDevice() = runTest {
        val fields = vectorFields()
        val translatable = FormTranslate.translatableFields(fields, "English")
        // 55 - 3 locked - 1 signature = 51 translatable -> 3 batches of 15-20!
        assertEquals(51, translatable.size)
        val batches = FormTranslate.buildBatches(translatable)
        assertEquals(3, batches.size)
        assertTrue(batches.all { it.size in 15..20 })

        // Cached extraction + retry sends zero extraction calls and only missing IDs.
        val db = AppDb.get(ctx)
        val dir = File(ctx.cacheDir, "form-trans-test").apply { deleteRecursively(); mkdirs() }
        val extractCalls = AtomicInteger(0)
        val translateIdsSeen = mutableListOf<String>()
        val cache = fields.filter { it.id !in setOf("p1-c2-f02", "p1-c2-f28") && it.state != FormState.Locked && it.state != FormState.SignByHand }
            .associate { it.id to CachedTranslation(label = "Translated ${it.id}", source = TranslationSource.Server, status = TranslationStatus.Ready) }
        val cachedNote = FormNote(
            title = "Wohnungsanmeldung",
            pages = listOf(FormPage(1, language = "German", fromPicture = false, lines = listOf(FormLine("Amtl. Vermerke", Spot(0.5f, 0.1f, 0.8f, 0.13f), 2, 1)))),
            fields = fields,
            setLanguage = "English",
            extractionDone = true,
            translations = mapOf("english" to cache),
            translationSource = TranslationSource.Server,
        )
        val fakeOffline = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = false
            override fun supportsLanguage(languageName: String): String? = null
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Unavailable
            override suspend fun download(sourceCode: String, targetCode: String) = false
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) =
                error("must not call ML Kit when unavailable")
        }
        val retried = FormRun.retry(
            ctx = ctx,
            existing = cachedNote,
            s = Settings(servers = listOf(ModelServer("s1", "http://127.0.0.1:9", "Test")), formsOnDevice = true),
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeOffline,
            languageDetector = { "en" },
            askExtract = { _, _, _ -> extractCalls.incrementAndGet(); "" to "stop" },
            askTranslate = { _, msgs, _ ->
                val userJson = Json.parseToJsonElement(msgs[1].jsonObject.getValue("content").jsonPrimitive.content).jsonObject
                userJson.getValue("items").jsonArray.forEach { translateIdsSeen += it.jsonObject.getValue("id").jsonPrimitive.content }
                val reply = buildJsonObject {
                    put("glossary", buildJsonArray {
                        add(buildJsonObject { put("source", "Amtl. Vermerke"); put("target", "Official notes") })
                        add(buildJsonObject { put("source", "Amtliche Vermerke"); put("target", "Official notes") })
                    })
                    put("translations", buildJsonArray {
                        add(buildJsonObject { put("id", "p1-c2-f02"); put("label", "Official notes"); put("options", buildJsonArray {}) })
                        add(buildJsonObject { put("id", "p1-c2-f28"); put("label", "Official remarks"); put("options", buildJsonArray {}) })
                    })
                }.toString()
                reply to "stop"
            },
        )
        assertEquals(0, extractCalls.get())
        assertEquals(setOf("p1-c2-f02", "p1-c2-f28"), translateIdsSeen.toSet())
        assertEquals("Official notes", retried.fields.first { it.id == "p1-c2-f02" }.translatedLabel)
        assertEquals("Official notes", retried.fields.first { it.id == "p1-c2-f28" }.translatedLabel)

        // Language switch with cache hits zero extraction and zero network calls.
        val switched = FormRun.switchLanguage(
            ctx = ctx,
            existing = retried.copy(translations = retried.translations + ("french" to retried.translations.getValue("english"))),
            targetLanguage = "French",
            s = Settings(formsOnDevice = false),
            db = db,
            temp = true,
            onDevice = fakeOffline,
            askTranslate = { _, _, _ -> error("must not hit server when language is cached") },
        )
        assertEquals("French", switched.setLanguage)
    }

    @Test
    fun onDeviceTranslatorTranslatesOfflineWithoutNetworkAndSkipsLockedAndSignature() = runTest {
        val fields = vectorFields()
        val seenIds = mutableListOf<String>()
        val fakeMlKit = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = true
            override fun supportsLanguage(languageName: String) = when (languageName.lowercase()) {
                "german" -> "de"
                "english" -> "en"
                else -> null
            }
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Ready
            override suspend fun download(sourceCode: String, targetCode: String) = true
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>): OnDeviceResult {
                fields.forEach { seenIds += it.id }
                return OnDeviceResult(
                    translated = fields.associate { f ->
                        f.id to FormTranslate.RawTranslation(
                            label = if (FormTranslate.isAllowlisted(f.printedLabel)) f.printedLabel else "EN ${f.printedLabel}",
                            options = f.options.map { "EN $it" },
                        )
                    },
                    failedIds = emptySet(),
                )
            }
        }
        val db = AppDb.get(ctx)
        val dir = File(ctx.cacheDir, "form-ondevice-test").apply { deleteRecursively(); mkdirs() }
        val base = FormNote(
            title = "Wohnungsanmeldung",
            pages = listOf(FormPage(1, language = "German", fromPicture = false)),
            fields = fields,
            setLanguage = "English",
            extractionDone = true,
        )
        val result = FormRun.retry(
            ctx = ctx,
            existing = base,
            s = Settings(formsOnDevice = true),
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeMlKit,
            languageDetector = { "en" },
            askTranslate = { _, _, _ -> error("offline on-device path must make zero server calls") },
        )
        assertEquals(TranslationSource.OnDevice, result.translationSource)
        assertTrue(result.onDeviceHint)
        assertFalse("Ausweisnummer must never reach ML Kit", "p1-c1-f29" in seenIds)
        assertFalse("IBAN must never reach ML Kit", "p1-c1-f33" in seenIds)
        assertFalse("Steuer-ID must never reach ML Kit", "p1-c2-f34" in seenIds)
        assertFalse("Unterschrift must never reach ML Kit", "p1-c1-f55" in seenIds)
        assertEquals(51, seenIds.size)
    }

    @Test
    fun cancelDuringParallelBatchesKeepsFinishedBatchResults() = runTest {
        val fields = vectorFields()
        val firstBatchDone = CompletableDeferred<Unit>()
        val blockSecondBatch = CompletableDeferred<Unit>()
        val batchCount = AtomicInteger(0)
        var lastSnapshot: FormNote? = null

        val db = AppDb.get(ctx)
        val dir = File(ctx.cacheDir, "form-cancel-test").apply { deleteRecursively(); mkdirs() }
        val base = FormNote(
            title = "Wohnungsanmeldung",
            pages = listOf(FormPage(1, language = "German", fromPicture = false)),
            fields = fields,
            setLanguage = "English",
            extractionDone = true,
        )
        val fakeOffline = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = false
            override fun supportsLanguage(languageName: String): String? = null
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Unavailable
            override suspend fun download(sourceCode: String, targetCode: String) = false
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) = error("unused")
        }

        val job = async {
            FormRun.retry(
                ctx = ctx,
                existing = base,
                s = Settings(
                    servers = listOf(ModelServer("s1", "http://127.0.0.1:9", "Test")),
                    formsOnDevice = false,
                    formParallelism = mapOf("s1" to 2),
                ),
                db = db,
                dir = dir,
                temp = true,
                onDevice = fakeOffline,
                languageDetector = { "en" },
                onProgress = { snap ->
                    lastSnapshot = snap
                    if (snap.translationProgress?.doneBatches == 1) firstBatchDone.complete(Unit)
                },
                askTranslate = { _, msgs, _ ->
                    val n = batchCount.incrementAndGet()
                    val userJson = Json.parseToJsonElement(msgs[1].jsonObject.getValue("content").jsonPrimitive.content).jsonObject
                    val ids = userJson.getValue("items").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
                    if (n > 1) blockSecondBatch.await()
                    buildJsonObject {
                        put("glossary", buildJsonArray {})
                        put("translations", buildJsonArray {
                            ids.forEach { id ->
                                val f = fields.first { it.id == id }
                                add(
                                    buildJsonObject {
                                        put("id", id)
                                        put("label", "EN ${f.printedLabel}")
                                        put("options", buildJsonArray { f.options.forEach { add(JsonPrimitive("EN $it")) } })
                                    },
                                )
                            }
                        })
                    }.toString() to "stop"
                },
            )
        }
        firstBatchDone.await()
        job.cancel()
        runCatching { job.await() }

        val kept = lastSnapshot
        assertNotNull(kept)
        assertTrue(kept!!.translationProgress?.stopped == true)
        assertTrue("finished batch must stay kept", (kept.translationProgress?.keptFields ?: 0) >= 15)
        assertEquals(51, kept.translationProgress?.totalTranslatable)
    }

    @Test
    fun legacyStoredFormJsonStillDecodesAndAllNewWordsPassForbiddenGuard() {
        val legacyJson = """{"title":"Legacy form","totalPages":1,"fields":[{"id":"p1-f1","page":1,"number":1,"printedLabel":"Name des Kindes","translatedLabel":"Child's name","printedLanguage":"German"}]}"""
        val decoded = Json.decodeFromString(FormNote.serializer(), legacyJson)
        assertEquals("Legacy form", decoded.title)
        assertFalse(decoded.extractionDone)
        assertEquals(TranslationSource.None, decoded.translationSource)
        assertEquals(0, FormTranslate.flaggedCount(decoded))

        // Every new FormSay line and dynamic banner must pass forbidden-word guard.
        FormSay.ALL_LINES.forEach { line ->
            assertFalse("Forbidden word in '$line'", FormRules.offersForbiddenAction(line))
        }
        listOf(
            FormSay.serverTruncated(36, 55, "German"),
            FormSay.translatingProgress(2, 3),
            FormSay.translatingReadyDetail(36, 55),
            FormSay.updatingDetail(3),
            FormSay.stoppedBanner(36, 55),
            FormSay.missingLabelsTitle(3),
            FormSay.optionsMatched(2, 3),
            FormSay.packPromptBody("German"),
            FormSay.getLanguageButton("German"),
            FormSay.waitingTag("German"),
            FormSay.headerSource(TranslationSource.OnDevice),
        ).forEach { line ->
            assertFalse("Forbidden word in '$line'", FormRules.offersForbiddenAction(line))
        }
        // Verify no em/en dashes slipped into FormSay lines.
        FormSay.ALL_LINES.forEach { line ->
            assertFalse("em dash in '$line'", '\u2014' in line)
            assertFalse("en dash in '$line'", '\u2013' in line)
        }
        assertFalse("gateways wording should use servers", "gateway" in FormSay.PARALLELISM_DETAIL.lowercase())
        assertTrue("servers wording present", "servers" in FormSay.PARALLELISM_DETAIL.lowercase())
        assertNotEquals(ScanWords.TERMS_LABEL, FormSay.ON_DEVICE_TERMS_LABEL)
        assertEquals("German", FormSay.languageName("de"))
        assertEquals("German", FormSay.languageName("German"))
        assertEquals("Get German", FormSay.getLanguageButton("de"))
        assertEquals("German \u00B7 waiting", FormSay.waitingTag("de"))
        assertTrue(FormSay.packPromptBody("de").contains("the German language model"))
    }

    @Test
    fun truncatedExtractionSkipsTranslateAndOfflineOnDeviceClearsAwayBanner() = runTest {
        val db = AppDb.get(ctx)
        val dir = File(ctx.cacheDir, "form-trunc-away-test").apply { deleteRecursively(); mkdirs() }
        val page = FormPage(
            number = 1,
            language = "German",
            fromPicture = false,
            lines = listOf(FormLine("Neue Wohnung", Spot(0.1f, 0.1f, 0.5f, 0.14f), column = 1, row = 1)),
        )
        val existing = FormNote(
            title = "Paper form",
            pages = listOf(page),
            fields = listOf(FormField("p1-c1-f01", 1, 1, "Neue Wohnung", printedLanguage = "German")),
            setLanguage = "English",
            extractionDone = false,
        )
        val fakeUnavailable = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = false
            override fun supportsLanguage(languageName: String): String? = null
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Unavailable
            override suspend fun download(sourceCode: String, targetCode: String) = false
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) = error("unused")
        }
        val settings = Settings(servers = listOf(ModelServer("s1", "http://127.0.0.1:9", "Test")), language = "en", formsOnDevice = true)

        val truncTranslateCalls = AtomicInteger(0)
        val truncated = FormRun.retry(
            ctx = ctx,
            existing = existing,
            s = settings,
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeUnavailable,
            askExtract = { _, _, _ -> "{\"title\":\"Partial" to "length" },
            askTranslate = { _, _, _ -> truncTranslateCalls.incrementAndGet(); "{}" to "stop" },
        )
        assertEquals(FormServerState.Truncated, truncated.serverState)
        assertEquals(0, truncTranslateCalls.get())

        val awayTranslateCalls = AtomicInteger(0)
        val awayNoPack = FormRun.retry(
            ctx = ctx,
            existing = existing,
            s = settings,
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeUnavailable,
            askExtract = { _, _, _ -> "" to "stop" },
            askTranslate = { _, _, _ -> awayTranslateCalls.incrementAndGet(); "{}" to "stop" },
        )
        assertEquals(FormServerState.Away, awayNoPack.serverState)
        assertEquals(0, awayTranslateCalls.get())

        val fakeReady = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = true
            override fun supportsLanguage(languageName: String) = if (languageName.equals("German", true)) "de" else if (languageName.equals("English", true)) "en" else null
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Ready
            override suspend fun download(sourceCode: String, targetCode: String) = true
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) =
                OnDeviceResult(fields.associate { it.id to FormTranslate.RawTranslation("New address") }, emptySet())
        }
        val awayResolvedOffline = FormRun.retry(
            ctx = ctx,
            existing = existing,
            s = settings,
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeReady,
            languageDetector = { "en" },
            askExtract = { _, _, _ -> "" to "stop" },
            askTranslate = { _, _, _ -> error("must not call server translate when extract returned Away") },
        )
        assertEquals(FormServerState.Ok, awayResolvedOffline.serverState)
        assertEquals(TranslationSource.OnDevice, awayResolvedOffline.translationSource)
        assertEquals("New address", awayResolvedOffline.fields.first { it.id == "p1-c1-f01" }.translatedLabel)

        val fakePartial = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = true
            override fun supportsLanguage(languageName: String) = if (languageName.equals("German", true)) "de" else if (languageName.equals("English", true)) "en" else null
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Ready
            override suspend fun download(sourceCode: String, targetCode: String) = true
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) =
                OnDeviceResult(emptyMap(), fields.map { it.id }.toSet())
        }
        val partialTranslateCalls = AtomicInteger(0)
        val awayPartialOffline = FormRun.retry(
            ctx = ctx,
            existing = existing,
            s = settings,
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakePartial,
            askExtract = { _, _, _ -> "" to "stop" },
            askTranslate = { _, _, _ -> partialTranslateCalls.incrementAndGet(); "{}" to "stop" },
        )
        assertEquals(FormServerState.Away, awayPartialOffline.serverState)
        assertEquals(0, partialTranslateCalls.get())
    }

    @Test
    fun extractRouteUsesSeparateVisionRoleWhenChatModelIsTextOnly() {
        val server = ModelServer("s1", "http://127.0.0.1:9", "Test")
        val baseSettings = Settings(servers = listOf(server), jobs = mapOf(ModelJob.Chat to JobPick("s1", "chat-text")))
        val scanned = listOf(FormPage(1, fromPicture = true, poor = false))
        val cleanPdf = listOf(
            FormPage(1, fromPicture = false, poor = false, lines = listOf(FormLine("Neue Wohnung", Spot(0.1f, 0.1f, 0.4f, 0.14f), 1, 1))),
        )

        val capList = SavedList(
            models = listOf(
                RhModel("chat-text", "text", "Chat Text", alias = false, ctx = 64_000, vision = false),
                RhModel("vision-alt", "text", "Vision Alt", alias = false, ctx = 64_000, vision = true),
            ),
            state = ListState.Full,
            roundhouse = false,
        )
        val cleanRoute = FormRun.resolveExtractRoute(cleanPdf, baseSettings, mapOf("s1" to capList), askExtractPresent = false)!!
        assertEquals("chat-text", cleanRoute.resolved.modelId)
        assertFalse(cleanRoute.hasVision)
        assertTrue(cleanRoute.imagePages.isEmpty())

        val capRoute = FormRun.resolveExtractRoute(scanned, baseSettings, mapOf("s1" to capList), askExtractPresent = false)!!
        assertEquals("vision-alt", capRoute.resolved.modelId)
        assertTrue(capRoute.hasVision)
        assertEquals(1, capRoute.imagePages.size)

        val poolList = SavedList(
            models = listOf(
                RhModel("chat-text", "text", "Chat Text", alias = false, ctx = 64_000, vision = false),
                RhModel("vision", "text", "Vision Pool", alias = true, ctx = 64_000, vision = null, pool = true),
            ),
            state = ListState.Full,
            roundhouse = true,
        )
        val poolRoute = FormRun.resolveExtractRoute(scanned, baseSettings, mapOf("s1" to poolList), askExtractPresent = false)!!
        assertEquals("vision", poolRoute.resolved.modelId)
        assertTrue(poolRoute.hasVision)
        assertEquals(1, poolRoute.imagePages.size)

        val overrideList = SavedList(
            models = listOf(
                RhModel("chat-text", "text", "Chat Text", alias = false, ctx = 64_000, vision = false),
                RhModel("user-vl", "text", "User VL", alias = true, ctx = 64_000, vision = null),
            ),
            state = ListState.Full,
            roundhouse = false,
        )
        val overrideSettings = baseSettings.copy(formRoleOverrides = mapOf("s1" to mapOf(FormModelRole.ExtractVision.key to "user-vl")))
        val overrideRoute = FormRun.resolveExtractRoute(scanned, overrideSettings, mapOf("s1" to overrideList), askExtractPresent = false)!!
        assertEquals("user-vl", overrideRoute.resolved.modelId)
        assertTrue(overrideRoute.hasVision)
        assertEquals(1, overrideRoute.imagePages.size)

        val textOnlyList = SavedList(
            models = listOf(RhModel("chat-text", "text", "Chat Text", alias = false, ctx = 64_000, vision = false)),
            state = ListState.Full,
            roundhouse = false,
        )
        val textOnlyRoute = FormRun.resolveExtractRoute(scanned, baseSettings, mapOf("s1" to textOnlyList), askExtractPresent = false)!!
        assertEquals("chat-text", textOnlyRoute.resolved.modelId)
        assertFalse(textOnlyRoute.hasVision)
        assertTrue(textOnlyRoute.imagePages.isEmpty())
    }

    @Test
    fun buildGlossaryExcludesSectionHeadingsAndUntranslatedLabels() {
        val fields = listOf(
            FormField("p1-c1-f01", 1, 1, "Neue Wohnung", translatedLabel = "", printedLanguage = "German", section = "Neue Wohnung"),
            FormField("p1-c2-f02", 1, 2, "Wohnungsgeber", translatedLabel = "Wohnungsgeber", printedLanguage = "German", section = "Wohnungsgeber", translationFlag = TranslationFlag.NotTranslated),
            FormField("p1-c1-f03", 1, 3, "Amtl. Vermerke", translatedLabel = "Official notes", printedLanguage = "German", section = "Office use"),
            FormField("p1-c1-f04", 1, 4, "E-Mail (optional)", translatedLabel = "", printedLanguage = "German", section = "Kontakt"),
        )
        val glossary = FormTranslate.buildGlossary(fields)
        assertTrue(glossary.none { it.source == "Neue Wohnung" })
        assertTrue(glossary.none { it.source == "Wohnungsgeber" })
        assertTrue(glossary.none { it.source == "Office use" })
        assertTrue(glossary.none { it.source == "Kontakt" })
        assertEquals("Official notes", glossary.first { it.source == "Amtl. Vermerke" }.target)
        assertEquals("E-Mail (optional)", glossary.first { it.source == "E-Mail (optional)" }.target)
    }

    @Test
    fun applyLanguageClearsStaleLabelsWhilePreservingLegacyNotes() {
        val extracted = FormNote(
            title = "Wohnungsanmeldung",
            setLanguage = "French",
            extractionDone = true,
            fields = listOf(
                FormField(
                    id = "p1-c1-f01",
                    page = 1,
                    number = 1,
                    printedLabel = "Neue Wohnung",
                    translatedLabel = "Nouveau logement",
                    printedLanguage = "German",
                    options = listOf("ja", "nein"),
                    translatedOptions = listOf("oui", "non"),
                    translationSource = TranslationSource.Server,
                ),
            ),
            translations = mapOf(
                "french" to mapOf(
                    "p1-c1-f01" to CachedTranslation("Nouveau logement", listOf("oui", "non"), TranslationSource.Server, TranslationStatus.Ready),
                ),
            ),
        )
        val switchedEmpty = FormTranslate.applyLanguage(extracted, "English")
        assertEquals("", switchedEmpty.fields[0].translatedLabel)
        assertTrue(switchedEmpty.fields[0].translatedOptions.isEmpty())
        assertEquals(TranslationFlag.NotTranslated, switchedEmpty.fields[0].translationFlag)

        val legacy = FormNote(
            title = "Legacy",
            setLanguage = "English",
            extractionDone = false,
            fields = listOf(FormField("p1-f1", 1, 1, "Name des Kindes", translatedLabel = "Child's name", printedLanguage = "German")),
        )
        val legacySame = FormTranslate.applyLanguage(legacy, "English")
        assertEquals("Child's name", legacySame.fields[0].translatedLabel)
        val legacyOther = FormTranslate.applyLanguage(legacy, "French")
        assertEquals("", legacyOther.fields[0].translatedLabel)
    }

    @Test
    fun retryFollowsCurrentAppLanguageAndReturnsNoOpWhenTargetsEmpty() = runTest {
        val db = AppDb.get(ctx)
        val dir = File(ctx.cacheDir, "form-retry-lang-test").apply { deleteRecursively(); mkdirs() }
        val fields = listOf(FormField("p1-c1-f01", 1, 1, "Neue Wohnung", translatedLabel = "New address", printedLanguage = "German", translationSource = TranslationSource.Server))
        val cachedNote = FormNote(
            title = "Wohnungsanmeldung",
            pages = listOf(FormPage(1, language = "German", fromPicture = false)),
            fields = fields,
            setLanguage = "English",
            extractionDone = true,
            translations = mapOf(
                "english" to mapOf("p1-c1-f01" to CachedTranslation("New address", source = TranslationSource.Server, status = TranslationStatus.Ready)),
            ),
            translationSource = TranslationSource.Server,
        )
        val fakeOffline = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = false
            override fun supportsLanguage(languageName: String): String? = null
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Unavailable
            override suspend fun download(sourceCode: String, targetCode: String) = false
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) = error("unused")
        }

        // Empty missing/flagged target set must be a no-op (never re-translate finished fields).
        val noop = FormRun.retry(
            ctx = ctx,
            existing = cachedNote,
            s = Settings(servers = listOf(ModelServer("s1", "http://127.0.0.1:9", "Test")), language = "en", formsOnDevice = false),
            db = db,
            dir = dir,
            temp = true,
            onlyFieldIds = emptySet(),
            onDevice = fakeOffline,
            askTranslate = { _, _, _ -> error("must not re-translate when target set is empty") },
        )
        assertEquals("New address", noop.fields[0].translatedLabel)

        val autoNoop = FormRun.retry(
            ctx = ctx,
            existing = cachedNote,
            s = Settings(servers = listOf(ModelServer("s1", "http://127.0.0.1:9", "Test")), language = "en", formsOnDevice = false),
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeOffline,
            askTranslate = { _, _, _ -> error("must not re-translate when all labels are already ready") },
        )
        assertEquals("New address", autoNoop.fields[0].translatedLabel)

        // Switching Settings language to French makes retry translate into French instead of locking to English.
        var targetSeen = ""
        val french = FormRun.retry(
            ctx = ctx,
            existing = cachedNote,
            s = Settings(servers = listOf(ModelServer("s1", "http://127.0.0.1:9", "Test")), language = "fr", formsOnDevice = false),
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeOffline,
            languageDetector = { "fr" },
            askTranslate = { _, msgs, _ ->
                val userJson = Json.parseToJsonElement(msgs[1].jsonObject.getValue("content").jsonPrimitive.content).jsonObject
                targetSeen = userJson.getValue("target").jsonPrimitive.content
                buildJsonObject {
                    put("glossary", buildJsonArray {})
                    put("translations", buildJsonArray {
                        add(buildJsonObject { put("id", "p1-c1-f01"); put("label", "Nouveau logement"); put("options", buildJsonArray {}) })
                    })
                }.toString() to "stop"
            },
        )
        assertEquals("French", targetSeen)
        assertEquals("French", french.setLanguage)
        assertEquals("Nouveau logement", french.fields[0].translatedLabel)
    }

    @Test
    fun mergeTranslationUpdatePreservesLiveEditsTogglesPdfAndSplit() {
        val current = FormNote(
            title = "Wohnungsanmeldung",
            pages = listOf(FormPage(1, language = "German")),
            setLanguage = "English",
            extractionDone = true,
            showOriginal = true,
            savedPdfFile = "copy.pdf",
            savedPdfId = 9L,
            savedPdfName = "copy.pdf",
            selectedChildId = 42L,
            splitBatch = null,
            packPrompt = null,
            fields = listOf(
                FormField("p1-c1-f01", 1, 1, "Neue Wohnung", "", "German", value = "Birkenweg 22", typedNow = true, confirmed = true, copied = true, state = FormState.Ready),
                FormField("p1-c2-f02", 1, 2, "Wohnungsgeber", "", "German", markedDone = true, state = FormState.AlreadyWritten, handwrittenValue = "Clara"),
            ),
        )
        val incoming = current.copy(
            pages = listOf(FormPage(1, language = "German"), FormPage(2, language = "German")),
            showOriginal = false,
            savedPdfFile = "",
            savedPdfId = 0L,
            savedPdfName = "",
            selectedChildId = 0L,
            splitBatch = FormBatchQuestion("Two forms?", "Form A", "Form B", listOf(1), listOf(2)),
            packPrompt = FormLanguagePackPrompt("German", "de", "en"),
            translationSource = TranslationSource.Server,
            fields = listOf(
                FormField("p1-c1-f01", 1, 1, "Neue Wohnung", "New address", "German", value = "", typedNow = false, confirmed = false, copied = false, state = FormState.Unknown, translationSource = TranslationSource.Server),
                FormField("p1-c2-f02", 1, 2, "Wohnungsgeber", "Landlord", "German", markedDone = false, state = FormState.Unknown, handwrittenValue = "", translationSource = TranslationSource.Server),
                FormField("p2-c1-f03", 2, 3, "Other form field", "Other", "German"),
            ),
        )
        val merged = FormDesk.mergeTranslationUpdate(current, incoming, askedPacks = setOf("de->en"))
        assertTrue(merged.showOriginal)
        assertEquals("copy.pdf", merged.savedPdfFile)
        assertEquals(9L, merged.savedPdfId)
        assertEquals(42L, merged.selectedChildId)
        assertNull(merged.splitBatch)
        assertNull(merged.packPrompt)
        assertEquals(1, merged.pages.size)
        assertEquals(2, merged.fields.size)
        assertEquals("Birkenweg 22", merged.fields[0].value)
        assertTrue(merged.fields[0].typedNow)
        assertTrue(merged.fields[0].confirmed)
        assertTrue(merged.fields[0].copied)
        assertEquals("New address", merged.fields[0].translatedLabel)
        assertTrue(merged.fields[1].markedDone)
        assertEquals("Clara", merged.fields[1].handwrittenValue)
        assertEquals("Landlord", merged.fields[1].translatedLabel)
    }

    @Test
    fun parallelBatchesMergeGlossaryWithoutOverwritingEarlierTerms() = runTest {
        val fields = vectorFields()
        val done1 = CompletableDeferred<Unit>()
        val done2 = CompletableDeferred<Unit>()
        val batchIdx = AtomicInteger(0)
        val db = AppDb.get(ctx)
        val dir = File(ctx.cacheDir, "form-glossary-race-test").apply { deleteRecursively(); mkdirs() }
        val base = FormNote(
            title = "Wohnungsanmeldung",
            pages = listOf(FormPage(1, language = "German", fromPicture = false)),
            fields = fields,
            setLanguage = "English",
            extractionDone = true,
        )
        val fakeOffline = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = false
            override fun supportsLanguage(languageName: String): String? = null
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Unavailable
            override suspend fun download(sourceCode: String, targetCode: String) = false
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) = error("unused")
        }

        val result = FormRun.retry(
            ctx = ctx,
            existing = base,
            s = Settings(
                servers = listOf(ModelServer("s1", "http://127.0.0.1:9", "Test")),
                language = "en",
                formsOnDevice = false,
                formParallelism = mapOf("s1" to 3),
            ),
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeOffline,
            languageDetector = { "en" },
            onProgress = { snap ->
                when (snap.translationProgress?.doneBatches) {
                    1 -> done1.complete(Unit)
                    2 -> done2.complete(Unit)
                }
            },
            askTranslate = { _, msgs, _ ->
                val callNum = batchIdx.incrementAndGet()
                val userJson = Json.parseToJsonElement(msgs[1].jsonObject.getValue("content").jsonPrimitive.content).jsonObject
                val ids = userJson.getValue("items").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
                val term = when (callNum) {
                    1 -> "Amtl. Vermerke" to "Official notes"
                    2 -> {
                        done1.await()
                        "Wohnungsgeber" to "Landlord"
                    }
                    else -> {
                        done2.await()
                        "Geburtsort" to "Place of birth"
                    }
                }
                buildJsonObject {
                    put("glossary", buildJsonArray {
                        add(buildJsonObject { put("source", term.first); put("target", term.second) })
                    })
                    put("translations", buildJsonArray {
                        ids.forEach { id ->
                            val f = fields.first { it.id == id }
                            add(
                                buildJsonObject {
                                    put("id", id)
                                    put("label", "EN ${f.printedLabel}")
                                    put("options", buildJsonArray { f.options.forEach { add(JsonPrimitive("EN $it")) } })
                                },
                            )
                        }
                    })
                }.toString() to "stop"
            },
        )
        val glossaryMap = result.glossary.associate { it.source to it.target }
        assertEquals("Official notes", glossaryMap["Amtl. Vermerke"])
        assertEquals("Landlord", glossaryMap["Wohnungsgeber"])
        assertEquals("Place of birth", glossaryMap["Geburtsort"])
    }

    @Test
    fun sameLanguageResolvesNonTopSixIsoCodesViaPersonLanguage() {
        assertTrue(FormRules.sameLanguage("pl", "Polish"))
        assertTrue(FormRules.sameLanguage("pt-BR", "Portuguese"))
        assertTrue(FormRules.sameLanguage("sv", "Swedish"))
        assertTrue(FormRules.sameLanguage("cs", "Czech"))
        assertFalse(FormRules.sameLanguage("pl", "Portuguese"))
        val polish = FormTranslate.validate(
            field = FormField("p1-c1-f01", 1, 1, "Neue Wohnung", printedLanguage = "German"),
            rawLabel = "Nowe mieszkanie",
            rawOptions = emptyList(),
            targetLanguage = "Polish",
            source = TranslationSource.Server,
            detectedLanguage = "pl",
        )
        assertEquals(TranslationStatus.Ready, polish.status)
        assertEquals(TranslationFlag.None, polish.flag)
        assertEquals(TranslationReason.None, polish.reason)
    }

    @Test
    fun legacyStoredIdsMergeWithIncomingStableIdsWithoutDuplication() {
        val existing = FormNote(
            title = "Paper form",
            pages = listOf(FormPage(1, language = "German")),
            fields = listOf(
                FormField("p1-f1", 1, 1, "Name des Kindes", printedLanguage = "German", value = "Mila Hartwig", typedNow = true, state = FormState.Ready),
                FormField("p1-f2", 1, 2, "Wunschinstrument", printedLanguage = "German"),
                FormField("p1-f3", 1, 3, "Name", printedLanguage = "German", value = "Jonas Lindner", typedNow = true, state = FormState.Ready),
                FormField("p1-f4", 1, 4, "Name", printedLanguage = "German"),
            ),
            extractionDone = false,
            serverState = FormServerState.Away,
        )
        val fresh = FormNote(
            title = "Music school enrolment",
            pages = listOf(FormPage(1, language = "German"), FormPage(2, language = "German")),
            fields = listOf(
                FormField("p1-c1-f01", 1, 1, "Name des Kindes", translatedLabel = "Child's name", printedLanguage = "German"),
                FormField("p1-c1-f02", 1, 2, "Wunschinstrument", translatedLabel = "Preferred instrument", printedLanguage = "German"),
                FormField("p1-c1-f03", 1, 3, "Name", translatedLabel = "Name (applicant)", printedLanguage = "German"),
                FormField("p1-c2-f04", 1, 4, "Name", translatedLabel = "Name (guardian)", printedLanguage = "German"),
                FormField("p2-c1-f01", 2, 5, "Telefon", translatedLabel = "Phone", printedLanguage = "German"),
            ),
            extractionDone = true,
            serverState = FormServerState.Ok,
        )
        val merged = FormRules.mergeRetry(existing, fresh)
        assertEquals(5, merged.fields.size)
        assertEquals("p1-f1", merged.fields[0].id)
        assertEquals("Mila Hartwig", merged.fields[0].value)
        assertTrue(merged.fields[0].typedNow)
        assertEquals("Child's name", merged.fields[0].translatedLabel)
        assertEquals("p1-f2", merged.fields[1].id)
        assertEquals("Preferred instrument", merged.fields[1].translatedLabel)
        assertEquals("p1-f3", merged.fields[2].id)
        assertEquals("Jonas Lindner", merged.fields[2].value)
        assertEquals("Name (applicant)", merged.fields[2].translatedLabel)
        assertEquals("p1-f4", merged.fields[3].id)
        assertEquals("", merged.fields[3].value)
        assertEquals("Name (guardian)", merged.fields[3].translatedLabel)
        assertEquals("p2-c1-f01", merged.fields[4].id)
        assertEquals("Phone", merged.fields[4].translatedLabel)

        // Normal stable-ID merge does not remap distinct stable IDs across columns.
        val stableExisting = FormNote(
            title = "Wohnungsanmeldung",
            pages = listOf(FormPage(1, language = "German")),
            fields = listOf(
                FormField("p1-c1-f07", 1, 1, "Name", printedLanguage = "German", value = "Jonas Lindner", typedNow = true, state = FormState.Ready),
            ),
            extractionDone = true,
        )
        val stableIncoming = FormNote(
            title = "Wohnungsanmeldung",
            pages = listOf(FormPage(1, language = "German")),
            fields = listOf(
                FormField("p1-c2-f19", 1, 1, "Name", translatedLabel = "Name (landlord)", printedLanguage = "German"),
            ),
            extractionDone = true,
            serverState = FormServerState.Ok,
        )
        val stableMerged = FormRules.mergeRetry(stableExisting, stableIncoming)
        assertEquals(2, stableMerged.fields.size)
        assertEquals("Jonas Lindner", stableMerged.fields.first { it.id == "p1-c1-f07" }.value)
        assertEquals("", stableMerged.fields.first { it.id == "p1-c2-f19" }.value)
    }

    @Test
    fun addPagesSkipsTranslateWhenTruncatedOrEmptyAndGuardsAwayAndNoModel() = runTest {
        val db = AppDb.get(ctx)
        val dir = File(ctx.cacheDir, "form-add-pages-guard-test").apply { deleteRecursively(); mkdirs() }
        val dummy = File(dir, "page2.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val existing = FormNote(
            title = "Paper form",
            pages = listOf(FormPage(1, language = "German", fromPicture = false)),
            fields = listOf(FormField("p1-c1-f01", 1, 1, "Neue Wohnung", translatedLabel = "New address", printedLanguage = "German")),
            setLanguage = "English",
            extractionDone = true,
            serverState = FormServerState.Ok,
        )
        val addedPage = FormPage(
            number = 2,
            language = "German",
            fromPicture = false,
            lines = listOf(FormLine("Telefon", Spot(0.1f, 0.1f, 0.5f, 0.14f), column = 1, row = 1)),
        )
        val blankPage = FormPage(number = 2, language = "German", fromPicture = false, lines = emptyList())
        val fakeUnavailable = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = false
            override fun supportsLanguage(languageName: String): String? = null
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Unavailable
            override suspend fun download(sourceCode: String, targetCode: String) = false
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) = error("unused")
        }
        val fakeReady = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = true
            override fun supportsLanguage(languageName: String) = when (languageName.lowercase()) {
                "german" -> "de"
                "english" -> "en"
                else -> null
            }
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Ready
            override suspend fun download(sourceCode: String, targetCode: String) = true
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) =
                OnDeviceResult(fields.associate { it.id to FormTranslate.RawTranslation("Phone") }, emptySet())
        }
        val settings = Settings(servers = listOf(ModelServer("s1", "http://127.0.0.1:9", "Test")), language = "en", formsOnDevice = true)

        val truncCalls = AtomicInteger(0)
        val truncated = FormRun.addPages(
            ctx = ctx,
            existing = existing,
            files = listOf(dummy),
            s = settings,
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeReady,
            askExtract = { _, _, _ -> "{\"title\":\"Partial" to "length" },
            askTranslate = { _, _, _ -> truncCalls.incrementAndGet(); "{}" to "stop" },
            readPages = { _, _ -> listOf(addedPage) },
        )
        assertEquals(FormServerState.Truncated, truncated.serverState)
        assertEquals(0, truncCalls.get())
        assertEquals("", truncated.fields.first { it.page == 2 }.translatedLabel)

        val emptyCalls = AtomicInteger(0)
        val emptyPage = FormRun.addPages(
            ctx = ctx,
            existing = existing,
            files = listOf(dummy),
            s = settings,
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeReady,
            askExtract = { _, _, _ -> """{"title":"Blank continuation","language":"German","pages":[{"page":2,"language":"German","fields":[]}]}""" to "stop" },
            askTranslate = { _, _, _ -> emptyCalls.incrementAndGet(); "{}" to "stop" },
            readPages = { _, _ -> listOf(blankPage) },
        )
        assertEquals(FormServerState.Ok, emptyPage.serverState)
        assertEquals(1, emptyPage.fields.size)
        assertEquals(0, emptyCalls.get())

        val awayCalls = AtomicInteger(0)
        val awayBlocked = FormRun.addPages(
            ctx = ctx,
            existing = existing,
            files = listOf(dummy),
            s = settings,
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeUnavailable,
            askExtract = { _, _, _ -> "" to "stop" },
            askTranslate = { _, _, _ -> awayCalls.incrementAndGet(); "{}" to "stop" },
            readPages = { _, _ -> listOf(addedPage) },
        )
        assertEquals(FormServerState.Away, awayBlocked.serverState)
        assertEquals(0, awayCalls.get())

        val awayOfflineResolved = FormRun.addPages(
            ctx = ctx,
            existing = existing,
            files = listOf(dummy),
            s = settings,
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeReady,
            languageDetector = { "en" },
            askExtract = { _, _, _ -> "" to "stop" },
            askTranslate = { _, _, _ -> error("must not call server translate when extract returned Away") },
            readPages = { _, _ -> listOf(addedPage) },
        )
        assertEquals(FormServerState.Ok, awayOfflineResolved.serverState)
        assertEquals(TranslationSource.OnDevice, awayOfflineResolved.translationSource)
        assertEquals("Phone", awayOfflineResolved.fields.first { it.page == 2 }.translatedLabel)

        val noModelCalls = AtomicInteger(0)
        val noModel = FormRun.addPages(
            ctx = ctx,
            existing = existing,
            files = listOf(dummy),
            s = Settings(servers = emptyList(), language = "en", formsOnDevice = true),
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeUnavailable,
            askExtract = null,
            askTranslate = { _, _, _ -> noModelCalls.incrementAndGet(); "{}" to "stop" },
            readPages = { _, _ -> listOf(addedPage) },
        )
        assertEquals(FormServerState.NoModel, noModel.serverState)
        assertEquals(0, noModelCalls.get())

        val okCalls = AtomicInteger(0)
        val ok = FormRun.addPages(
            ctx = ctx,
            existing = existing,
            files = listOf(dummy),
            s = settings,
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeUnavailable,
            languageDetector = { "en" },
            askExtract = { _, _, _ ->
                """{"title":"Paper form","language":"German","pages":[{"page":2,"language":"German","fields":[{"label":"Telefon","translation":"","language":"German","kind":"phone"}]}]}""" to "stop"
            },
            askTranslate = { _, _, _ ->
                okCalls.incrementAndGet()
                buildJsonObject {
                    put("glossary", buildJsonArray {})
                    put("translations", buildJsonArray {
                        add(buildJsonObject { put("id", "p2-c1-f01"); put("label", "Phone"); put("options", buildJsonArray {}) })
                    })
                }.toString() to "stop"
            },
            readPages = { _, _ -> listOf(addedPage) },
        )
        assertEquals(FormServerState.Ok, ok.serverState)
        assertEquals(1, okCalls.get())
        assertEquals("Phone", ok.fields.first { it.page == 2 }.translatedLabel)
    }

    @Test
    fun mixedLanguageFormUsesFirstDifferingEligibleFieldAsSource() = runTest {
        val pages = listOf(FormPage(1, language = "English", fromPicture = false))
        val enField = FormField("p1-c1-f01", 1, 1, "Reference", printedLanguage = "English")
        val deField = FormField("p1-c1-f02", 1, 2, "Neue Wohnung", printedLanguage = "German")
        assertEquals("German", FormTranslate.sourceLanguage(pages, listOf(deField), "English"))
        assertEquals("", FormTranslate.sourceLanguage(pages, listOf(enField.copy(printedLanguage = "")), "English"))

        val db = AppDb.get(ctx)
        val dir = File(ctx.cacheDir, "form-mixed-lang-test").apply { deleteRecursively(); mkdirs() }
        val note = FormNote(
            title = "Mixed form",
            pages = pages,
            fields = listOf(enField, deField),
            setLanguage = "English",
            extractionDone = true,
        )
        val fakeOffline = object : OnDeviceTranslator {
            override fun playServicesReady(ctx: Context) = false
            override fun supportsLanguage(languageName: String): String? = null
            override suspend fun availability(sourceCode: String, targetCode: String) = OnDeviceAvailability.Unavailable
            override suspend fun download(sourceCode: String, targetCode: String) = false
            override suspend fun translate(sourceCode: String, targetCode: String, fields: List<FormField>) = error("unused")
        }
        var sourceSeen = ""
        val translated = FormRun.retry(
            ctx = ctx,
            existing = note,
            s = Settings(servers = listOf(ModelServer("s1", "http://127.0.0.1:9", "Test")), language = "en", formsOnDevice = false),
            db = db,
            dir = dir,
            temp = true,
            onDevice = fakeOffline,
            languageDetector = { "en" },
            askTranslate = { _, msgs, _ ->
                val userJson = Json.parseToJsonElement(msgs[1].jsonObject.getValue("content").jsonPrimitive.content).jsonObject
                sourceSeen = userJson.getValue("source").jsonPrimitive.content
                buildJsonObject {
                    put("glossary", buildJsonArray {})
                    put("translations", buildJsonArray {
                        add(buildJsonObject { put("id", "p1-c1-f02"); put("label", "New address"); put("options", buildJsonArray {}) })
                    })
                }.toString() to "stop"
            },
        )
        assertEquals("German", sourceSeen)
        assertEquals("New address", translated.fields.first { it.id == "p1-c1-f02" }.translatedLabel)
    }

    @Test
    fun abbreviationPairsDoNotCollideNumberedOrHyphenatedLabels() {
        vectors.getValue("abbreviationPairs").jsonArray.forEach { el ->
            val c = el.jsonObject
            val a = c.getValue("first").jsonPrimitive.content
            val b = c.getValue("second").jsonPrimitive.content
            assertEquals("$a vs $b", c.getValue("expect").jsonPrimitive.boolean, FormTranslate.areAbbreviationPair(a, b))
        }
        val fields = listOf(
            FormField("f1", 1, 1, "Amtl. Vermerke", translatedLabel = "Official notes", printedLanguage = "German"),
            FormField("f2", 1, 2, "Amtliche Vermerke", translatedLabel = "", printedLanguage = "German"),
            FormField("f3", 1, 3, "Kind 1 Name", translatedLabel = "Child 1 name", printedLanguage = "German"),
            FormField("f4", 1, 4, "Kind 2 Name", translatedLabel = "Child 2 name", printedLanguage = "German"),
            FormField("f5", 1, 5, "E-Mail (optional)", translatedLabel = "Email", printedLanguage = "German"),
            FormField("f6", 1, 6, "E-* (optional)", translatedLabel = "E-star", printedLanguage = "German"),
        )
        val glossary = FormTranslate.buildGlossary(fields)
        val aligned = FormTranslate.enforceGlossaryConsistency(
            glossary,
            mapOf(
                "f2" to FormTranslate.RawTranslation("Official remarks"),
                "f4" to FormTranslate.RawTranslation("Child 2 name"),
                "f6" to FormTranslate.RawTranslation("E-star"),
            ),
            fields.associateBy { it.id },
        )
        assertEquals("Official notes", aligned.getValue("f2").label)
        assertEquals("Child 2 name", aligned.getValue("f4").label)
        assertEquals("E-star", aligned.getValue("f6").label)
    }
}
