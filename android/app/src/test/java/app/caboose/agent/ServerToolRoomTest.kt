package app.caboose.agent

import app.caboose.agent.Fixtures.tool
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** A small server's tools must fit a large window whatever the built-in tools and mail have already taken, see [planTools]. */
class ServerToolRoomTest {
    private val server = (1..3).map { n -> ToolDef("acme__tool_$n", "Acme/tool_$n", "Does job $n for the person. ".repeat(8), buildJsonObject {
        put("type", "object"); put("properties", buildJsonObject { put("q", buildJsonObject { put("type", "string"); put("description", "What to look for.") }) })
    }, "remote", "ask", "Acme") { _, _ -> "" } }
    private val mail = (1..4).map { tool("email_tool_$it", "Email", "Mail/$it", "Mail job $it.") }
    private val all = Builtins.all + mail + server
    private val windows = listOf(131_072, 200_000, 262_144)
    private fun ToolKit.names() = spec.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }

    @Test fun aSmallServerFitsNextToEveryBuiltInAndMail() {
        for (ctx in windows) {
            val b = Budget.forCtx(ctx); val extra = mail.map { it.name } + server.map { it.name }
            val have = planTools(all, b, extra).map { it.name }
            assertTrue("$ctx", have.containsAll(server.map { it.name }))
            assertTrue("$ctx", have.containsAll(Builtins.all.map { it.name }))
        }
    }
    @Test fun theModelGetsItWhenItAsksByName() {
        for (ctx in windows) {
            val b = Budget.forCtx(ctx)
            val k = ToolKit(all, b, mail.map { it.name }) { ToolRegistry.render(it, b.tier) }.also { it.next() }
            val r = k.answer(MoreTools.NAME, buildJsonObject { put("names", JsonArray(server.map { JsonPrimitive(it.name) })) }.toString())
            assertTrue("$ctx $r", r.startsWith("${StepText.FOR_MODEL}Ready:")); assertFalse(r, r.contains("No room"))
        }
    }
    @Test fun aToolTooBigForTheWindowIsNotPromisedANewChat() {
        val b = Budget.forCtx(131_072)
        val huge = ToolDef("acme__huge", "Acme/huge", "x ".repeat(b.toolTokens * 2), JsonObject(emptyMap()), "remote", "ask", "Acme") { _, _ -> "" }
        val k = ToolKit(Builtins.all + huge, b, emptySet()) { ToolRegistry.render(it, b.tier) }.also { it.next() }
        val r = k.answer(MoreTools.NAME, buildJsonObject { put("names", JsonArray(listOf(JsonPrimitive("acme__huge")))) }.toString())
        assertTrue(r, r.contains("too big for this model's window")); assertFalse(r, r.contains("new chat"))
    }
    @Test fun aFullChatStillPointsToANewChatWhenOneWouldFit() {
        val small = Budget.forCtx(8_192)
        val k = ToolKit(Builtins.all + server, small, listOf("alarm_set", "timer_set", "calendar_add", "message_draft", "open_url", "device_info")) { ToolRegistry.render(it, small.tier) }.also { it.next() }
        val r = k.answer(MoreTools.NAME, buildJsonObject { put("names", JsonArray(listOf(JsonPrimitive("acme__tool_1")))) }.toString())
        assertTrue(r, r.contains("a new chat has room"))
    }
}
