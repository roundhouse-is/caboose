package app.caboose.ui

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.actions.ActionBoard
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.agent.SearchLine
import app.caboose.agent.SearchSource
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import kotlinx.coroutines.CompletableDeferred
import app.caboose.data.Automation
import app.caboose.data.Conversation
import app.caboose.data.DocItem
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.PersonLanguage
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.documents.DocKind
import app.caboose.net.RhModel
import app.caboose.surfaces.Repeat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/** Largest text on a small phone (about 274 dp wide) keeps words whole and content in view. */
class LargeTextUiTest {
    @get:Rule val rule = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application

    @Before fun clean() = runBlocking {
        val db = AppDb.get(app)
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearAutomations(); d.clearServers() }
        db.documents().clear()
        FolderDesk.dao(ctx).clear()
        Catalog.forget(ModelServer.FIRST)
        Prefs.get(ctx).update { Settings(theme = "light", onboarded = true, chatSeen = emptyMap(), chatUsed = emptyMap(), saidIn = PersonLanguage.name("")) }
    }

    @After fun tidy() = runBlocking {
        val db = AppDb.get(app)
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.clearAutomations(); d.clearServers() }
        db.documents().clear()
        FolderDesk.dao(ctx).clear()
        Catalog.forget(ModelServer.FIRST)
        Prefs.get(ctx).update { Settings(theme = "light") }
    }

    private fun narrow(scale: Float = 2f, width: Dp = 274.dp, height: Dp = Dp.Unspecified, content: @Composable () -> Unit) {
        rule.setContent {
            val d = LocalDensity.current
            val conf = LocalConfiguration.current
            val c = Configuration(conf).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme("light") {
                    Box(Modifier.width(width).then(if (height == Dp.Unspecified) Modifier else Modifier.height(height))) { content() }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun layoutOf(text: String, substring: Boolean = false, useUnmergedTree: Boolean = false): TextLayoutResult {
        val nodes = rule.onAllNodesWithText(text, substring = substring, useUnmergedTree = useUnmergedTree)
        val count = nodes.fetchSemanticsNodes().size
        assertTrue("no node with text: $text", count > 0)
        return layoutOfNode(nodes[0].fetchSemanticsNode(), text, substring)
    }

    private fun layoutOfNode(node: SemanticsNode, expected: String = "", substring: Boolean = false): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        val ok = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out) == true
        assertTrue("no text layout", ok && out.isNotEmpty())
        if (expected.isEmpty()) return out.first()
        return out.firstOrNull { r -> val t = r.layoutInput.text.text; if (substring) expected in t else t == expected }
            ?: out.firstOrNull { r -> val t = r.layoutInput.text.text; if (substring) t.contains(expected) else t == expected }
            ?: out.first()
    }

    private fun assertNoMidWordBreak(layout: TextLayoutResult, label: String) {
        val s = layout.layoutInput.text.text
        for (i in 0 until layout.lineCount - 1) {
            val lineStart = layout.getLineStart(i)
            val lineEnd = layout.getLineEnd(i)
            val nextStart = layout.getLineStart(i + 1)
            val nextEnd = layout.getLineEnd(i + 1)
            val a = s.substring(lineStart, lineEnd)
            val b = s.substring(nextStart, nextEnd)
            val last = lineStart + a.trimEnd().length - 1
            val first = nextStart + (b.length - b.trimStart().length)
            if (last >= 0 && first < s.length && first == last + 1 && s[last].isLetterOrDigit() && s[first].isLetterOrDigit()) {
                fail("$label breaks a word between '${a.trimEnd()}' and '${b.trimStart()}'")
            }
        }
    }

    private fun docEntry(id: Long, name: String, about: String) =
        LibraryEntry(DocItem(id, "c1", name, about, 1_000L - id, 1_000L - id, "Orders"), null, "Orders")

    private fun actions() = LibraryActions({}, {}, {}, {}, {})

    @Test fun headingAndActionStackWithoutBreakingWords() {
        val entries = (1..4).map { docEntry(it.toLong(), "Order ${2040 + it} confirmation", "Shipped with DPD") }
        narrow(height = 600.dp) {
            LibraryFiles(entries, null, actions(), Modifier.fillMaxSize()) {}
        }
        val heading = rule.onNodeWithText("DOCUMENTS · 4").fetchSemanticsNode()
        assertNoMidWordBreak(layoutOfNode(heading, "DOCUMENTS · 4"), "DOCUMENTS · 4")
        val select = rule.onNodeWithText("Select").fetchSemanticsNode()
        assertTrue("Select stands under the heading", select.boundsInRoot.top >= heading.boundsInRoot.bottom - 1f)
    }

    @Test fun folderShelfHeadingAndDateFitAtLargestText() = runBlocking {
        val dao = FolderDesk.dao(ctx)
        val id = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = 10L, checkedAt = 10L, seenAt = Long.MAX_VALUE / 2))
        dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", words = "Order the repeat prescription for Ramipril", who = "person",
            due = LocalDate.now().plusDays(2).toString(), quote = "Please order by then.", source = FolderEntry.ADDED, sourceId = 0, at = 10L)))
        narrow(height = 900.dp) { FolderShelf(home = true, modifier = Modifier.fillMaxSize()) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("FOLDERS").fetchSemanticsNodes().isNotEmpty() && rule.onAllNodesWithContentDescription("Your turn", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val heading = rule.onNodeWithText("FOLDERS").fetchSemanticsNode()
        assertNoMidWordBreak(layoutOfNode(heading, "FOLDERS"), "FOLDERS")
        val action = rule.onNodeWithText("New folder").fetchSemanticsNode()
        assertTrue("New folder stands under FOLDERS", action.boundsInRoot.top >= heading.boundsInRoot.bottom - 1f)
    }

    @Test fun documentRowGivesTheTextTheWidthAtLargestText() {
        val entry = docEntry(1, "Order 2048 confirmation", "Shipped with DPD")
        narrow(width = 242.dp) {
            Box(Modifier.fillMaxWidth().testTag("row")) { LibraryRow(entry, chosen = null, act = actions()) }
        }
        val row = rule.onNodeWithTag("row").fetchSemanticsNode()
        val title = rule.onNodeWithText("Order 2048 confirmation").fetchSemanticsNode()
        assertNoMidWordBreak(layoutOfNode(title, "Order 2048 confirmation"), "Order 2048 confirmation")
        val density = ctx.resources.displayMetrics.density
        assertTrue("the title starts at the edge, under the icon", title.boundsInRoot.left - row.boundsInRoot.left < 8f * density)
    }

    @Test fun listRowWithIconAndMenuGivesTheDateTheWidth() {
        narrow(width = 162.dp) {
            IconListRow(Ic.Library, Modifier.fillMaxWidth(), trailingReserve = 0.dp) {
                Text("Your health", style = T.bold, color = C.text)
                Text("Your turn, by Sunday 20 December 2026", style = T.small, color = C.text2)
            }
        }
        val date = rule.onNodeWithText("Your turn, by Sunday 20 December 2026").fetchSemanticsNode()
        assertNoMidWordBreak(layoutOfNode(date, "Your turn, by Sunday 20 December 2026"), "folder date")
    }

    @Test fun composerPlaceholderIsMessageOnOneLine(): Unit = runBlocking {
        val db = AppDb.get(app)
        db.dao().upsert(Conversation("placeholder", "Ferry to Example Island", 1L, 2L))
        db.dao().insert(Message(conversationId = "placeholder", role = "user", content = "When does the ferry leave?", createdAt = 3L))
        db.dao().insert(Message(conversationId = "placeholder", role = "assistant", content = "At 9:15 and 16:40.", createdAt = 4L))
        val server = ModelServer(ModelServer.FIRST, "https://roundhouse.invalid", "Roundhouse")
        val models = listOf(RhModel("chat", "text", "Chat", alias = false, tools = true), RhModel("transcribe", "audio", "Transcribe", alias = false, tools = false), RhModel("speaks", "speech", "Speaks", alias = false, tools = false))
        Catalog.put(ModelServer.FIRST, SavedList(models = models, state = ListState.Full), keep = false)
        Prefs.get(ctx).update { it.copy(servers = listOf(server)).choose(ModelJob.Chat, "chat") }
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        rule.runOnIdle {
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
        }
        narrow(width = 274.dp, height = 900.dp) {
            ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {})
        }
        rule.runOnIdle { vmChat.draft.value = ""; vmChat.open("placeholder") }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("ferry leave", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val placeholder = rule.onNodeWithText("Message").fetchSemanticsNode()
        val layout = layoutOfNode(placeholder, "Message")
        assertTrue("the composer placeholder is one line, was ${layout.lineCount}", layout.lineCount == 1)
        assertTrue("the composer placeholder is not cut", !layout.hasVisualOverflow)
    }

    @Test fun composerPlaceholderIsMessageAtNormalSizeToo(): Unit = runBlocking {
        val db = AppDb.get(app)
        db.dao().upsert(Conversation("normal", "Ferry to Example Island", 1L, 2L))
        db.dao().insert(Message(conversationId = "normal", role = "user", content = "When does the ferry leave?", createdAt = 3L))
        db.dao().insert(Message(conversationId = "normal", role = "assistant", content = "At 9:15 and 16:40.", createdAt = 4L))
        val server = ModelServer(ModelServer.FIRST, "https://roundhouse.invalid", "Roundhouse")
        val models = listOf(RhModel("chat", "text", "Chat", alias = false, tools = true))
        Catalog.put(ModelServer.FIRST, SavedList(models = models, state = ListState.Full), keep = false)
        Prefs.get(ctx).update { it.copy(servers = listOf(server)).choose(ModelJob.Chat, "chat") }
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        rule.runOnIdle {
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
        }
        narrow(scale = 1f, width = 411.dp, height = 900.dp) {
            ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {})
        }
        rule.runOnIdle { vmChat.draft.value = ""; vmChat.open("normal") }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("ferry leave", substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Message").assertExists()
        rule.onAllNodesWithText("Message Caboose").assertCountEquals(0)
    }

    @Test fun approvalButtonsStayInViewAtLargestText(): Unit {
        val summary = "Start a timer for 20 minutes\nLength: 20 minutes\nLabel: Tea\nIt rings in the kitchen\nAnd then again after that\nThis body is longer than the card can show"
        narrow(scale = 2f, width = 274.dp, height = 420.dp) {
            GateCard(GateReq(ToolStep("1", "timer_set", "{}", "waiting", risk = "phone"), summary, CompletableDeferred(), "timer_set"), onAllow = {}, onDeny = {})
        }
        val bottom = 420f * ctx.resources.displayMetrics.density
        for (label in listOf("Not now", "Allow once", "Always for this tool")) {
            val b = rule.onAllNodesWithText(label, substring = true).onFirst().fetchSemanticsNode().boundsInRoot
            assertTrue("$label is in view: bottom ${b.bottom} > $bottom", b.bottom <= bottom + 1f)
        }
    }

    @Test fun theTopBarTitleWrapsInsteadOfCuttingAtLargestText(): Unit {
        narrow(scale = 2f, width = 274.dp, height = 160.dp) {
            ScreenBar("Ferry to Example Island", calm = true, leading = { IconBtn(Ic.Back, "Back") {} })
        }
        val title = rule.onNodeWithText("Ferry to Example Island").fetchSemanticsNode()
        val layout = layoutOfNode(title, "Ferry to Example Island")
        assertTrue("the bar title wraps to at most three lines, was ${layout.lineCount}", layout.lineCount in 1..3)
        assertTrue("the bar title is whole", !layout.hasVisualOverflow)
    }

    @Test fun offlineLineStacksAboveTheYourTurnChipAtLargestText(): Unit = runBlocking {
        val db = AppDb.get(app)
        db.dao().upsert(Conversation("offline", "New chat", 1L, 2L))
        db.dao().clearMessages()
        val server = ModelServer(ModelServer.FIRST, "https://roundhouse.invalid", "Roundhouse")
        Catalog.forget(ModelServer.FIRST)
        Prefs.get(ctx).update { it.copy(servers = listOf(server)).choose(ModelJob.Chat, "chat") }
        GatewayLink.network.value = true
        GatewayLink.set(ModelServer.FIRST, Link.Down, "Cannot reach the server.")
        try {
            lateinit var vmApp: AppVm
            lateinit var vmChat: ChatVm
            rule.runOnIdle {
                vmApp = AppVm(app).withPage()
                vmChat = ChatVm(app, SavedStateHandle()).withPage()
            }
            narrow(scale = 2f, width = 274.dp, height = 609.dp) {
                ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 4, 1), onYourTurn = {})
            }
            rule.waitUntil(5_000) { rule.onAllNodesWithText("Roundhouse is not answering.").fetchSemanticsNodes().isNotEmpty() }
            rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Your turn", substring = true).fetchSemanticsNodes().isNotEmpty() }
            val banner = rule.onNodeWithText("Roundhouse is not answering.").fetchSemanticsNode().boundsInRoot
            val chip = rule.onAllNodesWithContentDescription("Your turn", substring = true).onFirst().fetchSemanticsNode().boundsInRoot
            assertTrue("the offline line is above the chip: banner ${banner.bottom} chip ${chip.top}", banner.bottom <= chip.top + 1f)
        } finally {
            GatewayLink.forget(ModelServer.FIRST)
        }
    }

    private fun chatWithSpeech() = runBlocking {
        val db = AppDb.get(app)
        db.dao().upsert(Conversation("menu", "New chat", 1L, 2L))
        db.dao().clearMessages()
        val server = ModelServer(ModelServer.FIRST, "https://roundhouse.invalid", "Roundhouse")
        val models = listOf(RhModel("chat", "text", "Chat", alias = false, tools = true), RhModel("speaks", "speech", "Speaks", alias = false, tools = false))
        Catalog.put(ModelServer.FIRST, SavedList(models = models, state = ListState.Full), keep = false)
        Prefs.get(ctx).update { it.copy(servers = listOf(server), autoMode = false).choose(ModelJob.Chat, "chat").choose(ModelJob.Tts, "speaks") }
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        rule.runOnIdle {
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
        }
        narrow(scale = 1f, width = 411.dp, height = 900.dp) {
            ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {})
        }
        rule.waitForIdle()
    }

    @Test fun plusSheetHoldsOnlyThingsToAdd(): Unit {
        chatWithSpeech()
        rule.onNodeWithContentDescription("Add").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Connections").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Auto mode").assertCountEquals(0)
        rule.onAllNodesWithText("Read answers aloud").assertCountEquals(0)
        rule.onNodeWithText("Photo").assertExists()
        rule.onNodeWithText("Search the web").assertExists()
    }

    @Test fun chatMenuHoldsTheSwitches(): Unit {
        chatWithSpeech()
        rule.onNodeWithContentDescription("More for this chat").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Auto mode").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Read answers aloud").assertExists()
        rule.onNodeWithText("Auto mode").performClick()
        rule.waitUntil(5_000) { Prefs.get(ctx).value.autoMode }
        rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Auto mode").fetchSemanticsNodes().isNotEmpty() }
        Prefs.get(ctx).update { it.copy(autoMode = false) }
    }

    @Test fun searchSourceLineStacksItsActionWithoutBreakingWords() {
        val sources = listOf(
            SearchSource("Winter timetable", "", "2026-12-02", "Parallel"),
            SearchSource("Sunday service changes", "", "", "Parallel"),
        )
        val step = ToolStep(id = "s", name = "web.search", args = "", status = "done", result = "1. Winter timetable", sources = sources)
        val line = SearchLine.text(sources)
        narrow(width = 274.dp) {
            SearchSourceLine(listOf(step))
        }
        val lineNode = rule.onAllNodesWithText(line, useUnmergedTree = true)[0].fetchSemanticsNode()
        val action = rule.onAllNodesWithText("show sources", useUnmergedTree = true)[0].fetchSemanticsNode()
        assertNoMidWordBreak(layoutOfNode(lineNode, line), "source line")
        assertTrue("show sources stands under the line", action.boundsInRoot.top >= lineNode.boundsInRoot.bottom - 1f)
    }

    @Test fun openingAChatShowsTheStartOfATallNewestAnswer(): Unit = runBlocking {
        val db = AppDb.get(app)
        db.dao().upsert(Conversation("long", "Long answer", 1L, 2L))
        db.dao().insert(Message(conversationId = "long", role = "user", content = "Tell me a long thing.", createdAt = 3L))
        val answer = (1..30).joinToString("\n\n") { i ->
            if (i == 1) "Start of the newest answer." else if (i == 30) "End of the newest answer." else "Paragraph $i has more words to make the answer taller than the screen, so its tail is far below the first line."
        }
        db.dao().insert(Message(conversationId = "long", role = "assistant", content = answer, createdAt = 4L))
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        rule.runOnIdle {
            vmApp = AppVm(app).withPage()
            vmChat = ChatVm(app, SavedStateHandle()).withPage()
        }
        narrow(width = 274.dp, height = 900.dp) {
            ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {})
        }
        rule.runOnIdle { vmChat.open("long") }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Start of the newest answer.").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Start of the newest answer.").assertIsDisplayed()
        rule.onNodeWithText("End of the newest answer.").assertIsNotDisplayed()
    }

    @Test fun approvalCardShowsItsHeadingAndQuestionWhenTallerThanTheViewport() {
        val summary = "Start a 10 minute timer\nThis changes something on your phone. It will ring in ten minutes.\nIt uses the clock app and sets an alarm that rings even in silent mode.\nYou can stop it from the notification when it rings.\nNothing is sent to a server for this action.\nThe timer stays only on this phone."
        val step = ToolStep(id = "gate", name = "timer_set", args = "", status = "waiting", risk = "phone")
        narrow(width = 274.dp, height = 420.dp) {
            Column(Modifier.fillMaxWidth().height(420.dp).testTag("viewport").verticalScroll(rememberScrollState())) {
                Box(Modifier.height(500.dp).fillMaxWidth()) {}
                GateCard(GateReq(step, summary, kotlinx.coroutines.CompletableDeferred()), {}, {})
            }
        }
        val viewport = rule.onNodeWithTag("viewport").fetchSemanticsNode().boundsInRoot
        fun shown(text: String): Boolean {
            val nodes = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes()
            return nodes.any { n -> val b = n.boundsInRoot; b.top >= viewport.top - 1f && b.bottom <= viewport.bottom + 1f }
        }
        rule.waitUntil(5_000) { shown("Start a 10 minute timer") }
        val heading = rule.onNodeWithText("Start a 10 minute timer").fetchSemanticsNode().boundsInRoot
        assertTrue("the heading is in the viewport: $heading in $viewport", heading.top >= viewport.top - 1f && heading.bottom <= viewport.bottom + 1f)
        assertTrue("the question is in the viewport", shown("This changes something on your phone."))
    }

    @Test fun timetableMetadataWrapsInsteadOfEllipsizing() = runBlocking {
        AppDb.get(app).dao().insert(Automation(name = "Morning briefing", prompt = "Brief me", kind = Repeat.weekly(DayOfWeek.MONDAY), hour = 7, minute = 30))
        lateinit var vmApp: AppVm
        rule.runOnIdle { vmApp = AppVm(app).withPage() }
        rule.setContent {
            CabooseTheme("light") {
                Box(Modifier.width(411.dp).height(900.dp)) {
                    TimetableScreen(vmApp, Win(411, 900, 1f), onSettings = {}, onOpenChat = {})
                }
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("next", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        val meta = rule.onAllNodesWithText("next", substring = true, useUnmergedTree = true)[0].fetchSemanticsNode()
        val layout = layoutOfNode(meta, "next", substring = true)
        assertTrue("metadata wraps and is not cut", !layout.hasVisualOverflow && layout.lineCount > 1)
    }

    @Test fun settingsHasEightRowsAndMore(): Unit = runBlocking {
        val server = ModelServer(ModelServer.FIRST, "https://roundhouse.invalid", "Roundhouse")
        val models = listOf(RhModel("chat", "text", "Chat", alias = false, tools = true), RhModel("speaks", "speech", "Speaks", alias = false, tools = false))
        Catalog.put(ModelServer.FIRST, SavedList(models = models, state = ListState.Full), keep = false)
        Prefs.get(ctx).update { it.copy(servers = listOf(server)).choose(ModelJob.Chat, "chat").choose(ModelJob.Tts, "speaks") }
        lateinit var vmApp: AppVm
        rule.runOnIdle { vmApp = AppVm(app).withPage() }
        rule.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 2f)) {
                CabooseTheme("light") {
                    Box(Modifier.width(274.dp).height(900.dp)) {
                        SettingsPanes(Win(274, 900, 2f), vmApp, onBack = {}, onServer = {}, onConnections = {})
                    }
                }
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("What Caboose may do").fetchSemanticsNodes().isNotEmpty() }
        for (name in listOf("Server", "Connections", "What Caboose may do", "Your instructions", "Voice", "Look", "Backup", "More")) {
            assertTrue("$name is a row", rule.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty())
        }
        rule.onAllNodesWithText("Tools").assertCountEquals(0)
        rule.onAllNodesWithText("Models").assertCountEquals(0)
        rule.onAllNodesWithText("Skills").assertCountEquals(0)
    }

    @Test fun settingsListWrapsTheStateAsOneUnit() {
        val ix = SettingsIndex("").apply { beside = false }
        ix.found.add("Tools")
        ix.info["Tools"] = SectionInfo("3 need you", amber = true, open = {})
        narrow(width = 274.dp) { SettingsList(ix) {} }
        val state = rule.onAllNodesWithText("3 need you", useUnmergedTree = true)[0].fetchSemanticsNode()
        val layout = layoutOfNode(state, "3 need you")
        assertTrue("the state stays on one line", layout.lineCount == 1 && layout.getLineEnd(0) >= "3 need you".length)
    }

    @Test fun chatBarTitleUsesThreeLinesBeforeEllipsisAtLargestText() {
        narrow(width = 274.dp) {
            ScreenBar("Ferry to Example Island and the Long Crossing", calm = true, leading = { IconBtn(Ic.Back, "Back") {} }) {
                IconBtn(Ic.ChatTemp, "Temporary chat") {}
                IconBtn(Ic.Plus, "New chat") {}
                IconBtn(Ic.Gear, "Settings") {}
            }
        }
        val title = rule.onNodeWithText("Ferry to Example Island and the Long Crossing").fetchSemanticsNode()
        val layout = layoutOfNode(title, "Ferry to Example Island and the Long Crossing")
        assertTrue("the title uses at most three lines before the ellipsis: ${layout.lineCount}", layout.lineCount in 1..3)
    }
}
