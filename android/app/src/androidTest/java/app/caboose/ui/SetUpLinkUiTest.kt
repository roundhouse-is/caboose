package app.caboose.ui

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.actions.ActionBoard
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.McpServer
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.skills.SetUpDesk
import app.caboose.skills.SetUpLink
import app.caboose.skills.SetUpTool
import app.caboose.skills.SetupMade
import app.caboose.skills.SetupOffer
import app.caboose.skills.SetupService
import app.caboose.skills.SetupSkill
import app.caboose.skills.SkillRuntime
import app.caboose.skills.SkillsBridge
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Set up from a link: the tool reads a local fake page and asks a local fake service, then the card adds both on one tap. Invented shop: Korbwerk. */
class SetUpLinkUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val db get() = AppDb.get(app)

    private val skillMd = "---\nname: korbwerk-shopper\ndescription: How to shop with Korbwerk. Use when asked to shop or follow an order.\n---\n# Shopping with Korbwerk\n\n1. Ask what the person wants, the budget and the size.\n2. Search with korbwerk__search. See [the HTTP reference](references/http.md).\n3. A basket or an order asks first.\n"

    private fun fake() = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/skills/korbwerk/SKILL.md" -> MockResponse().setHeader("Content-Type", "text/markdown").setBody(skillMd)
                "/skills/korbwerk/references/http.md" -> MockResponse().setHeader("Content-Type", "text/markdown").setBody("# HTTP\n\nGET /search?q=\n")
                "/mcp" -> mcp(request)
                else -> MockResponse().setResponseCode(404)
            }
        }
        start()
    }

    private fun mcp(r: RecordedRequest): MockResponse {
        val ask = Json.parseToJsonElement(r.body.readUtf8()).jsonObject
        val id = ask["id"]?.jsonPrimitive?.content ?: return MockResponse().setResponseCode(202)
        val result = when (ask["method"]?.jsonPrimitive?.content) {
            "initialize" -> """{"protocolVersion":"2025-03-26","capabilities":{"tools":{}},"serverInfo":{"name":"com.korbwerk/shop","title":"Korbwerk","version":"1.0.0","description":"Finds products in many shops and follows your orders."}}"""
            "tools/list" -> """{"tools":[""" + (1..9).joinToString(",") { """{"name":"tool$it","description":"Tool $it.","inputSchema":{"type":"object"}}""" } + "]}"
            else -> "{}"
        }
        return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
    }

    private fun clear() = runBlocking {
        db.dao().let { d -> d.clearMessages(); d.clearConversations(); d.serversOnce().filter { it.name == "Korbwerk" }.forEach { d.deleteServer(it.id) } }
        SkillRuntime.repo(app).byName("korbwerk-shopper")?.let { SkillRuntime.repo(app).delete(it.row.id) }
    }

    @After fun tidy() { fontScale(1f); clear(); SkillsBridge.request.value = null }

    private fun fontScale(value: Float) {
        android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("settings put system font_scale $value")).use { it.readBytes() }
        val end = SystemClock.uptimeMillis() + 10_000
        while (kotlin.math.abs(ctx.resources.configuration.fontScale - value) > 0.05f) { check(SystemClock.uptimeMillis() < end) { "font_scale $value" }; SystemClock.sleep(40) }
    }

    private fun shot(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(500, 5_000) }
        // A theme switch can reach the screen a frame after the tree is idle: wait until the ground at the edge has the theme's colour.
        val dark = theme.value == "dark"
        val end = SystemClock.uptimeMillis() + 5_000
        var b = inst.uiAutomation.takeScreenshot()
        while ((android.graphics.Color.luminance(b.getPixel(4, b.height / 2)) < 0.5f) != dark && SystemClock.uptimeMillis() < end) b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun seed(step: ToolStep, answer: String) = runBlocking {
        val now = System.currentTimeMillis()
        db.dao().let { d ->
            d.clearMessages(); d.clearConversations()
            d.upsert(Conversation(CHAT, "Personal shopper", now - 60_000, now))
            d.insert(Message(conversationId = CHAT, role = "user", content = ASK, createdAt = now - 50_000))
            d.insert(Message(conversationId = CHAT, role = "assistant", content = answer, createdAt = now - 40_000, toolJson = SavedSteps.encode(listOf(step))))
        }
        Prefs.get(app).update { it.copy(servers = emptyList(), jobs = emptyMap(), onboarded = true, connectedLine = false, autoMode = false) }
    }

    private val theme = androidx.compose.runtime.mutableStateOf("light")
    private fun chat(mode: String) {
        page.runOnUiThread { theme.value = mode }
        lateinit var vmApp: AppVm
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmApp = AppVm(app).withPage(); vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent { CabooseTheme(theme.value) { Box(Modifier.fillMaxSize()) { ChatScreen(vmChat, vmApp, onLibrary = {}, onTalk = {}, actions = ActionBoard(emptyList(), 0, 0)) } } }
        page.runOnIdle { vmChat.open(CHAT) }
        page.waitUntil(10_000) { page.onAllNodesWithText(ASK).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitFor(text: String) = page.waitUntil(10_000) { page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun aPageOffersItsSkillAndServiceOnOneCard() {
        clear()
        fake().use { s ->
            var st = ToolStep("s1", SetUpLink.LABEL, "{}", "done")
            // The person gives the addresses in the chat, as only those that the chat has are looked at.
            runBlocking { db.dao().let { d -> d.upsert(Conversation(CHAT, "Personal shopper", 1, 1)); d.insert(Message(conversationId = CHAT, role = "user", content = "Set up ${s.url("/skills/korbwerk/SKILL.md")} with ${s.url("/mcp")}", createdAt = 1)) } }
            val env = ToolEnv(ctx, db, Prefs.get(app), {}, step = { f -> st = f(st) }, chat = CHAT)
            val args = buildJsonObject { put("url", s.url("/skills/korbwerk/SKILL.md").toString()); put("services", s.url("/mcp").toString()) }
            Prefs.get(app).update { it.copy(autoMode = false) }
            val text = runBlocking { SetUpTool.def.run(args, env) }
            val o = checkNotNull(st.setup) { text }
            assertEquals(SetUpLink.result(o), text)
            assertEquals(listOf("references/http.md"), o.skill!!.files.map { it.path })
            assertEquals(9, o.service!!.tools)
            // Nothing is added before the person says so.
            assertTrue(runBlocking { db.dao().serversOnce().none { it.name == "Korbwerk" } })

            seed(st.copy(result = text), "")
            chat("light")
            waitFor("Set up Korbwerk?")
            page.onNodeWithText("Set up").performScrollTo().performClick()
            waitFor("Korbwerk added")
            page.onNodeWithText("korbwerk-shopper is off").assertExists()
            page.onNodeWithText("9 tools. Changes ask first.").assertExists()
            val skill = runBlocking { SkillRuntime.repo(app).byName("korbwerk-shopper")!! }
            assertEquals("UNREVIEWED", skill.row.trust); assertEquals(false, skill.row.enabled)
            assertEquals(listOf("references/http.md"), skill.content.files.map { it.path })
            page.onNodeWithText("Read it").performScrollTo().performClick()
            assertEquals(SkillsBridge.Open.Review(skill.row.id), SkillsBridge.request.value)
            page.onNodeWithText("Undo").performScrollTo().performClick()
            waitFor("Set up Korbwerk?")
            assertTrue(runBlocking { db.dao().serversOnce().none { it.name == "Korbwerk" } && SkillRuntime.repo(app).byName("korbwerk-shopper") == null })
        }
    }

    // ---- pictures for the review, with invented addresses and nothing asked of the web ----

    private val offer = SetupOffer("https://korbwerk.example/skill.md", "Korbwerk",
        SetupSkill("korbwerk-shopper", "How to shop with Korbwerk. Use when asked to shop or follow an order.", skillMd),
        SetupService("Korbwerk", "https://mcp.korbwerk.example/mcp", "Finds products in many shops and follows your orders.", 9))
    private val newer = offer.copy(service = null, newer = true)

    private fun card(o: SetupOffer, answer: String = "") = seed(ToolStep("s1", SetUpLink.LABEL, "{\"url\":\"${o.page}\"}", "done", SetUpLink.result(o), 900, setup = o), answer)

    /** [mine]: the person had the server before the card came. */
    private fun added(o: SetupOffer, mine: Boolean = false) = runBlocking {
        val service = o.service?.let { db.dao().insert(McpServer(name = it.name, url = it.url)) }
        val skill = o.skill?.let { k -> SkillRuntime.repo(app).create(SetUpDesk.content(k)!!, "IMPORT", "IMPORT", "From korbwerk.example", System.currentTimeMillis()) }
        card(o.copy(made = SetupMade(service.takeUnless { mine }, skill?.row?.id)))
    }

    private fun pictures(scale: Float, size: String) {
        if (!shots) return
        clear(); fontScale(scale)
        card(offer); chat("light")
        waitFor("Set up Korbwerk?"); page.onNodeWithTag("setup-card").performScrollTo()
        shot("android-offer-light-$size")
        page.runOnUiThread { theme.value = "dark" }; page.waitForIdle(); page.onNodeWithTag("setup-card").performScrollTo()
        shot("android-offer-dark-$size")
        added(offer)
        waitFor("Korbwerk added"); page.onNodeWithTag("setup-card").performScrollTo()
        shot("android-receipt-dark-$size")
        page.runOnUiThread { theme.value = "light" }; page.waitForIdle(); page.onNodeWithTag("setup-card").performScrollTo()
        shot("android-receipt-light-$size")
    }

    private fun stays(scale: Float, size: String) {
        if (!shots) return
        clear(); fontScale(scale)
        added(offer, mine = true); chat("light")
        waitFor("Korbwerk stays as it is. You can remove it under Tools."); page.onNodeWithTag("setup-card").performScrollTo()
        shot("android-stays-light-$size")
        page.runOnUiThread { theme.value = "dark" }; page.waitForIdle(); page.onNodeWithTag("setup-card").performScrollTo()
        shot("android-stays-dark-$size")
    }

    private fun skillOnly(scale: Float, size: String) {
        if (!shots) return
        clear(); fontScale(scale)
        card(newer); chat("light")
        waitFor("Add the Korbwerk skill?"); page.onNodeWithTag("setup-card").performScrollTo()
        shot("android-skill-only-light-$size")
        page.runOnUiThread { theme.value = "dark" }; page.waitForIdle(); page.onNodeWithTag("setup-card").performScrollTo()
        shot("android-skill-only-dark-$size")
    }

    @Test fun theAddressStaysAtTheLargestText() {
        clear(); fontScale(2f)
        card(offer); chat("light")
        waitFor("Set up Korbwerk?")
        page.onNodeWithText("mcp.korbwerk.example").performScrollTo().assertIsDisplayed()
    }

    @Test fun shotsNormal() = pictures(1f, "normal")
    @Test fun shotsLargest() = pictures(2f, "largest")
    @Test fun shotsStaysNormal() = stays(1f, "normal")
    @Test fun shotsStaysLargest() = stays(2f, "largest")
    @Test fun shotsSkillOnlyNormal() = skillOnly(1f, "normal")
    @Test fun shotsSkillOnlyLargest() = skillOnly(2f, "largest")

    private companion object {
        const val CHAT = "personal-shopper"
        const val ASK = "Set me up as my personal shopper by reading korbwerk.example/skill.md"
    }
}
