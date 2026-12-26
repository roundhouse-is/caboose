package app.caboose.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasScrollToIndexAction
import android.Manifest
import android.app.Application
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Choreographer
import android.accessibilityservice.AccessibilityService
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.LiveService
import app.caboose.DoorBuild
import app.caboose.MainActivity
import app.caboose.agent.Catalog
import app.caboose.agent.Gates
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.agent.SearchHub
import app.caboose.agent.SearchSource
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.Memory
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.PersonLanguage
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.data.Settings
import app.caboose.documents.DocKind
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.mail.MailHub
import app.caboose.net.RhModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Whole-app screen audit at normal and largest text and display size, in light and dark.
 * With the `shots` instrumentation argument, every screen is saved as a full-screen PNG named
 * `<screen>-<light|dark>-<normal|largest>.png` in the app's external files folder.
 */
class AuditShotsTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val application get() = ctx.applicationContext as Application
    private val arg = InstrumentationRegistry.getArguments()
    private val shots = arg.getString("shots") != null
    private val onlyTag = arg.getString("auditTag")
    @Volatile private var current: ActivityScenario<MainActivity>? = null

    private fun awaitFrame() {
        val latch = CountDownLatch(1)
        val s = current ?: return
        runCatching { s.onActivity {
            Choreographer.getInstance().postFrameCallback {
                Choreographer.getInstance().postFrameCallback { latch.countDown() }
            }
        } }
        latch.await(5, TimeUnit.SECONDS)
    }

    private fun shell(cmd: String): String {
        val p = inst.uiAutomation.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(p).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun setSystem(fontScale: Float, density: Int, animationsOff: Boolean) {
        shell("settings put system font_scale $fontScale")
        if (density == 420) shell("wm density reset") else shell("wm density $density")
        shell("settings put global animator_duration_scale ${if (animationsOff) 0 else 1}")
        shell("settings put global window_animation_scale ${if (animationsOff) 0 else 1}")
        shell("settings put global transition_animation_scale ${if (animationsOff) 0 else 1}")
        waitFor("display settings $density/$fontScale") {
            val c = ctx.resources.configuration
            c.densityDpi == density && abs(c.fontScale - fontScale) < 0.05f
        }
    }

    private fun waitFor(what: String, timeout: Long = 10_000, check: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < end) {
            if (check()) return
            SystemClock.sleep(40)
        }
        error("Timed out waiting for $what")
    }

    private fun waitText(text: String, substring: Boolean = false, timeout: Long = 10_000) =
        rule.waitUntil(timeout) { rule.onAllNodesWithText(text, substring = substring, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }

    private fun waitDesc(desc: String, substring: Boolean = false, timeout: Long = 10_000) =
        rule.waitUntil(timeout) { rule.onAllNodesWithContentDescription(desc, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    private fun waitNoText(text: String, substring: Boolean = false, timeout: Long = 5_000) =
        rule.waitUntil(timeout) { rule.onAllNodesWithText(text, substring = substring, ignoreCase = true).fetchSemanticsNodes().isEmpty() }

    private fun waitNoDesc(desc: String, substring: Boolean = false, timeout: Long = 5_000) =
        rule.waitUntil(timeout) { rule.onAllNodesWithContentDescription(desc, substring = substring).fetchSemanticsNodes().isEmpty() }

    private fun dragList(up: Boolean) {
        val nodes = rule.onAllNodes(hasScrollAction()).fetchSemanticsNodes()
        if (nodes.isNotEmpty()) {
            val idx = nodes.indices.maxByOrNull { i -> val b = nodes[i].boundsInRoot; b.width * b.height }!!
            rule.onAllNodes(hasScrollAction())[idx].performTouchInput {
                val from = height * if (up) 0.72f else 0.28f
                val to = height * if (up) 0.28f else 0.72f
                swipe(Offset(centerX, from), Offset(centerX, to), durationMillis = 350)
            }
        } else rule.onRoot().performTouchInput {
            val from = height * if (up) 0.72f else 0.28f
            val to = height * if (up) 0.28f else 0.72f
            swipe(Offset(centerX, from), Offset(centerX, to), durationMillis = 350)
        }
        rule.waitForIdle()
    }

    private fun clickText(text: String, substring: Boolean = false) {
        waitText(text, substring)
        val n = rule.onAllNodesWithText(text, substring = substring, ignoreCase = true).onFirst()
        runCatching { n.performScrollTo() }
        n.performClick()
        rule.waitForIdle()
    }

    private fun tabNodes(label: String) = rule.onAllNodes(SemanticsMatcher("tab $label") { n ->
        val role = n.config.getOrNull(SemanticsProperties.Role)
        val desc = n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        role == Role.Tab && (desc == label || desc.startsWith("$label,") || desc.startsWith("$label "))
    })

    private fun waitTab(label: String, timeout: Long = 10_000) =
        rule.waitUntil(timeout) { tabNodes(label).fetchSemanticsNodes().isNotEmpty() }

    private fun clickTab(label: String) {
        waitTab(label)
        tabNodes(label).onFirst().performClick()
        rule.waitForIdle()
    }

    private fun clickDesc(desc: String, substring: Boolean = false) {
        waitDesc(desc, substring)
        val n = rule.onAllNodesWithContentDescription(desc, substring = substring).onFirst()
        runCatching { n.performScrollTo() }
        n.performClick()
        rule.waitForIdle()
    }

    private fun scrollToText(text: String, substring: Boolean = false) {
        waitText(text, substring)
        rule.onAllNodesWithText(text, substring = substring, ignoreCase = true).onFirst().performScrollTo()
        rule.waitForIdle()
    }

    private fun anyDisplayed(text: String, substring: Boolean = false): Boolean {
        val nodes = rule.onAllNodesWithText(text, substring = substring, ignoreCase = true)
        val count = nodes.fetchSemanticsNodes().size
        return (0 until count).any { i -> runCatching { nodes[i].assertIsDisplayed() }.isSuccess }
    }

    /** Drags the list of chats from its top until it shows the row. Today can fill the first screen. False when there is no such row. */
    private fun bring(row: SemanticsMatcher): Boolean {
        listToTop()
        repeat(12) {
            // The list makes rows ahead of the screen, which have no place yet, and the bar of tabs covers its foot.
            val shown = runCatching { rule.onAllNodes(row).onFirst().assertIsDisplayed() }.getOrNull()?.fetchSemanticsNode()?.boundsInRoot
            if (shown != null && shown.center.y < rule.onRoot().fetchSemanticsNode().boundsInRoot.height * 0.75f) return true
            dragList(up = true)
        }
        return false
    }

    private fun listToTop() {
        val nodes = rule.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes()
        val idx = nodes.indices.maxByOrNull { i -> val b = nodes[i].boundsInRoot; b.width * b.height } ?: return
        rule.onAllNodes(hasScrollToIndexAction())[idx].performScrollToIndex(0)
        rule.waitForIdle()
    }

    private fun scrollUpUntil(text: String, tries: Int = 8) {
        repeat(tries) {
            if (anyDisplayed(text, substring = true)) return
            dragList(up = true)
        }
    }

    private fun shot(name: String) {
        if (!shots) return
        rule.waitForIdle()
        awaitFrame()
        runCatching { inst.waitForIdleSync() }
        var b = inst.uiAutomation.takeScreenshot()
        var stable = 0
        val end = SystemClock.uptimeMillis() + 5_000
        while (stable < 3 && SystemClock.uptimeMillis() < end) {
            SystemClock.sleep(90)
            val next = inst.uiAutomation.takeScreenshot()
            if (next.sameAs(b)) stable++ else stable = 0
            b = next
        }
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }
            .resolve("$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Before fun permissions() {
        runCatching { shell("pm grant ${ctx.packageName} ${Manifest.permission.RECORD_AUDIO}") }
        runCatching { shell("wm dismiss-keyguard") }
    }

    @After fun restore() {
        ctx.stopService(Intent(ctx, LiveService::class.java))
        runCatching { setSystem(1f, 420, animationsOff = false) }
        // What stands under Today pushes the folders of the next test off its first screen.
        reset("system")
    }

    private fun reset(theme: String) = runBlocking {
        val db = AppDb.get(application)
        db.dao().let { d ->
            d.clearMessages(); d.clearConversations(); d.clearFiles(); d.clearMemories(); d.clearAutomations(); d.clearServers()
        }
        db.queue().allOnce().forEach { db.queue().delete(it.id) }
        db.reminders().clear()
        db.documents().clear()
        FolderDesk.dao(ctx).clear()
        FolderDesk.start.value = null
        MailHub.accounts(ctx).all.toList().forEach { MailHub.accounts(ctx).remove(it.id) }
        Gates.drop("seed-gate")
        Catalog.forget(ModelServer.FIRST)
        GatewayLink.all.value = emptyMap()
        SearchHub.reset()
        Prefs.get(ctx).update { Settings(theme = theme, saidIn = PersonLanguage.name(""), lastBackup = System.currentTimeMillis() - 7_200_000L, lastBackupSize = 1_480_000L, lastBackupTo = "Folder", lastBackupCounts = "8 chats, 4 memories, 2 automations") }
    }

    private fun silenceWav(): File {
        val pcm = ByteArray(16_000 * 2 * 2)
        val wav = app.caboose.audio.AudioStore.wav(pcm, 16_000)
        return File(ctx.filesDir, "audit-silence.wav").apply { writeBytes(wav) }
    }

    private fun seedCustom() = runBlocking {
        val db = AppDb.get(application)
        val dao = db.dao()
        val now = System.currentTimeMillis()
        val folders = FolderDesk.dao(ctx)
        val docs = db.documents()
        val today = LocalDate.now()

        suspend fun conversation(id: String, title: String, at: Long, q: String, a: String, steps: List<ToolStep> = emptyList()): Long {
            dao.upsert(Conversation(id = id, title = title, createdAt = at - 120_000L, updatedAt = at))
            dao.insert(Message(conversationId = id, role = "user", content = q, createdAt = at - 60_000L))
            return dao.insert(Message(conversationId = id, role = "assistant", content = a, createdAt = at, toolJson = SavedSteps.encode(steps)))
        }

        val sources = listOf(
            SearchSource("Winter timetable", "", "2026-12-02", "Parallel"),
            SearchSource("Sunday service changes", "", "", "Parallel"),
        )
        val step = ToolStep(
            id = "audit-step", name = "web.search", args = """{"query":"ferry Sunday timetable"}""",
            status = "done", result = "1. Winter timetable", ms = 420L, sources = sources,
        )
        conversation(
            "audit-ferry", "Ferry to Example Island", now + 180_000L,
            "When does the ferry leave on Sunday?",
            "On Sundays the ferry leaves at 9:15 and 16:40 from the north pier. Tickets are sold on board.",
            listOf(step),
        )
        conversation("audit-tax", "Tax letter from the city", now + 150_000L, "What does the letter want?", "It asks for last year's statement by 31 January. You can upload it in the city portal.")
        conversation("audit-boiler", "Boiler service quote", now - 86_400_000L, "Is 240 EUR fair?", "For a gas boiler with a flue check, quotes in your area mostly run from 180 to 260 EUR.")
        conversation("audit-pasta", "Pasta for six", now - 2 * 86_400_000L, "How much pasta for six?", "About 600 grams of dried pasta, or 800 grams if there are no starters.")
        conversation("audit-book", "Book club notes", now - 3 * 86_400_000L, "What did we pick?", "The next book is The Left Hand of Darkness, with the meeting on the last Thursday of January.")
        conversation("audit-dentist", "Dentist appointment", now - 4 * 86_400_000L, "Move my check-up?", "The next free morning is Tuesday 5 January at 08:30. The afternoon is full until February.")

        conversation("audit-health-chat", "Health papers", now - 2 * 86_400_000L, "What does the MRI report say?", "The report describes the right knee and asks your doctor to look at it with you.")
        conversation("audit-orders-chat", "Orders", now - 86_400_000L, "Where is order 2048?", "Order 2048 shipped with DPD and should arrive tomorrow.")

        suspend fun doc(chat: String, name: String, about: String, at: Long, text: String) {
            val id = docs.insert(Document(conversationId = chat, name = name, about = about, kind = DocKind.MARKDOWN, createdAt = at, updatedAt = at))
            docs.insert(DocVersion(documentId = id, number = 1, text = text, createdAt = at))
        }
        doc("audit-health-chat", "MRI report 2 December", "Right knee, findings as written", now - 2 * 86_400_000L, "# MRI report\n\nRight knee, 2 December.\n\n- Findings as written by the radiology practice\n- Bring this to the appointment")
        doc("audit-health-chat", "Repeat prescription", "Ramipril 5 mg, one pack", now - 3 * 86_400_000L, "# Repeat prescription\n\nRamipril 5 mg.\n\nOrder by 6 January from the practice.")
        doc("audit-orders-chat", "Order 2048 confirmation", "Shipped with DPD", now - 86_400_000L, "# Order 2048\n\nShipped with DPD.\n\nTracking 01234567890123.\n\nReturn by 8 January.")
        doc("audit-orders-chat", "Return label", "Lamp return, order 3110", now - 5 * 86_400_000L, "# Return label\n\nOrder 3110.\n\nDrop at a parcel shop by 20 December.")

        dao.insert(Memory(text = "Prefers window seats on trains", source = "learned", pinned = true, createdAt = now - 86_400_000L))
        dao.insert(Memory(text = "Allergic to penicillin", source = "you", createdAt = now - 2 * 86_400_000L))
        dao.insert(Memory(text = "Repeat prescription due on 6 January", source = "learned", createdAt = now - 3 * 86_400_000L))
        dao.insert(Memory(text = "Does not eat shellfish", source = "you", createdAt = now - 5 * 86_400_000L))

        val health = folders.insert(
            Folder(name = "Your health", state = Folder.KEPT, createdAt = now + 20_000L, checkedAt = now, seenAt = Long.MAX_VALUE / 2,
                said = "Repeat order of Ramipril due 6 January; MRI report of 2 December read and explained in a chat."),
        )
        val hMailId = folders.insertMail(
            FolderMail(folderId = health, account = "1", box = "INBOX", uid = 501, sender = "practice.example", senderName = "Harbour Practice",
                subject = "Repeat prescription for Ramipril", at = now - 86_400_000L,
                text = "Your repeat prescription for Ramipril 5 mg is ready to order. Please order by 6 January.", number = "RX-4471",
                place = FolderMail.IN, fits = "yes", readAt = now - 86_390_000L, filesAt = now - 86_390_000L),
        )
        val hPaperId = folders.insertMail(
            FolderMail(folderId = health, account = "", box = "", uid = 502, sender = "", subject = "MRI report 2 December.pdf",
                at = now - 2 * 86_400_000L, text = "Right knee MRI report. Findings as written by the radiology practice. Please discuss them with your doctor.",
                paper = FolderMail.DOC, place = FolderMail.IN, fits = "yes", readAt = now - 172_700_000L, filesAt = now - 172_700_000L),
        )
        folders.insertEntries(listOf(
            FolderEntry(folderId = health, kind = "step", words = "Order the repeat prescription for Ramipril", who = "person",
                due = today.plusDays(2).toString(), quote = "Please order by 6 January.", source = FolderEntry.MAIL, sourceId = hMailId, at = now - 86_400_000L),
            FolderEntry(folderId = health, kind = "appointment", words = "MRI at St Anne's", value = today.plusDays(4).toString() + "T09:30",
                quote = "MRI appointment at St Anne's.", source = FolderEntry.MAIL, sourceId = hPaperId, at = now - 172_800_000L),
            FolderEntry(folderId = health, kind = "number", label = "insurance", words = "Health insurance", value = "AOK-4471 902",
                quote = "Insurance number AOK-4471 902.", source = FolderEntry.MAIL, sourceId = hMailId, at = now - 86_400_000L),
            FolderEntry(folderId = health, kind = "person", label = "doctor", words = "Dr Weber", value = "Practice line 030 555 0142",
                quote = "Ask for Dr Weber at the practice.", source = FolderEntry.MAIL, sourceId = hMailId, at = now - 86_400_000L),
        ))

        val orders = folders.insert(
            Folder(name = "Shopping orders", state = Folder.KEPT, createdAt = now + 10_000L, checkedAt = now, seenAt = Long.MAX_VALUE / 2,
                said = "Order 2048 shipped with DPD; return window closes 8 January. The lamp order 3110 was delivered."),
        )
        val oMailId = folders.insertMail(
            FolderMail(folderId = orders, account = "1", box = "INBOX", uid = 601, sender = "shop.example", senderName = "Harbour Goods",
                subject = "Your order 2048 has shipped", at = now - 40_000_000L,
                text = "Order 2048 has shipped with DPD. Tracking number 01234567890123. Total paid 79.00 EUR. Return by 8 January.",
                number = "2048", place = FolderMail.IN, fits = "yes", readAt = now - 39_900_000L, filesAt = now - 39_900_000L),
        )
        val oMail2 = folders.insertMail(
            FolderMail(folderId = orders, account = "1", box = "INBOX", uid = 602, sender = "shop.example", senderName = "Harbour Goods",
                subject = "Your order 3110 was delivered", at = now - 4 * 86_400_000L,
                text = "Order 3110 was delivered on Tuesday. The desk lamp is in the parcel locker.", number = "3110",
                place = FolderMail.IN, fits = "yes", readAt = now - 345_500_000L, filesAt = now - 345_500_000L),
        )
        folders.insertEntries(listOf(
            FolderEntry(folderId = orders, kind = "number", label = "order", words = "Order 2048", value = "2048",
                quote = "Order 2048 has shipped with DPD.", source = FolderEntry.MAIL, sourceId = oMailId, at = now - 40_000_000L),
            FolderEntry(folderId = orders, kind = "number", label = "tracking", words = "DPD tracking", value = "01234567890123",
                quote = "Tracking number 01234567890123.", source = FolderEntry.MAIL, sourceId = oMailId, at = now - 40_000_000L),
            FolderEntry(folderId = orders, kind = "money", label = "paid", words = "Order 2048", value = "79.00 EUR",
                quote = "Total paid 79.00 EUR.", source = FolderEntry.MAIL, sourceId = oMailId, at = now - 40_000_000L),
            FolderEntry(folderId = orders, kind = "step", words = "Check the return window for order 2048", who = "person",
                due = today.plusDays(7).toString(), quote = "Return by 8 January.", source = FolderEntry.MAIL, sourceId = oMailId, at = now - 40_000_000L),
            FolderEntry(folderId = orders, kind = "number", label = "order", words = "Order 3110", value = "3110",
                quote = "Order 3110 was delivered on Tuesday.", source = FolderEntry.MAIL, sourceId = oMail2, at = now - 345_600_000L),
        ))

        Prefs.get(ctx).update {
            it.copy(
                onboarded = true,
                chatUsed = mapOf(
                    "audit-ferry" to now + 180_000L, "audit-tax" to now + 150_000L,
                    "seed-laptop" to now, "seed-run-morning" to now - 3_600_000L, "seed-water" to now - 86_400_000L,
                    "audit-boiler" to now - 86_400_000L, "audit-pasta" to now - 2 * 86_400_000L,
                    "audit-book" to now - 3 * 86_400_000L, "audit-dentist" to now - 4 * 86_400_000L,
                ),
            )
        }
    }

    private fun addVoiceModels() = runBlocking {
        val list = Catalog.lists.value[ModelServer.FIRST] ?: SavedList()
        val extra = listOf(
            RhModel("transcribe", "audio", "Transcribe", alias = false, tools = false),
            RhModel("speaks", "speech", "Speaks", alias = false, tools = false),
        )
        Catalog.put(ModelServer.FIRST, list.copy(models = list.models + extra, state = ListState.Full), keep = false)
    }

    private fun launch(vararg extras: Pair<String, String>): ActivityScenario<MainActivity> {
        val i = Intent().setClassName(ctx, DoorBuild.DOOR).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        extras.forEach { (k, v) -> i.putExtra(k, v) }
        val s = ActivityScenario.launch<MainActivity>(i)
        current = s
        waitFor("window focus") {
            var on = false
            runCatching { s.onActivity { a -> on = a.hasWindowFocus() && a.window.decorView.isShown } }
            on
        }
        return s
    }

    private fun tour(theme: String, size: String, fontScale: Float, density: Int) {
        val tag = "$theme-$size"
        if (onlyTag != null && onlyTag != tag) return
        setSystem(fontScale, density, animationsOff = true)
        val big = fontScale > 1.3f
        try {
            reset(theme)
            seedCustom()
            val mute = silenceWav()
            launch("seed_actions" to "demo", "seed_connections" to "demo", "mic_wav" to mute.name).use {
                waitFor("connection fixtures") { Catalog.lists.value[ModelServer.FIRST]?.models?.size == 42 }
                addVoiceModels()
                Prefs.get(ctx).update { it.choose(ModelJob.Chat, "model-1") }
                GatewayLink.set(ModelServer.FIRST, app.caboose.ui.Link.Ok, "45 models")
                if (!big) waitTab("Live")
                waitText("CHATS")
                // At large text New chat is in the list's menu.
                if (big) clickDesc("More for Chats")
                clickText("New chat")
                waitText("What are we working on?")
                shot("chat-empty-$tag")

                if (big) {
                    clickDesc("More for this chat")
                    clickText("New temporary chat")
                } else {
                    rule.onAllNodesWithContentDescription("New chat").onFirst().performTouchInput { longClick() }
                }
                waitText("Nothing is saved", substring = true)
                shot("temporary-chat-$tag")

                clickDesc("Back to chats")
                waitText("CHATS")
                waitNoDesc("Back to chats")
                shot("chats-$tag")

                tabNodes("Chats").onFirst().performTouchInput { longClick() }
                waitText("RECENT CHATS")
                shot("recent-chats-$tag")
                clickText("All chats")
                waitNoText("RECENT CHATS")
                waitText("CHATS")

                bring(hasContentDescription("Your health", substring = true))
                clickDesc("Your health", substring = true)
                // The box at the foot of a folder page is where Ask about this was.
                waitText("Message")
                waitNoText("CHATS")
                shot("folder-$tag")
                clickDesc("Back")
                waitText("CHATS")
                waitNoText("Message")

                // At large text the shelf keeps the first folders; the rest are under All folders.
                val viaAll = !bring(hasContentDescription("Shopping orders", substring = true))
                if (viaAll) { bring(hasText("All folders", substring = true)); clickText("All folders", substring = true) }
                clickDesc("Shopping orders", substring = true)
                waitText("Message")
                waitNoText("CHATS")
                shot("folder-orders-$tag")
                clickDesc("Back")
                if (viaAll) { waitNoText("Message"); clickDesc("Back") }
                waitText("CHATS")
                waitNoText("Message")

                scrollUpUntil("Ferry to Example Island")
                clickText("Ferry to Example Island")
                waitText("ferry leaves at 9:15", substring = true)
                shot("chat-$tag")
                clickDesc("Back to chats")
                waitText("CHATS")
                waitNoDesc("Back to chats")

                // The list is still scrolled down to the chat; Memory is at its top.
                listToTop()
                clickText("About me")
                rule.waitUntil(10_000) { rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("More for About me")).fetchSemanticsNodes().isNotEmpty() }
                waitNoText("CHATS")
                shot("memory-$tag")
                clickDesc("Back")
                waitText("CHATS")
                listToTop()
                clickText("Files")
                waitText("DOCUMENTS", substring = true)
                shot("files-$tag")
                clickDesc("Back")
                waitText("CHATS")

                clickTab("Timetable")
                waitText("WAITING FOR YOU")
                waitNoText("LIBRARY")
                waitText("Send a mail to Kestrel", substring = true)
                shot("your-turn-$tag")
                scrollToText("RUNS")
                dragList(up = true)
                shot("timetable-$tag")

                clickTab("Chats")
                waitText("CHATS")
                if (big) { clickDesc("More for Chats"); clickText("Settings") } else clickDesc("Settings")
                waitText("SETTINGS")
                waitNoText("CHATS")
                shot("settings-$tag")
                clickText("Connections")
                waitText("Other services", substring = true)
                waitNoText("SETTINGS")
                shot("connections-$tag")
                clickDesc("Back")
                waitText("SETTINGS")
                clickText("What Caboose may do")
                waitText("AUTO MODE", substring = true)
                shot("tools-$tag")
                clickDesc("Back")
                waitText("SETTINGS")
                clickDesc("Back")
                waitText("CHATS")

                GatewayLink.set(ModelServer.FIRST, app.caboose.ui.Link.Ok, "45 models")
                clickTab("Live")
                waitText("Say something")
                waitDesc("End live session")
                waitNoText("Other services")
                shot("live-$tag")
                runCatching { rule.onNodeWithContentDescription("End live session").performClick(); rule.waitForIdle() }
            }

            reset(theme)
            Prefs.get(ctx).update { it.copy(onboarded = true) }
            launch("seed_selfhelp" to "change", "selfhelp_theme" to theme).use {
                waitText("Use the built-in search instead of Kagi?", substring = true)
                GatewayLink.set(ModelServer.FIRST, app.caboose.ui.Link.Ok, "1 model")
                rule.waitForIdle()
                shot("approval-$tag")
            }

            reset(theme)
            launch().use {
                waitText("Get started")
                shot("onboarding-$tag")
            }
        } catch (e: Throwable) {
            throw e
        } finally {
            ctx.stopService(Intent(ctx, LiveService::class.java))
            runCatching { setSystem(1f, 420, animationsOff = false) }
        }
    }

    @Test fun lightNormal() = tour("light", "normal", 1f, 420)
    @Test fun darkNormal() = tour("dark", "normal", 1f, 420)
    @Test fun lightLargest() = tour("light", "largest", 2f, 630)
    @Test fun darkLargest() = tour("dark", "largest", 2f, 630)
}
