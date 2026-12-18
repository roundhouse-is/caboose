package app.caboose.net

import android.util.Log
import app.caboose.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class SpikeRowState(val key: String, val label: String) {
    Pending("pending", "Not tested yet"),
    Passed("passed", "Settled"),
    Fallback("fallback", "Used fallback"),
    Failed("failed", "Failed"),
}

data class KagiSpikeRow(
    val id: String,
    val title: String,
    val fallback: String,
    val state: SpikeRowState = SpikeRowState.Pending,
    val httpStatus: Int? = null,
    val note: String = "",
)

data class KagiSpikeReport(
    val rows: List<KagiSpikeRow> = defaultRows(),
) {
    fun row(id: String): KagiSpikeRow? = rows.firstOrNull { it.id == id }

    fun summaryText(): String = buildString {
        appendLine("Kagi sign-in spike")
        for (r in rows) {
            val http = r.httpStatus?.let { "HTTP $it" } ?: "no HTTP"
            val tail = if (r.note.isNotBlank()) " (${r.note})" else ""
            appendLine("- ${r.id}: ${r.state.key}, $http$tail")
        }
    }.trimEnd()

    companion object {
        const val LOOPBACK = "loopback"
        const val REST_TOKEN = "rest_token"
        const val MCP_SEARCH = "mcp_search"
        const val ERROR_SHAPE = "error_shape"
        const val REFUSED_KEY_INIT = "refused_key_init"

        fun defaultRows(): List<KagiSpikeRow> = listOf(
            KagiSpikeRow(
                id = LOOPBACK,
                title = "Loopback redirect completes after sign-in",
                fallback = "Fallback: device code at account.kagi.com/device",
            ),
            KagiSpikeRow(
                id = REST_TOKEN,
                title = "OAuth token on kagi.com/api/v1/search",
                fallback = "Fallback: search through kagi_search_fetch on MCP",
            ),
            KagiSpikeRow(
                id = MCP_SEARCH,
                title = "MCP search answer and billing fields",
                fallback = "Fallback: show about 1.2 cents and plan count",
            ),
            KagiSpikeRow(
                id = ERROR_SHAPE,
                title = "Family/Team or no-card response shape",
                fallback = "Fallback: words covering both cases",
            ),
            KagiSpikeRow(
                id = REFUSED_KEY_INIT,
                title = "Refused key at MCP initialize vs tools/list",
                fallback = "Fallback: one billed search check",
            ),
        )
    }
}

/**
 * Debug-only ledger for the five "Not known yet" rows of the Kagi sign-in spike.
 * Logs only step ids, outcomes, HTTP status codes and sanitized tags; never tokens, keys or queries.
 */
object KagiSpike {
    private val _report = MutableStateFlow(KagiSpikeReport())
    val report: StateFlow<KagiSpikeReport> = _report

    fun record(id: String, state: SpikeRowState, httpStatus: Int? = null, note: String = "") {
        val safeNote = sanitize(note)
        _report.update { cur ->
            cur.copy(rows = cur.rows.map { r ->
                if (r.id == id) r.copy(state = state, httpStatus = httpStatus, note = safeNote) else r
            })
        }
        if (BuildConfig.DEBUG) {
            val statusPart = httpStatus?.toString() ?: "none"
            val notePart = if (safeNote.isNotEmpty()) " note=$safeNote" else ""
            runCatching { Log.d("CabooseKagi", "step=$id state=${state.key} http=$statusPart$notePart") }
        }
    }

    fun reset() {
        _report.value = KagiSpikeReport()
    }

    internal fun seed(rows: List<KagiSpikeRow>) {
        if (BuildConfig.DEBUG) _report.value = KagiSpikeReport(rows)
    }

    /** Keeps only short ASCII status tokens so no secret, URL query or user text can enter a log. */
    internal fun sanitize(raw: String): String {
        val cleaned = raw.replace(Regex("[^A-Za-z0-9_.:,/= -]"), " ").replace(Regex("\\s+"), " ").trim()
        return cleaned.take(96)
    }
}
