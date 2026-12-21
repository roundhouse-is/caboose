package app.caboose.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.scan.Reader
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** **Add a medicine** from a picture, with a seeded picture and a reader that answers at once. Invented medicines only. */
class HealthPhotoUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var id = 0L
    private var theme by mutableStateOf("light")
    private var scale by mutableFloatStateOf(1f)

    private val words = "Praxis Dr. Mira Feldkamp\nRezept vom 02.12.2026\nVelomir 2,5 mg N2 50 St. 1-0-1\nSortalin 20 mg N1 20 St. 0-0-1\nDr. Mira Feldkamp"
    private val said = """{"letter_date":"2026-12-02","date_quote":"Rezept vom 02.12.2026","prescriber":"Dr. Mira Feldkamp","medicines":[
        {"name":"Velomir","strength":"2,5 mg","dose_words":"1-0-1","per_day":"2","pack":"50","quote":"Velomir 2,5 mg N2 50 St. 1-0-1"},
        {"name":"Sortalin","strength":"20 mg","dose_words":"0-0-1","per_day":"1","pack":"20","quote":"Sortalin 20 mg N1 20 St. 0-0-1"}]}"""

    /** Keeps the picture as the real reader does, and reads it as a server would, with the phone reading 25 mg where the server read 2,5 mg. */
    private val fake = FolderDesk.MedReader { c, fid, how, uri, name ->
        val before = dao.mailsOnce(fid).map { it.id }.toSet()
        FolderFiles.add(c, fid, how, listOf(uri), name)
        val p = dao.mailsOnce(fid).first { it.id !in before && it.isPaper }
        dao.setWords(p.id, words, System.currentTimeMillis(), Reader.SERVER)
        val read = HealthCheck.of(words, said, LocalDate.now())!!
        dao.insertEntries(HealthPhoto.medicines(read, fid, p.id, p.at, words.replace("2,5 mg", "25 mg")))
        p.id
    }

    @Before fun clean(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.US)
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.medRead.value = emptyMap()
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "system", lockOn = true) }
        AppLock.unlock(ctx)
        val now = System.currentTimeMillis()
        id = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
    }

    @After fun tidy(): Unit = runBlocking<Unit> {
        dao.clear(); FolderDesk.medRead.value = emptyMap()
    }

    /** A picture of a prescription, made on the spot. */
    private fun picture(): Uri {
        val b = Bitmap.createBitmap(900, 600, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(Color.WHITE)
            val p = Paint().apply { color = Color.BLACK; textSize = 36f; isAntiAlias = true }
            words.lines().forEachIndexed { i, l -> drawText(l, 40f, 80f + i * 60f, p) }
        }
        val f = File(ctx.cacheDir, "rezept-${System.nanoTime()}.jpg")
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        b.recycle()
        return Uri.fromFile(f)
    }

    private fun host(picked: Uri?) = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
            CabooseTheme(theme) {
                val mails by remember { dao.mails(id) }.collectAsState(emptyList())
                val entries by remember { dao.entries(id) }.collectAsState(emptyList())
                val state = remember(mails, entries) { FolderState(mails, entries) }
                MedicineAddFlow(id, state, LocalDate.now(), onType = {}, onClose = {}, onFault = {}, onSaved = {}, picked = picked, reader = fake)
            }
        }
    }

    private fun capture(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Light at the normal text size, then dark at the largest. */
    private fun both(label: String, ready: () -> Unit) {
        for ((th, sc, tag) in listOf(Triple("light", 1f, "normal"), Triple("dark", 2f, "largest"))) {
            page.runOnIdle { theme = th; scale = sc }
            ready(); capture("$label-$th-$tag")
        }
    }

    @Test fun aPrescriptionIsReadIntoOneFormPerMedicineAndSaved() {
        host(picture())
        page.waitUntil(10_000) { page.onAllNodesWithText(HealthWords.MED_REVIEW).fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { page.onAllNodesWithText("Sortalin").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Velomir").assertExists()
        // The server read 2,5 mg and the phone 25 mg: the field is empty and says why.
        page.onNodeWithText(HealthWords.medCheck("2,5 mg")).performScrollTo().assertIsDisplayed()
        page.onAllNodesWithText("Dr. Mira Feldkamp").assertCountEquals(2)
        page.onAllNodesWithContentDescription(HealthWords.MED_STRENGTH)[0].performTextReplacement("2.5 mg")
        page.onNodeWithText(HealthWords.saveMedicines(2)).performClick()
        page.waitUntil(10_000) { runBlocking { dao.entriesOnce(id).filter { it.kind == "medicine" }.let { l -> l.size == 2 && l.all { it.sure && it.doubt.isEmpty() } } } }
        val meds = runBlocking { dao.entriesOnce(id).filter { it.kind == "medicine" }.associateBy { it.value } }
        assertEquals("2.5 mg", meds.getValue("Velomir").words)
        assertEquals("50", HealthOrders.parseInfo(meds.getValue("Velomir")).pack)
        assertEquals("Dr. Mira Feldkamp", HealthOrders.parseInfo(meds.getValue("Sortalin")).prescriber)
        assertTrue(HealthOrders.parseInfo(meds.getValue("Velomir")).unsure.isEmpty())
        // The picture stays with them as a paper of the folder.
        assertTrue(runBlocking { dao.mailsOnce(id).single { it.isPaper }.id == meds.getValue("Velomir").sourceId })
    }

    @Test fun shotsOfTheChoiceAndTheReview() {
        if (!shots) return
        var picked by mutableStateOf<Uri?>(null)
        var key by mutableIntStateOf(0)
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    val mails by remember { dao.mails(id) }.collectAsState(emptyList())
                    val entries by remember { dao.entries(id) }.collectAsState(emptyList())
                    val state = remember(mails, entries) { FolderState(mails, entries) }
                    key(key) { MedicineAddFlow(id, state, LocalDate.now(), onType = {}, onClose = {}, onFault = {}, onSaved = {}, picked = picked, reader = fake) }
                }
            }
        }
        both("med-choice") { page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.MED_TYPE).fetchSemanticsNodes().isNotEmpty() } }
        val u = picture()
        page.runOnIdle { theme = "light"; scale = 1f; picked = u; key++ }
        page.waitUntil(10_000) { page.onAllNodesWithText("Sortalin").fetchSemanticsNodes().isNotEmpty() }
        both("med-review") { page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.MED_REVIEW).fetchSemanticsNodes().isNotEmpty() } }
    }
}
