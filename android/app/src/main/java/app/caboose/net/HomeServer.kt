package app.caboose.net

import app.caboose.data.Address
import app.caboose.data.ModelServer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Finds the model server on a computer whose address was typed. It asks that one address only, and first without
 * the key: only the server that is chosen gets to see it. Which program it is comes from [HomeReader].
 */
object HomeServer {
    /** The ports these programs use unless told otherwise, in the order they are preferred when several answer: Lemonade, Ollama, LM Studio, llama.cpp and LocalAI, Jan, vLLM, KoboldCpp. */
    val PORTS = listOf(13305, 11434, 1234, 8080, 1337, 8000, 5001)
    private const val WAIT_MS = 8_000L
    /** How long the other ports may still take once one has answered with models. A firewall lets them run into [WAIT_MS]. */
    private const val MORE_MS = 3_000L

    /** [others] are further servers that answered on the same computer. */
    data class Found(val url: String, val found: Checked, val others: List<String> = emptyList(), val program: HomeProgram? = null)

    /** "localhost" and its kin name the phone, not the computer. */
    fun isPhone(raw: String): Boolean = host(raw).let { it == "localhost" || it == "::1" || it == "0.0.0.0" || it.startsWith("127.") }
    private fun host(raw: String) = Address.clean(raw)?.let { Address.host(it.url) }.orEmpty()

    /** True when a port was typed, so that nothing has to be tried. */
    fun hasPort(raw: String): Boolean { val t = raw.trim().substringAfter("://").substringBefore('/'); return Regex(":\\d+$").containsMatchIn(t) && (t.startsWith("[") || t.count { it == ':' } == 1) }

    /** The addresses to ask, the most likely first. A home server speaks http, so that goes before https when no scheme was typed. */
    fun candidates(raw: String): List<String> {
        val t = raw.trim(); val c = Address.clean(t) ?: return emptyList()
        val http = Address.http(c.url)
        if (hasPort(t)) return if (c.guessed) listOf(http, c.url) else listOf(c.url)
        val base = http.toHttpUrlOrNull() ?: return listOf(c.url)
        val usual = PORTS.map { base.newBuilder().port(it).build().toString().trimEnd('/') }
        return if (c.guessed) usual + http + c.url else listOf(c.url) + usual
    }

    suspend fun find(raw: String, key: String, program: suspend (ModelServer) -> HomeProgram? = { Rh(it).program() }, look: suspend (ModelServer) -> Checked = { Rh(it).look() }): Found {
        val urls = candidates(raw); if (urls.isEmpty()) return Found(raw.trim(), Checked.BadAddress)
        suspend fun ask(u: String, key: String) = withTimeoutOrNull(WAIT_MS) { look(ModelServer("", u, key = key)) } ?: Checked.NoAnswer
        val all = coroutineScope {
            val came = Channel<Pair<String, Checked>>(Channel.UNLIMITED)
            val asks = urls.map { u -> launch { came.send(u to ask(u, "")) } }
            val got = LinkedHashMap<String, Checked>()
            while (got.size < urls.size) {
                val next = if (got.values.any { it is Checked.Listed }) withTimeoutOrNull(MORE_MS) { came.receive() } ?: break else came.receive()
                got[next.first] = next.second
            }
            asks.forEach { it.cancel() }
            urls.map { it to (got[it] ?: Checked.NoAnswer) }
        }
        // On a port nobody typed, an answer without a model list is some other program, such as the page of a router.
        val port = hasPort(raw)
        val best = all.minBy { rank(it.second, port) }.let { if (it.second == Checked.NeedsKey && key.isNotBlank()) it.first to ask(it.first, key) else it }
        val lists = all.filter { it.second is Checked.Listed || it.second == Checked.Empty }.map { it.first }
        return Found(best.first, if (!port && best.second == Checked.NoList) Checked.NotAServer else best.second, lists - best.first,
            (best.second as? Checked.Listed)?.list?.program ?: if (best.second == Checked.Empty) withTimeoutOrNull(WAIT_MS) { program(ModelServer("", best.first, key = key)) } else null)
    }

    private fun rank(c: Checked, port: Boolean) = if (c.keyRefused) 2 else when (c) {
        is Checked.Listed -> 0; Checked.Empty -> 1; Checked.NeedsKey, Checked.Refused, Checked.BadKey, Checked.NoPlan -> 2
        Checked.NoList -> if (port) 3 else 5; is Checked.Trouble, is Checked.NotAllowed -> 4
        // A typed port says which program is meant. Without one, a web page beside closed ports says only that the computer is on.
        Checked.NotAServer -> if (port) 5 else 7; Checked.Shut -> 6
        Checked.NoName -> 7; Checked.NoAnswer -> 8; is Checked.Waits, Checked.BadAddress -> 9
    }
}
