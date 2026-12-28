package app.caboose.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.documents.DocKind
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** The folder of a visit, the card that starts one from a message with a picture, and the row of switches over the text box. */
class VisitDayUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = System.currentTimeMillis(); private val dao get() = AppDb.get(app).dao()
    private val theme = mutableStateOf("light"); private val scale = mutableFloatStateOf(1f)

    @After fun tidy() = runBlocking {
        dao.clearMessages(); dao.clearConversations(); FolderDesk.dao(ctx).clear(); Prefs.get(app).update { it.copy(autoMode = false) }
    }
    private fun shot(name: String, ready: () -> Unit = {}) {
        if (!shots) return
        for ((t, s, tag) in listOf(Triple("light", 1f, "light-normal"), Triple("dark", 2f, "dark-largest"))) {
            page.runOnIdle { theme.value = t; scale.floatValue = s }; page.waitForIdle(); ready(); page.waitForIdle()
            val b = page.onRoot().captureToImage().asAndroidBitmap()
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$name-$tag.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        page.runOnIdle { theme.value = "light"; scale.floatValue = 1f }; page.waitForIdle()
    }
    @androidx.compose.runtime.Composable private fun Looks(of: @androidx.compose.runtime.Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale.floatValue)) { key(theme.value) { CabooseTheme(theme.value) { Box(Modifier.fillMaxSize()) { of() } } } }
    }
    private fun chat(): ChatVm {
        lateinit var vmApp: AppVm; lateinit var vm: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vm = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent { Looks { ChatScreen(vm, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } }
        page.runOnIdle { vm.open("c1") }; return vm
    }

    /** Red while the switch and the way down floated over the page and hid a button of the answer. */
    @Test fun theRowOverTheTextBoxCoversNothingOfThePage() {
        runBlocking {
            Prefs.get(app).update { it.copy(autoMode = true) }
            dao.upsert(Conversation("c1", "Tom's visit", now, now))
            dao.insert(Message(conversationId = "c1", role = "user", content = "What can we do with Tom in Bremen?", createdAt = now))
            dao.insert(Message(conversationId = "c1", role = "assistant", content = (1..40).joinToString("\n\n") { "Idea $it: walk along the river and through the old town, and stop for a warm drink on the way back to the tram." }, createdAt = now + 1))
        }
        chat(); page.waitUntil(5_000) { page.onAllNodesWithContentDescription("Auto mode").fetchSemanticsNodes().isNotEmpty() }
        page.onNode(hasScrollToIndexAction()).performTouchInput { swipeDown() }; page.waitForIdle()
        for ((s, name) in listOf(1f to "normal", 2f to "largest")) {
            page.runOnIdle { scale.floatValue = s }; page.waitForIdle()
            val pill = page.onNodeWithContentDescription("Auto mode").fetchSemanticsNode().boundsInRoot; val down = page.onNodeWithContentDescription("To the newest message").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("$name: $pill and $down stand beside each other", pill.right <= down.left && pill.top < down.bottom && down.top < pill.bottom)
            val b = page.onRoot().captureToImage().asAndroidBitmap()
            for (y in listOf(minOf(pill.top, down.top), pill.center.y, maxOf(pill.bottom, down.bottom) - 1)) {
                val seen = (pill.right.toInt() + 12 until down.left.toInt() - 12).map { b.getPixel(it, y.toInt()) }.toSet()
                assertEquals("$name: no words stand between them at $y", 1, seen.size)
            }
        }
        shot("chat-foot")
    }

    @Test fun thePageOfTheVisitShowsItsDays() {
        val zone = ZoneId.systemDefault(); val day = LocalDate.now(zone).plusDays(28); fun ms(d: LocalDate) = d.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()
        val id = runBlocking {
            val folders = FolderDesk.dao(ctx); val id = folders.insert(Folder(name = "Visit of Tom", state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now))
            val sent = ms(LocalDate.now(zone).minusDays(1)); fun mail(uid: Long, subject: String) = FolderMail(folderId = id, account = "1", box = "all", uid = uid, sender = "tom@post.example", senderName = "Tom Berg", subject = subject, at = sent, text = "Invitation", place = FolderMail.IN, readAt = now)
            val a = folders.insertMail(mail(1, "Accepted: Tom visiting")); val b = folders.insertMail(mail(2, "Invitation: Picking up Tom"))
            folders.insertEntries(listOf(FolderEntry(folderId = id, kind = "appointment", label = Invites.LABEL, words = "Tom visiting", value = "$day", due = "${day.plusDays(3)}", quote = "", sourceId = a, at = sent),
                FolderEntry(folderId = id, kind = "appointment", label = Invites.LABEL, words = "Picking up Tom", value = "${day}T21:00", quote = "", sourceId = b, at = sent)))
            folders.setSaid(id, Folder.NONE); id
        }
        page.setContent { Looks { FolderPage(id) {} } }
        page.waitUntil(5_000) { page.onAllNodesWithText("Tom visiting:", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("folder")
    }

    @Test fun thePictureGoesInWithKeep() {
        val pic = File(ctx.cacheDir, "visit-day.jpg")
        Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(android.graphics.Color.rgb(40, 120, 120)) }.let { b -> pic.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        val f = runBlocking {
            val folders = FolderDesk.dao(ctx); val id = folders.insert(Folder(name = "Visit of Tom", state = Folder.OFFER, createdAt = now, checkedAt = now))
            folders.insertMail(FolderMail(folderId = id, account = "1", box = "all", uid = 1, sender = "tom@post.example", senderName = "Tom Berg", subject = "The guest room", at = now, text = "See you.", place = FolderMail.IN))
            val f = folders.one(id)!!; dao.upsert(Conversation("c1", "Tom's visit", now, now))
            dao.insert(Message(conversationId = "c1", role = "user", content = "Start a folder for Tom's visit. This is his boarding pass.", kind = "image", mediaPath = pic.path, createdAt = now))
            dao.insert(Message(conversationId = "c1", role = "system", kind = FolderTool.KIND, content = FolderTool.card(f), createdAt = now + 1)); f
        }
        try {
            chat(); page.waitUntil(5_000) { page.onAllNodesWithText("The picture you sent goes in too.").fetchSemanticsNodes().isNotEmpty() }
            shot("offer") { repeat(4) { page.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() } } }
            page.onNodeWithText("Keep this folder").performScrollTo().performClick()
            page.waitUntil(15_000) { runBlocking { FolderDesk.dao(ctx).mailsOnce(f.id) }.any { it.isPaper } }
        } finally { pic.delete() }
    }

    /** The expressions of a phone are not those of the tests on a computer. */
    @Test fun thePhoneReadsTheDayOfACalendarMail() {
        val zone = ZoneId.of("Europe/Berlin"); val m = FolderMail(account = "1", box = "all", uid = 1, sender = "tom@post.example", text = "", subject = "Invitation: Picking up Tom @ Tue 9 Feb 2027 9pm - 10pm (CET) (me@post.example)", at = java.time.OffsetDateTime.parse("2027-01-11T10:00:00Z").toInstant().toEpochMilli())
        assertEquals("2027-02-09T21:00", Invites.of(m, zone)?.start)
    }

    /**
     * Red while only a picture that the model called photo, picture, receipt or image was found, and while a document of another chat with that
     * word in its name went before the picture that was just sent.
     */
    @Test fun aPictureOfTheChatGoesIntoTheFolderByTheTool() {
        val pic = File(ctx.cacheDir, "visit-day-2.jpg")
        Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(android.graphics.Color.rgb(120, 60, 40)) }.let { b -> pic.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
        val docs = AppDb.get(ctx).documents(); val old = ArrayList<Long>()
        try {
            runBlocking {
                dao.upsert(Conversation("c0", "Old", now - 1, now - 1)); dao.upsert(Conversation("c1", "Tom's visit", now, now))
                for (n in listOf("Old picture list", "Boarding pass Oslo")) old += docs.insert(Document(conversationId = "c0", name = n, kind = DocKind.MARKDOWN, createdAt = now - 1, updatedAt = now - 1)).also { docs.insert(DocVersion(documentId = it, number = 1, text = "Rent the frames.", createdAt = now - 1)) }
                dao.insert(Message(conversationId = "c1", role = "user", content = "Tom's boarding pass", kind = "image", mediaPath = pic.path, createdAt = now))
            }
            for ((paper, title) in listOf("boarding pass" to "boarding pass", "picture" to null)) {
                val (said, mails) = runBlocking {
                    val folders = FolderDesk.dao(ctx); folders.clear(); val id = folders.insert(Folder(name = "Visit of Tom", state = Folder.KEPT, createdAt = now, checkedAt = now))
                    val env = ToolEnv(app, AppDb.get(app), Prefs.get(app), {}, chat = "c1", call = "p1")
                    FolderTool.def.run(kotlinx.serialization.json.buildJsonObject { for ((k, v) in listOf("action" to "add", "name" to "Visit of Tom", "paper" to paper)) put(k, kotlinx.serialization.json.JsonPrimitive(v)) }, env) to folders.mailsOnce(id)
                }
                assertTrue(said, said.startsWith("Added to")); assertTrue("$paper: ${mails.map { it.subject }}", mails.size == 1 && mails[0].file != 0L && "Old" !in mails[0].subject && "Oslo" !in mails[0].subject)
                if (title != null) assertEquals(title, mails[0].subject)
            }
        } finally { pic.delete(); runBlocking { old.forEach { docs.delete(it) } } }
    }
}
