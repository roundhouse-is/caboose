package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.mail.Kv
import app.caboose.mail.Linked
import app.caboose.mail.MailStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale

/** Pictures of round 2c screens, light and dark, normal and largest text. */
class Health2cShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val fontTag = InstrumentationRegistry.getArguments().getString("fontTag") ?: "both"
    private var theme by mutableStateOf("light")
    private var scale by mutableFloatStateOf(1f)
    private var screen by mutableStateOf("")

    @Before fun clean(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.US)
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "system", lockOn = true) }
        AppLock.unlock(ctx); AppLock.install(ctx)
    }

    @After fun tidy(): Unit = runBlocking<Unit> {
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
        Locale.setDefault(Locale.US)
    }

    /** Brings [text] into view. A sheet or dialog is a window of its own that takes its text size from the system, not from the LocalDensity set here, so the button scrolls with the page only when the system text is large too. */
    private fun reach(text: String) {
        if (page.onAllNodes(hasText(text) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) page.onNodeWithText(text).performScrollTo()
        page.onNodeWithText(text).assertIsDisplayed()
    }

    private fun capture(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        page.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shoot(label: String, after: ((theme: String, tag: String) -> Unit)? = null, setup: () -> Unit = {}) {
        val scales = when (fontTag) {
            "normal" -> listOf("normal" to 1f)
            "largest" -> listOf("largest" to 2f)
            else -> listOf("normal" to 1f, "largest" to 2f)
        }
        for (th in listOf("light", "dark")) for ((tag, sc) in scales) {
            page.runOnIdle { screen = ""; theme = th; scale = sc }
            page.waitForIdle()
            page.runOnIdle { screen = label }
            setup()
            capture("$label-$th-$tag")
            after?.invoke(th, tag)
        }
    }

    private fun fakeKv(): Kv {
        val m = HashMap<String, String>()
        return object : Kv {
            override fun get(k: String): String? = m[k]
            override fun put(k: String, v: String) { m[k] = v }
            override fun remove(k: String) { m.remove(k) }
            override fun keys(): Set<String> = m.keys.toSet()
        }
    }

    @Test fun slice2c1MailStep() {
        val boxes = listOf(
            Linked(id = "box1", address = "sam@example.org", store = MailStore(fakeKv())) { error("unused") }.also { it.provider = "Fastmail" },
            Linked(id = "box2", address = "sam.work@example.net", store = MailStore(fakeKv())) { error("unused") }.also { it.provider = "Other" },
        )
        var selected by mutableStateOf(boxes.map { it.id }.toSet())
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    if (screen == "mail-step") {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(C.bg)
                                .safeDrawingPadding()
                        ) {
                            ScreenBar("New folder", calm = true, leading = { IconBtn(Ic.Close, "Close", onClick = {}) })
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp),
                            ) {
                                Display(HealthWords.LOOK_IN_MAIL_TITLE, 28)
                                Text(HealthWords.LOOK_IN_MAIL_NOTE, style = T.body, color = C.text2)
                                Panel {
                                    MailboxRows(boxes, selected, onChange = { id, on ->
                                        selected = if (on) selected + id else selected - id
                                    })
                                }
                            }
                            ButtonPair(Modifier.padding(16.dp)) {
                                OutlineButton(HealthWords.START_BACK) {}
                                PrimaryButton(HealthWords.START_BUTTON) {}
                            }
                        }
                    }
                }
            }
        }
        shoot("mail-step") {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.LOOK_IN_MAIL_TITLE, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun slice2c2Someone() {
        val now = System.currentTimeMillis()
        val today = java.time.LocalDate.now()
        var mumFid = 0L
        runBlocking {
            dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now - 1_000, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
            mumFid = dao.insert(Folder(name = HealthWords.someoneHealth("Mum"), state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
            dao.insertEntries(listOf(
                FolderEntry(folderId = mumFid, kind = "person", label = "patient", value = "Mum", quote = "Added by you", source = FolderEntry.ADDED, at = now, fix = FolderEntry.MINE, fixedAt = now, confirmed = true),
                FolderEntry(folderId = mumFid, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "", source = FolderEntry.ADDED, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodePractice(PracticeInfo("0221 5550100"))),
                FolderEntry(folderId = mumFid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, at = now, fix = FolderEntry.MINE, fixedAt = now, confirmed = true,
                    plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = today.minusDays(20).toString(), needs = "5", stage = "order"))),
            ))
        }
        val entries = runBlocking { dao.entriesOnce(mumFid) }
        val state = FolderState(emptyList(), entries)
        val med = entries.first { it.kind == "medicine" }
        val boxes = listOf(
            Linked(id = "box1", address = "sam@example.org", store = MailStore(fakeKv())) { error("unused") }.also { it.provider = "Fastmail" },
            Linked(id = "box2", address = "sam.work@example.net", store = MailStore(fakeKv())) { error("unused") }.also { it.provider = "Other" },
        )
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    when (screen) {
                        "someone-start" -> {
                            LaunchedEffect(Unit) { FolderDesk.start.value = FolderStart() }
                            NewFolderHost(previewBoxes = boxes)
                        }
                        "someone-whose" -> {
                            LaunchedEffect(Unit) { FolderDesk.start.value = FolderStart(healthSomeone = true, healthPatient = "Mum") }
                            NewFolderHost(previewBoxes = boxes)
                        }
                        "someone-order" -> {
                            OrderNowSheet(med, state, "DE", today, hasMailbox = false, onClose = {}, onOrdered = {})
                        }
                        "new-step1-ready" -> {
                            LaunchedEffect(Unit) { FolderDesk.start.value = FolderStart(step = 1, about = "My laptop repair") }
                            NewFolderHost(previewBoxes = boxes)
                        }
                        "new-step2" -> {
                            LaunchedEffect(Unit) { FolderDesk.start.value = FolderStart(step = 2, about = "My laptop repair", boxes = boxes.map { it.id }.toSet()) }
                            NewFolderHost(previewBoxes = boxes)
                        }
                        "new-step3" -> {
                            LaunchedEffect(Unit) { FolderDesk.start.value = FolderStart(step = 3, about = "My laptop repair", boxes = boxes.map { it.id }.toSet()) }
                            NewFolderHost(previewBoxes = boxes)
                        }
                    }
                }
            }
        }
        shoot("someone-start") {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.SOMEONE_ELSE).fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("someone-whose", after = { th, tag ->
            if (th == "light" && tag == "largest") {
                reach(HealthWords.START_BUTTON)
                capture("someone-whose-light-largest-end")
            }
        }) {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.WHOSE_HEALTH, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("someone-order", after = { th, tag ->
            if (th == "light" && tag == "largest") {
                reach(HealthWords.I_ORDERED)
                capture("someone-order-light-largest-end")
            }
        }) {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.SAY_WHOSE_RX).fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("new-step1-ready") {
            page.waitUntil(8_000) { page.onAllNodesWithText("Next").fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("new-step2") {
            page.waitUntil(8_000) { page.onAllNodesWithText("Fastmail").fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("new-step3") {
            page.waitUntil(8_000) { page.onAllNodesWithText("How far back?", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun slice2c3Bring() {
        Locale.setDefault(Locale.Builder().setLanguage("en").setRegion("DE").build())
        val now = System.currentTimeMillis()
        val today = java.time.LocalDate.now()
        var fid = 0L
        var pageFid = 0L
        var missingFid = 0L
        runBlocking {
            fid = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
            val pm1 = dao.insertMail(FolderPapers.added(fid, FolderMail.DOC, "Arztbrief Praxis Beispiel", now - 9L * 86_400_000L, "Ramipril 5 mg").copy(readAt = now, filesAt = now))
            val pm2 = dao.insertMail(FolderPapers.added(fid, FolderMail.DOC, "Laborbefund Beispiel", now - 2L * 86_400_000L, "Blutzucker 6.1").copy(readAt = now, filesAt = now))
            val pf1 = dao.insertFile(FolderFile(folderId = fid, mailId = pm1, name = "Arztbrief Praxis Beispiel.pdf", mime = FolderFile.PDF, size = 42_000L))
            val pf2 = dao.insertFile(FolderFile(folderId = fid, mailId = pm2, name = "Laborbefund Beispiel.pdf", mime = FolderFile.PDF, size = 42_000L))
            dao.setPaper(pm1, pf1)
            dao.setPaper(pm2, pf2)

            pageFid = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
            val p1 = dao.insertMail(FolderPapers.added(pageFid, FolderMail.DOC, "Arztbrief Praxis Beispiel", now - 9L * 86_400_000L, "Praxis Beispiel\n${today.minusDays(9)}\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)\nMedikation:\nRamipril 5 mg 1-0-0 bei arterieller Hypertonie").copy(readAt = now, filesAt = now))
            val p2 = dao.insertMail(FolderPapers.added(pageFid, FolderMail.DOC, "Laborbefund Beispiel", now - 2L * 86_400_000L, "Klinik Example, Labor\n${today.minusDays(2)}\nBlutzucker 6.1 mmol/l\nGesamtcholesterin 5.2 mmol/l\nEmpfehlung: Kontrolle in 6 Monaten.").copy(readAt = now, filesAt = now))
            val f1 = dao.insertFile(FolderFile(folderId = pageFid, mailId = p1, name = "Arztbrief Praxis Beispiel.pdf", mime = FolderFile.PDF, size = 42_000L))
            val f2 = dao.insertFile(FolderFile(folderId = pageFid, mailId = p2, name = "Laborbefund Beispiel.pdf", mime = FolderFile.PDF, size = 42_000L))
            dao.setPaper(p1, f1)
            dao.setPaper(p2, f2)
            val d1 = dao.insertEntries(listOf(
                FolderEntry(folderId = pageFid, kind = "diagnosis", value = "Arterielle Hypertonie", words = "High blood pressure", quote = "Arterielle Hypertonie", source = FolderEntry.MAIL, sourceId = p1, at = now - 42L * 86_400_000L, confirmed = true, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodeDiagnosis(DiagnosisInfo("I10.90", "G", "", "letter", "letter", today.minusDays(42).toString()))),
            )).single()
            dao.insertEntries(listOf(
                FolderEntry(folderId = pageFid, kind = "diagnosis", value = "V. a. Bandscheibenprotrusion L4/5 links", words = "Suspected bulging disc at L4/5, left", quote = "V. a. Bandscheibenprotrusion L4/5 links", source = FolderEntry.MAIL, sourceId = p2, at = now - 90L * 86_400_000L, confirmed = true, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodeDiagnosis(DiagnosisInfo("M51.2", "V", "links", "", "", today.minusDays(90).toString()))),
                FolderEntry(folderId = pageFid, kind = "diagnosis", value = "Bandscheibenprotrusion L4/5 links", words = "Bulging disc at L4/5, left", quote = "Bandscheibenprotrusion L4/5 links", source = FolderEntry.MAIL, sourceId = p2, at = now - 14L * 86_400_000L, confirmed = true, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodeDiagnosis(DiagnosisInfo("M51.2", "G", "links", "", "", today.minusDays(14).toString()))),
                FolderEntry(folderId = pageFid, kind = "diagnosis", value = "Verdacht auf Gastritis", words = "Suspected stomach lining inflammation", quote = "Verdacht auf Gastritis", source = FolderEntry.MAIL, sourceId = p1, at = now - 60L * 86_400_000L, confirmed = true, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodeDiagnosis(DiagnosisInfo("K29.7", "A", "", "", "", today.minusDays(60).toString()))),
                FolderEntry(folderId = pageFid, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "", source = FolderEntry.ADDED, at = now, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodePractice(PracticeInfo("0221 5550100"))),
                FolderEntry(folderId = pageFid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "Ramipril 5 mg 1-0-0", source = FolderEntry.MAIL, sourceId = p1, at = now - 9L * 86_400_000L, confirmed = true, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = today.minusDays(20).toString(), needs = "5", stage = "order", links = listOf(MedLink(d1, "letter", today.minusDays(42).toString()))))),
                FolderEntry(folderId = pageFid, kind = "medicine", value = "Metformin", words = "500 mg", quote = "Metformin 500 mg 1-0-1", source = FolderEntry.MAIL, sourceId = p1, at = now - 45L * 86_400_000L, confirmed = true, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "2", pack = "100", began = today.minusDays(45).toString(), needs = "5", stage = "collect", ordered = today.toString()))),
                FolderEntry(folderId = pageFid, kind = "medicine", value = "Pantoprazol", words = "20 mg", quote = "Pantoprazol 20 mg bei Bedarf", source = FolderEntry.MAIL, sourceId = p1, at = now - 5L * 86_400_000L, confirmed = true, fix = FolderEntry.MINE, fixedAt = now, plan = HealthOrders.encodeInfo(MedicineInfo(as_needed = true, pack = "14", began = today.minusDays(5).toString(), needs = "5", stage = "order"))),
            ))
            dao.setTold(pageFid, FolderTold.write(FolderTold(health = listOf(p1, p2))))

            missingFid = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
            val mp = dao.insertMail(FolderPapers.added(missingFid, FolderMail.SHARED, "Arztbrief Praxis Beispiel", now - 5L * 86_400_000L, "Praxis Beispiel\nRamipril 5 mg 1-0-0").copy(readAt = now, filesAt = now, file = 0L))
            dao.setTold(missingFid, FolderTold.write(FolderTold(health = listOf(mp))))
        }
        val mails = runBlocking { dao.mailsOnce(fid) }
        val files = runBlocking { dao.allFiles().filter { it.folderId == fid } }
        val groups = FolderPapers.groups(mails, files)
        val missingMails = runBlocking { dao.mailsOnce(missingFid) }
        val missingGroups = FolderPapers.groups(missingMails, emptyList())
        val endText = HealthWords.broughtIn(2, 1)
        val busyText = HealthWords.readingProgress(2, 5)
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    when (screen) {
                        "bring-first" -> {
                            BringNoticeSheet("Roundhouse", onCancel = {}, onPick = {})
                        }
                        "bring-busy" -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(C.bg)
                                    .safeDrawingPadding()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                            ) {
                                PapersPart(
                                    fid,
                                    groups,
                                    missing = 0,
                                    acts = PaperActs(true, {}, {}, {}, explain = {}),
                                    showAddButton = true,
                                    bringState = FolderDesk.BringState(reading = 2, total = 5),
                                    onBring = {},
                                    showDriveHint = true,
                                    say = {},
                                )
                            }
                        }
                        "bring" -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(C.bg)
                                    .safeDrawingPadding()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                            ) {
                                PapersPart(
                                    fid,
                                    groups,
                                    missing = 0,
                                    acts = PaperActs(true, {}, {}, {}, explain = {}),
                                    showAddButton = true,
                                    bringState = FolderDesk.BringState(endLine = endText),
                                    onBring = {},
                                    showDriveHint = true,
                                    say = {},
                                )
                            }
                        }
                        "page", "page-diagnoses" -> {
                            FolderPage(pageFid, onBack = {})
                        }
                        "missing" -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(C.bg)
                                    .safeDrawingPadding()
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp),
                                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                            ) {
                                PaperGroupsPart(missingGroups, missing = 0, acts = PaperActs(true, {}, {}, {}, explain = {}))
                            }
                        }
                    }
                }
            }
        }
        shoot("bring-first") {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.PICK_PAPERS).fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("bring-busy") {
            page.waitUntil(8_000) { page.onAllNodesWithText(busyText).fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("bring") {
            page.waitUntil(8_000) { page.onAllNodesWithText(endText).fetchSemanticsNodes().isNotEmpty() }
        }
        // This page has no server, so it has no Message box at the foot, where Ask about this was; it waits for a heading.
        shoot("page") {
            page.waitUntil(8_000) { page.onAllNodesWithText("DIAGNOSES").fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("page-diagnoses") {
            page.waitUntil(8_000) { page.onAllNodesWithText("DIAGNOSES").fetchSemanticsNodes().isNotEmpty() }
            page.onNodeWithText("Verdacht auf Gastritis").performScrollTo()
            page.onNodeWithText("DIAGNOSES").performScrollTo()
            page.onNodeWithText("Arterielle Hypertonie").assertIsDisplayed()
        }
        shoot("missing") {
            page.waitUntil(8_000) { page.onAllNodesWithText("The file is no longer on this phone. Caboose still has its words.").fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
