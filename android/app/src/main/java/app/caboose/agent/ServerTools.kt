package app.caboose.agent

import app.caboose.data.KeyShut
import app.caboose.data.McpServer
import app.caboose.net.McpClient
import app.caboose.net.McpTool
import app.caboose.net.RhException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * The connections and tool lists of the MCP servers, shared by every chat and screen, so that Refresh tools, Sign out and an
 * edited server reach a chat that is already open.
 *
 * The tool block is at the head of the prompt, so for an open chat it changes only when the user acts. A chat keeps the list each
 * server gave it until [forget] is called for the server. Once the gateway has answered a prompt of the chat ([sent]), that also
 * holds for a server that gave nothing.
 */
class ServerTools(
    private val connect: (McpServer) -> McpClient,
    /** Told of each listing: null when it worked. Never called for a stop. */
    private val report: (String, Throwable?) -> Unit,
    /** How long a message waits for one server. The servers are asked together, so this is the most it waits for all of them. */
    private val waitMs: Long = 8_000,
    /** How long a server that failed is left alone before another chat asks it again. */
    private val restMs: Long = 120_000,
    private val now: () -> Long = System::currentTimeMillis,
    /** Told of the address of a server that the user acted on. */
    private val acted: (String) -> Unit = {},
    /** Extra cache key (such as temporary-chat proxy URL) so changing it recreates the client. */
    private val key: (McpServer) -> String = { "" },
) {
    private class Held(val url: String, val token: String, val ctxKey: String, val client: McpClient)
    private val clients = ConcurrentHashMap<Long, Held>()
    private val lists = ConcurrentHashMap<Long, List<McpTool>>()
    private val failed = ConcurrentHashMap<Long, Long>()
    private val acts = ConcurrentHashMap<Long, Int>()
    private val locks = ConcurrentHashMap<Long, Mutex>()
    private val sent = ConcurrentHashMap.newKeySet<String>()
    /** Per chat and server: the list that chat carries, and how often the user had acted on the server by then. */
    private val carried = ConcurrentHashMap<Pair<String, Long>, Pair<Int, List<McpTool>>>()
    /** Per chat and server: the name of one whose key or sign-in did not open for the last message, and why. */
    private val shut = ConcurrentHashMap<Pair<String, Long>, Pair<String, String>>()

    fun client(s: McpServer): McpClient = key(s).let { k ->
        clients.compute(s.id) { _, h -> h?.takeIf { it.url == s.url && it.token == s.token && it.ctxKey == k } ?: Held(s.url, s.token, k, connect(s)) }!!.client
    }

    /** The user changed, refreshed or signed out of this server: the next message of every chat sees it as it then is. */
    fun forget(id: Long) { acts.merge(id, 1, Int::plus); clients.remove(id)?.let { acted(it.url) }; lists.remove(id); failed.remove(id) }

    /** The last tool list of this server, without asking it again. */
    fun cached(id: Long): List<McpTool>? = lists[id]

    /**
     * Said to the model when a service could not be asked for this message of [chat], because its key or its sign-in did not open.
     * [only] are the tools of a run: it hears of no other service.
     */
    fun shutTail(chat: String, only: Set<String>? = null): String = shut.filterKeys { it.first == chat }.toSortedMap(compareBy { it.second }).values
        .filter { (name, _) -> only?.any { it.startsWith(ToolLevels.toolName(name, "")) } != false }
        .joinToString("") { (name, why) -> "\n\n[$name cannot be used in this answer. $why If the question needs it, tell the user so.]" }

    /** The gateway has read a prompt of [chat], so what stands in its tool block stays. */
    fun sent(chat: String) { sent += chat }

    /** The phone was offline: that was not the servers' fault, so they are asked again with the next message. */
    fun offline() { failed.clear() }

    /** The list as the Tools screen shows it: always asks when there is none, and tells why it cannot. */
    suspend fun list(s: McpServer, refresh: Boolean = false, limitMs: Long = 30_000): List<McpTool> {
        if (refresh) forget(s.id)
        return locks.computeIfAbsent(s.id) { Mutex() }.withLock {
            lists[s.id]?.let { return@withLock it }
            val act = acts[s.id] ?: 0
            try {
                val l = try { withTimeout(limitMs) { client(s).tools() } } catch (e: TimeoutCancellationException) { throw RhException("The service did not answer in time.") }
                // An answer from before the user acted is out of date.
                ToolNames.learn(s.name, l)
                if ((acts[s.id] ?: 0) == act) { lists[s.id] = l; failed.remove(s.id); report(s.url, null) }
                l
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { if (e !is KeyShut) failed[s.id] = now(); report(s.url, e); throw e }
        }
    }

    /** The tools of [servers] for one message of [chat]. [signedOut] servers are not asked. A blank [chat] carries nothing. */
    suspend fun forChat(chat: String, servers: List<McpServer>, signedOut: (McpServer) -> Boolean): List<Pair<McpServer, List<McpTool>>> = coroutineScope {
        shut.keys.removeAll { it.first == chat }
        servers.map { s -> async { s to one(chat, s, signedOut) } }.awaitAll()
    }

    private suspend fun one(chat: String, s: McpServer, signedOut: (McpServer) -> Boolean): List<McpTool> {
        val key = chat to s.id; val act = acts[s.id] ?: 0
        // A sign-in that ran out does not take the tools from an open chat: a call then says to sign in.
        if (chat.isNotEmpty()) carried[key]?.let { (at, l) -> if (at == act && (l.isNotEmpty() || chat in sent)) return l }
        // Not kept for the chat, so that signing in brings the tools.
        if (signedOut(s)) return emptyList()
        val l = lists[s.id] ?: if (failed[s.id]?.let { now() - it < restMs } == true) emptyList()
            // The outer limit is for a wait behind the Tools screen, which allows a server more time.
            else try { withTimeoutOrNull(waitMs + 500) { list(s, limitMs = waitMs) }.orEmpty() } catch (e: CancellationException) { throw e
            // Neither kept for the chat nor left alone for a while: the next message can open what this one could not.
            } catch (e: KeyShut) { shut[key] = s.name to e.message.orEmpty(); return emptyList()
            } catch (e: Exception) { if (signedOut(s)) return emptyList(); emptyList() }
        if (chat.isNotEmpty()) carried[key] = act to l
        return l
    }
}
