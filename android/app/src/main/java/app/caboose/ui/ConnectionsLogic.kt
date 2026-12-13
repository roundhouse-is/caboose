package app.caboose.ui

import app.caboose.net.BeginResult
import app.caboose.net.McpState
import app.caboose.net.ServerStatus

enum class LampTone { Green, Amber, Red, Grey }

/** What one server row shows: a lamp, a text tag and one line. Colour is never the only signal. */
data class RowView(val tone: LampTone, val tag: String, val line: String, val pulse: Boolean = false)

enum class CatalogueKind { SignIn, Key }
data class CatalogueEntry(val name: String, val url: String, val kind: CatalogueKind, val blurb: String)

object ConnectionsLogic {
    /** What to say after a tap on Sign in, so that it never ends without a word. */
    fun signInLine(r: BeginResult?): String? = when (r) {
        null, BeginResult.NoAuthRequired -> null
        BeginResult.Launched -> "Finish signing in in the browser."
        is BeginResult.NeedsClientId -> "This server needs a client id from its provider. ${r.reason}".trim()
        is BeginResult.Failed -> "Sign-in did not start. ${r.reason}".trim()
    }

    /** Public addresses only. Nothing here carries a key or a client id. */
    val catalogue = listOf(
        CatalogueEntry("alphaXiv", "https://api.alphaxiv.org/mcp/v1", CatalogueKind.SignIn, "Search and read research papers. Sign in with your alphaXiv account."),
        CatalogueEntry("Readwise", "https://mcp2.readwise.io/mcp", CatalogueKind.SignIn, "Your highlights and Reader library. Sign in with your Readwise account."),
        // Address and bearer key: https://kagi.com/api/docs/openapi/section/mcp
        CatalogueEntry("Kagi Search", "https://mcp.kagi.com/mcp", CatalogueKind.Key, "Search with your own Kagi key. Optional. Search already works without it."),
    )

    fun rowView(st: ServerStatus, toolCount: Int?, checking: Boolean = false): RowView = when {
        st.state == McpState.Disabled -> RowView(LampTone.Grey, "OFF", "Off. Tools are not offered.")
        checking || st.state == McpState.Discovering -> RowView(LampTone.Amber, "CHECKING", "Checking the address", pulse = true)
        st.state == McpState.Added -> if (toolCount == null) RowView(LampTone.Amber, "CHECKING", "Checking the address", pulse = true) else connected(toolCount)
        st.state == McpState.NeedsSignIn -> RowView(LampTone.Amber, "SIGN IN", signInLine(st.detail))
        st.state == McpState.Connected -> connected(toolCount)
        st.state == McpState.Degraded -> RowView(LampTone.Amber, "PARTIAL", st.detail.ifBlank { "Reachable, slow or some tools failed" })
        else -> RowView(LampTone.Red, "FAULT", "Cannot connect. " + why(st.detail))
    }

    /** The network library's message in words. Anything else is shown as it came. */
    fun why(detail: String): String = when {
        detail.isBlank() -> "No reason given."
        detail.startsWith("Failed to connect to") -> "Nothing answers at this address. Check that the server is on."
        detail.startsWith("Unable to resolve host") -> "This address was not found. Check it, and check your connection."
        else -> detail
    }

    private fun connected(n: Int?) = RowView(LampTone.Green, "READY", if (n == null) "Connected" else if (n == 1) "1 tool" else "$n tools")

    private fun signInLine(detail: String) = when {
        detail.isBlank() || detail == "Sign in" -> "Sign in to use this server"
        detail.contains("expired", true) -> "Sign-in expired. Sign in again."
        detail.contains("cancel", true) -> "Sign-in cancelled."
        detail == "Waiting for the browser" -> "Waiting for the browser"
        else -> detail
    }

    fun host(url: String): String = runCatching { java.net.URI(url.trim()).host }.getOrNull().orEmpty().ifEmpty { url.trim().removePrefix("https://").removePrefix("http://").substringBefore('/') }

    fun validUrl(url: String): Boolean = runCatching { val u = java.net.URI(url.trim()); (u.scheme == "https" || u.scheme == "http") && !u.host.isNullOrBlank() }.getOrDefault(false)

    fun memLine(status: app.caboose.mem.MemStatus): Pair<LampTone, String> = when (status) {
        app.caboose.mem.MemStatus.Connected -> LampTone.Green to "Connected"
        app.caboose.mem.MemStatus.Checking -> LampTone.Amber to "Checking"
        app.caboose.mem.MemStatus.Unreachable -> LampTone.Red to "Cannot reach Mem. Using local memory."
        app.caboose.mem.MemStatus.KeyRefused -> LampTone.Red to "Mem refused the key."
        app.caboose.mem.MemStatus.NotChecked -> LampTone.Grey to "Not checked"
    }
}
