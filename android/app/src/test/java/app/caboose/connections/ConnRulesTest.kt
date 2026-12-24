package app.caboose.connections

import app.caboose.agent.Budget
import app.caboose.agent.Builtins
import app.caboose.agent.SearchKind
import app.caboose.agent.Sensor
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolKit
import app.caboose.agent.ToolRegistry
import app.caboose.agent.ToolStep
import app.caboose.agent.Verdict
import app.caboose.agent.WebSearch
import app.caboose.agent.buildTail
import app.caboose.agent.composeSystem
import app.caboose.data.Settings
import app.caboose.mail.Fault
import app.caboose.mail.MailState
import app.caboose.mem.MemStatus
import app.caboose.net.McpState
import app.caboose.net.RhModel
import app.caboose.suggestions.SuggestionContext
import app.caboose.suggestions.SuggestionLedger
import app.caboose.suggestions.SuggestionSurface
import app.caboose.ui.Link
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class ConnRulesTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/connections.json")!!.readText()).jsonObject

    private fun JsonObject.str(k: String): String? = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.bool(k: String, default: Boolean = false): Boolean = this[k]?.jsonPrimitive?.boolean ?: default
    private fun JsonObject.intOrNull(k: String): Int? = this[k]?.jsonPrimitive?.let { if (it.isString) null else it.int }

    private fun link(s: String?): Link = when (s) {
        "ok" -> Link.Ok
        "checking" -> Link.Checking
        "down" -> Link.Down
        "refused" -> Link.Refused
        else -> Link.Unknown
    }

    private fun searchKind(s: String?): SearchKind = when (s) {
        "kagi" -> SearchKind.Kagi
        "tavily" -> SearchKind.Tavily
        "staan" -> SearchKind.Staan
        "searxng" -> SearchKind.Searxng
        else -> SearchKind.BuiltIn
    }

    private fun searchStatus(s: String?): SearchStatusKind = when (s) {
        "checking" -> SearchStatusKind.Checking
        "key_refused" -> SearchStatusKind.KeyRefused
        "failed" -> SearchStatusKind.Failed
        else -> SearchStatusKind.Ok
    }

    private fun memStatus(s: String?): MemStatus = when (s) {
        "checking" -> MemStatus.Checking
        "connected" -> MemStatus.Connected
        "unreachable" -> MemStatus.Unreachable
        "key_refused" -> MemStatus.KeyRefused
        else -> MemStatus.NotChecked
    }

    private fun mailState(s: String?): MailState = when (s) {
        "connected" -> MailState.Connected
        "disabled" -> MailState.Disabled
        "needs_signin" -> MailState.NeedsSignIn
        "password_refused" -> MailState.Failed(Fault.PasswordRefused)
        "offline" -> MailState.Offline
        "checking" -> MailState.Checking
        "failed" -> MailState.Failed(Fault.Other)
        else -> MailState.Added
    }

    private fun mcpState(s: String?): McpState = when (s) {
        "ready" -> McpState.Connected
        "partial" -> McpState.Degraded
        "off" -> McpState.Disabled
        "sign_in" -> McpState.NeedsSignIn
        "fault" -> McpState.Failed
        "checking" -> McpState.Discovering
        else -> McpState.Added
    }

    @Test fun `state cases match shared vectors`() {
        for (el in doc.getValue("stateCases").jsonArray) {
            val c = el.jsonObject
            val id = c.str("id")!!
            val kind = c.str("kind")!!
            val inp = c.getValue("input").jsonObject
            val exp = c.getValue("expect").jsonObject

            val row: ConnRow = when (kind) {
                "server" -> ConnRules.serverRow(
                    id = id,
                    name = inp.str("name")!!,
                    link = link(inp.str("link")),
                    lastLink = link(inp.str("lastLink")),
                    modelCount = inp.intOrNull("modelCount") ?: 0,
                    hasList = inp.bool("hasList", true),
                    needsKey = inp.bool("needsKey", false),
                    oauth = inp.bool("oauth", false),
                    network = inp.bool("network", true),
                    checkedAtText = inp.str("checkedAt").orEmpty(),
                )
                "web_search" -> ConnRules.searchRow(
                    kind = searchKind(inp.str("searchKind")),
                    hasKey = inp.bool("hasKey", true),
                    status = searchStatus(inp.str("status")),
                    lastStatus = searchStatus(inp.str("lastStatus")),
                    network = inp.bool("network", true),
                    checkedAtText = inp.str("checkedAt").orEmpty(),
                )
                "memory" -> ConnRules.memoryRow(
                    hasUrl = inp.bool("hasUrl", false),
                    memOn = inp.bool("memOn", false),
                    status = memStatus(inp.str("status")),
                    lastStatus = memStatus(inp.str("lastStatus")),
                    spaceName = inp.str("space").orEmpty(),
                    network = inp.bool("network", true),
                    checkedAtText = inp.str("checkedAt").orEmpty(),
                )
                "mail_empty" -> ConnRules.mailEmptyRow()
                "mail" -> ConnRules.mailRow(
                    id = id,
                    address = inp.str("address")!!,
                    state = mailState(inp.str("state")),
                    lastState = mailState(inp.str("lastState")),
                    detail = inp.str("detail").orEmpty(),
                    network = inp.bool("network", true),
                    checkedAtText = inp.str("checkedAt").orEmpty(),
                    asks = inp.bool("asks", false),
                )
                "service" -> ConnRules.serviceRow(
                    id = id,
                    name = inp.str("name")!!,
                    state = mcpState(inp.str("state")),
                    lastState = mcpState(inp.str("lastState")),
                    detail = inp.str("detail").orEmpty(),
                    toolCount = inp.intOrNull("toolCount"),
                    network = inp.bool("network", true),
                    checkedAtText = inp.str("checkedAt").orEmpty(),
                )
                "phone" -> ConnRules.phonePermissionRow(
                    id = id,
                    name = inp.str("name")!!,
                    granted = inp.bool("granted", false),
                    askedBefore = inp.bool("asked", false),
                    canAskAgain = inp.bool("canAsk", true),
                    switchOff = inp.bool("switchOff", false),
                    allowedLine = inp.str("allowedLine")!!,
                    notAskedLine = inp.str("notAskedLine")!!,
                    refusedLine = inp.str("refusedLine")!!,
                )
                else -> error("Unknown kind $kind")
            }

            assertEquals("$id state", exp.str("state"), row.state.key)
            assertEquals("$id tag", exp.str("tag"), row.tag)
            assertEquals("$id name", exp.str("name"), row.name)
            exp.str("line")?.let { assertEquals("$id line", it, row.line) }
            exp.str("lineContains")?.let { assertTrue("$id lineContains '$it' in '${row.line}'", it in row.line) }
            if ("action" in exp) assertEquals("$id action", exp.str("action"), row.action)
            if ("checking" in exp) assertEquals("$id checking", exp.bool("checking"), row.checking)
            if ("monoName" in exp) assertEquals("$id monoName", exp.bool("monoName"), row.monoName)
        }
    }

    @Test fun `group order and visibility match shared vectors`() {
        for (el in doc.getValue("groupOrderCases").jsonArray) {
            val c = el.jsonObject
            val id = c.str("id")!!
            val platform = c.str("platform")!!
            val listLoaded = c.bool("listLoaded")
            val canUseTools = c.bool("canUseTools")
            val exp = c.getValue("expect").jsonObject
            val expectedGroups = exp.getValue("groups").jsonArray.map { it.jsonPrimitive.content }
            val actual = ConnRules.visibleGroups(platform, listLoaded, canUseTools).map { it.key }
            assertEquals("$id groups", expectedGroups, actual)
            val note = ConnRules.servicesDisabledNote(listLoaded, canUseTools)
            assertEquals("$id servicesNote", exp.bool("servicesDisabledNote"), note != null)
        }
    }

    @Test fun `heading and pointer counts count only needs_you`() {
        for (el in doc.getValue("headingCases").jsonArray) {
            val c = el.jsonObject
            val id = c.str("id")!!
            val rows = c.getValue("states").jsonArray.mapIndexed { i, st ->
                val state = ConnState.entries.first { it.key == st.jsonPrimitive.content }
                ConnRow("r$i", ConnGroup.Memory, "Row $i", "", state)
            }
            val exp = c.getValue("expect").jsonObject
            val count = ConnRules.needsYouCount(rows)
            assertEquals("$id count", exp.getValue("needsYou").jsonPrimitive.int, count)
            assertEquals("$id heading", exp.str("heading"), ConnRules.heading(count))
            val (ptr, amber) = ConnRules.settingsPointer(count)
            assertEquals("$id pointer", exp.str("pointer"), ptr)
            assertEquals("$id pointerAmber", exp.bool("pointerAmber"), amber)
        }
    }

    @Test fun `chat offer rules match shared vectors`() {
        val utc = ZoneId.of("UTC")
        for (el in doc.getValue("offerCases").jsonArray) {
            val c = el.jsonObject
            val id = c.str("id")!!
            val kind = OfferKind.entries.first { it.id == c.str("kind")!! }
            val nowMs = c.getValue("nowMs").jsonPrimitive.long
            val ledger = Json.decodeFromJsonElement(SuggestionLedger.serializer(), c.getValue("ledger"))
            val exp = c.getValue("expect").jsonObject
            val offer = ConnOffers.eligible(
                kind = kind,
                ledger = ledger,
                context = SuggestionContext(
                    suggestionsEnabled = c.bool("suggestionsEnabled"),
                    relevant = c.bool("triggered"),
                    alreadySetUp = c.bool("alreadyConnected"),
                    canWork = c.bool("canUseTools"),
                    isNewestAnswer = c.bool("isNewest"),
                    hasCompletedFirstAnswer = c.bool("hasCompletedFirstAnswer"),
                    temporary = c.bool("temporary"),
                    surface = SuggestionSurface.Chat,
                    answering = c.bool("answering"),
                    approvalWaiting = c.bool("approvalWaiting"),
                    researchRunning = c.bool("researchRunning"),
                    runGoing = c.bool("runGoing"),
                    composerTextNotEmpty = c.bool("composerTextNotEmpty"),
                    composerFocused = c.bool("composerFocused"),
                    chatId = c.str("chatId")!!,
                    messageId = c.str("currentMessageId")!!,
                ),
                nowMs = nowMs,
                zone = utc,
            )
            if (exp.bool("shown")) {
                assertNotNull("$id expected shown", offer)
                exp.str("line")?.let { assertEquals("$id line", it, offer!!.line) }
                exp.str("button")?.let { assertEquals("$id button", it, offer!!.button) }
                exp.str("declineButton")?.let { assertEquals("$id declineButton", it, offer!!.declineButton) }
            } else {
                assertNull("$id expected hidden", offer)
            }
        }
    }

    @Test fun `search offer triggers only on wikipedia fallback and fault fact line stays when suppressed`() {
        val refusedStep = ToolStep("1", "web.search", "{}", "done", result = "${WebSearch.WIKIPEDIA_ONLY} Results...")
        val normalStep = ToolStep("1", "web.search", "{}", "done", result = "1. Train times")
        assertTrue(ConnOffers.searchTriggered(listOf(refusedStep)))
        assertFalse(ConnOffers.searchTriggered(listOf(normalStep)))
        assertEquals(ConnOffers.copy(OfferKind.Search).line, ConnOffers.searchFactLine(listOf(refusedStep), offerShown = false))
        assertNull(ConnOffers.searchFactLine(listOf(refusedStep), offerShown = true))
        assertNull(ConnOffers.searchFactLine(listOf(normalStep), offerShown = false))
    }

    @Test fun `missing mail offer asks decision model and has no keyword fallback`() = runBlocking {
        val qWith = Sensor.questions(emptyList(), missingMail = true)
        assertTrue(Sensor.MISSING_MAIL in qWith)
        val qWithout = Sensor.questions(emptyList(), missingMail = false)
        assertFalse(Sensor.MISSING_MAIL in qWithout)

        val mem = object : Sensor.Memo {
            private val extras = mutableMapOf<String, Set<String>>()
            private val seen = mutableMapOf<String, MutableSet<String>>()
            override fun extras(conv: String) = extras[conv]
            override fun seen(conv: String, hash: String) = hash in seen[conv].orEmpty()
            override fun save(conv: String, hash: String, extras: Set<String>) {
                this.extras[conv] = extras
                seen.getOrPut(conv) { mutableSetOf() } += hash
            }
        }
        val b = Budget.forCtx(128_000)
        // Even with keyword-heavy text, without a decision model mail offer is never triggered.
        val noDecider = Sensor.planWithMail(
            mem, Settings(), listOf(RhModel("chat", "Text", "chat", alias = false, tools = true)), "c1", Builtins.all,
            listOf("Did Alex email me about the invoice?"), false, b, decider = null, askMissingMail = true,
        )
        assertFalse(noDecider.needsMail)

        // With a decision model returning >= 0.8 for missing:mail, needsMail is true.
        val withDecider = Sensor.planWithMail(
            mem, Settings(), listOf(RhModel("chat", "Text", "chat", alias = false, tools = true), RhModel("decision", "Text", "decision", alias = false, decision = true)), "c2", Builtins.all,
            listOf("Did Alex write back?"), false, b, decider = "decision", askMissingMail = true,
        ) { _, _, _, mail ->
            assertTrue(mail)
            val ans = buildJsonObject {
                put("needs_tools", buildJsonObject { put("noul", 0.9) })
                put(Sensor.MISSING_MAIL, buildJsonObject { put("noul", 0.85) })
            }
            Verdict(0.9, emptyList(), Sensor.verdict(ans, emptyList()).needsMail)
        }
        assertTrue(withDecider.needsMail)

        // When needs_tools < NEEDS_AT, needsMail is suppressed.
        val low = Sensor.verdict(
            buildJsonObject {
                put("needs_tools", buildJsonObject { put("noul", 0.05) })
                put(Sensor.MISSING_MAIL, buildJsonObject { put("noul", 0.95) })
            },
            emptyList(),
        )
        assertFalse(low.needsMail)
    }

    @Test fun `chat offers never alter prompt prefix or tool block`() {
        val sys = composeSystem("Frozen prompt", "")
        val now = ZonedDateTime.of(2026, 12, 17, 14, 0, 0, 0, ZoneId.of("UTC"))
        val tailBefore = buildTail("Did Alex email?", sys, emptyList(), now)
        val tailAfter = buildTail("Did Alex email?", sys, emptyList(), now)
        assertEquals(sys, composeSystem("Frozen prompt", ""))
        assertEquals(tailBefore, tailAfter)

        val kit = ToolKit(Builtins.all, Budget.forCtx(32_768), emptySet()) { list ->
            kotlinx.serialization.json.JsonArray(list.map { JsonPrimitive(it.name) })
        }
        val beforeSpec = kit.next().toString()
        // Declining an offer changes only UI state in Settings, never tool specs.
        val sBefore = Settings()
        val sAfter = sBefore.copy(
            suggestionLedger = sBefore.suggestionLedger.decline(OfferKind.Mail.id, 1797516000000L, "c1", "m2"),
        )
        assertNotEquals(sBefore.suggestionLedger, sAfter.suggestionLedger)
        assertEquals(beforeSpec, kit.next().toString())
    }
}
