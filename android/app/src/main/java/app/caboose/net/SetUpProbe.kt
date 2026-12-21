package app.caboose.net

import app.caboose.skills.SetUpLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Asks an address whether it is a service Caboose can use, without adding it: one look of the MCP client at it.
 * See docs/design/set-up-from-link.md.
 */
object SetUpProbe {
    sealed interface Result {
        data class Ready(val name: String, val about: String, val tools: Int) : Result
        data class SignIn(val name: String) : Result
        /** The service speaks only a newer MCP than this client. */
        data class Newer(val name: String) : Result
        data object None : Result
    }

    private const val LIMIT_MS = 15_000L

    suspend fun probe(url: String, http: okhttp3.OkHttpClient = Http.client): Result {
        val host = SetUpLink.nameOf("", "", url)
        val c = McpClient(url, "", http = http)
        return try { withTimeoutOrNull(LIMIT_MS) { look(c, url, host) } ?: Result.None }
        catch (e: CancellationException) { throw e }
        catch (e: RhException) { if (e.message == McpClient.NEWER) Result.Newer(host) else Result.None }
        catch (_: Exception) { Result.None }
    }

    private suspend fun look(c: McpClient, url: String, host: String): Result {
        if (c.probe().signIn) return Result.SignIn(host)
        // The probe lists the tools to see that they come; the count is for the card.
        val tools = c.tools().size
        fun s(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.contentOrNull.orEmpty()
        val info = c.said?.get("serverInfo") as? JsonObject
        return Result.Ready(SetUpLink.nameOf(s(info, "title"), s(info, "name"), url), SetUpLink.about(s(info, "description"), s(c.said, "instructions")), tools)
    }
}
