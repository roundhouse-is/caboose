package app.caboose.forms

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.net.HomeProgram
import app.caboose.net.Json
import app.caboose.net.Price
import app.caboose.net.RhModel
import app.caboose.scan.PageLines
import app.caboose.scan.Piece
import app.caboose.scan.Spot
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
            if (parsed.error == FormCallError.Truncated || parsed.error == FormCallError.BrokenJson) {
                assertEquals(FormSay.TRUNCATED_TITLE, c.getValue("expectTitle").jsonPrimitive.content)
                assertEquals(FormSay.TRANSLATE_AGAIN, c.getValue("expectAction").jsonPrimitive.content)
            } else {
                assertTrue(FormSay.serverAway("German").startsWith(c.getValue("expectTitle").jsonPrimitive.content))
                assertEquals(FormSay.TRY_AGAIN, c.getValue("expectAction").jsonPrimitive.content)
            }
        }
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
    }
}
