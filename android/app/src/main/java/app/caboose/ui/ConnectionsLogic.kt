package app.caboose.ui

import app.caboose.net.BeginResult
import app.caboose.net.McpState
import app.caboose.net.ServerStatus

enum class LampTone { Green, Amber, Red, Grey }

/** What one server row shows: a lamp, a text tag and one line. Colour is never the only signal. */
data class RowView(val tone: LampTone, val tag: String, val line: String, val pulse: Boolean = false)

data class CatalogueEntry(val name: String, val url: String, val blurb: String, val tag: String = "Sign in")

object ConnectionsLogic {
    /** What to say after a tap on Sign in, so that it never ends without a word. */
    fun signInLine(r: BeginResult?): String? = when (r) {
        null, BeginResult.NoAuthRequired -> null
        BeginResult.Launched -> "Finish signing in in the browser."
        is BeginResult.NeedsClientId -> "This service wants to know each app beforehand, and it does not know Caboose. Ask whoever runs it for a client id for Caboose, and type it in here. ${r.reason}".trim()
        is BeginResult.Failed -> "Sign-in did not start. ${r.reason}".trim()
    }

    /** Public addresses only. Nothing here carries a key or a client id. */
    val catalogue = listOf(
        CatalogueEntry("alphaXiv", "https://api.alphaxiv.org/mcp/v1", "Search and read research papers. Sign in with your alphaXiv account."),
        CatalogueEntry("Readwise", "https://mcp2.readwise.io/mcp", "Your highlights and Reader library. Sign in with your Readwise account."),
        CatalogueEntry("Wolfram", "https://agenttools.wolfram.com/mcp", "Exact math, units and facts from Wolfram|Alpha. Your questions go to Wolfram.", "Add"),
    )

    fun rowView(st: ServerStatus, toolCount: Int?, checking: Boolean = false): RowView = when {
        st.state == McpState.Disabled -> RowView(LampTone.Grey, "OFF", "Off. Caboose does not use it.")
        checking || st.state == McpState.Discovering -> RowView(LampTone.Amber, "CHECKING", "Checking the address", pulse = true)
        st.state == McpState.Added -> if (toolCount == null) RowView(LampTone.Amber, "CHECKING", "Checking the address", pulse = true) else connected(toolCount)
        st.state == McpState.NeedsSignIn -> RowView(LampTone.Amber, "SIGN IN", signInLine(st.detail))
        st.state == McpState.Connected -> connected(toolCount)
        st.state == McpState.Degraded -> RowView(LampTone.Amber, "NOT WELL", st.detail.ifBlank { "It answers, but slowly or not always" })
        else -> RowView(LampTone.Red, "FAILED", "Cannot connect. " + why(st.detail))
    }

    fun why(detail: String): String = when {
        detail.isBlank() -> "No reason given."
        else -> detail
    }

    private fun connected(n: Int?) = RowView(LampTone.Green, "READY", if (n == null) "Connected" else if (n == 1) "1 tool" else "$n tools")

    private fun signInLine(detail: String) = when {
        detail.isBlank() || detail == "Sign in" -> "Sign in to use this service"
        detail.contains("expired", true) -> "Sign-in expired. Sign in again."
        detail.contains("cancel", true) -> "Sign-in cancelled."
        detail == "Waiting for the browser" -> "Waiting for the browser"
        else -> detail
    }

    fun host(url: String): String = runCatching { java.net.URI(url.trim()).host }.getOrNull().orEmpty().ifEmpty { url.trim().removePrefix("https://").removePrefix("http://").substringBefore('/') }

    fun validUrl(url: String): Boolean = runCatching { val u = java.net.URI(url.trim()); (u.scheme == "https" || u.scheme == "http") && !u.host.isNullOrBlank() }.getOrDefault(false)

    fun memLine(status: app.caboose.mem.MemStatus, why: String = app.caboose.mem.MemHub.why): Pair<LampTone, String> = when (status) {
        app.caboose.mem.MemStatus.Connected -> LampTone.Green to "Connected"
        app.caboose.mem.MemStatus.Checking -> LampTone.Amber to "Checking"
        app.caboose.mem.MemStatus.Unreachable -> LampTone.Red to why.ifBlank { "Cannot reach Mem." } + " Using local memory."
        app.caboose.mem.MemStatus.KeyRefused -> LampTone.Red to "Mem refused the key."
        app.caboose.mem.MemStatus.NotChecked -> LampTone.Grey to "Not checked"
    }
}
