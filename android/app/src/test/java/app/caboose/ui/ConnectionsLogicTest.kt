package app.caboose.ui

import app.caboose.net.McpState
import app.caboose.net.ServerStatus
import org.junit.Assert.*
import org.junit.Test

class ConnectionsLogicTest {
    private fun v(s: McpState, d: String = "", n: Int? = null, checking: Boolean = false) = ConnectionsLogic.rowView(ServerStatus(s, d), n, checking)

    @Test fun statesMapToLampAndTag() {
        assertEquals("READY" to "12 tools", v(McpState.Connected, n = 12).let { it.tag to it.line })
        assertEquals(LampTone.Amber, v(McpState.NeedsSignIn).tone)
        assertEquals("SIGN IN", v(McpState.NeedsSignIn).tag)
        assertEquals("Sign-in expired. Sign in again.", v(McpState.NeedsSignIn, "The sign-in expired.").line)
        assertEquals("FAILED", v(McpState.Failed, "Timed out after 10 s").tag)
        assertEquals("Cannot connect. Timed out after 10 s", v(McpState.Failed, "Timed out after 10 s").line)
        assertEquals("NOT WELL", v(McpState.Degraded).tag)
        assertEquals("OFF", v(McpState.Disabled).tag)
        assertTrue(v(McpState.Connected, checking = true).pulse)
        assertEquals("1 tool", v(McpState.Connected, n = 1).line)
    }
    @Test fun catalogueHasOnlyPublicAddresses() {
        assertEquals(setOf("https://api.alphaxiv.org/mcp/v1", "https://mcp2.readwise.io/mcp", "https://agenttools.wolfram.com/mcp"), ConnectionsLogic.catalogue.map { it.url }.toSet())
        ConnectionsLogic.catalogue.forEach { assertFalse(it.url.contains("?") || it.url.contains("@")) }
    }
    @Test fun wolframComesLastNeedsNoSignInAndSaysWhereQuestionsGo() {
        assertEquals(listOf("alphaXiv", "Readwise", "Wolfram"), ConnectionsLogic.catalogue.map { it.name })
        val w = ConnectionsLogic.catalogue.last()
        assertEquals("https://agenttools.wolfram.com/mcp", w.url)
        assertEquals("Exact math, units and facts from Wolfram|Alpha. Your questions go to Wolfram.", w.blurb)
        assertEquals("Add", w.tag)
        assertEquals(setOf("Sign in"), ConnectionsLogic.catalogue.dropLast(1).map { it.tag }.toSet())
    }
    @Test fun addressChecks() {
        assertTrue(ConnectionsLogic.validUrl("https://mcp2.readwise.io/mcp"))
        assertFalse(ConnectionsLogic.validUrl("https://")); assertFalse(ConnectionsLogic.validUrl("ftp://x.y")); assertFalse(ConnectionsLogic.validUrl("nope"))
        assertEquals("api.alphaxiv.org", ConnectionsLogic.host("https://api.alphaxiv.org/mcp/v1"))
    }

    @Test fun aSignInThatDidNotStartSaysWhy() {
        assertNull(ConnectionsLogic.signInLine(null))
        assertTrue(ConnectionsLogic.signInLine(app.caboose.net.BeginResult.NeedsClientId(""))!!.contains("client id"))
        assertTrue(ConnectionsLogic.signInLine(app.caboose.net.BeginResult.Failed("No answer."))!!.endsWith("No answer."))
    }
}
