package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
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
                page.onNodeWithText(HealthWords.START_BUTTON).performScrollTo().assertIsDisplayed()
                capture("someone-whose-light-largest-end")
            }
        }) {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.WHOSE_HEALTH, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("someone-order", after = { th, tag ->
            if (th == "light" && tag == "largest") {
                page.onNodeWithText(HealthWords.I_ORDERED).performScrollTo().assertIsDisplayed()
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
}
