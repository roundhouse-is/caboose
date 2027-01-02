package app.caboose.agent

import app.caboose.data.ModelServer
import app.caboose.net.Rh
import app.caboose.net.RhModel
import app.caboose.net.listFingerprint
import app.caboose.realtime.RtProbe
import app.caboose.realtime.RtProbeAnswer
import app.caboose.realtime.RtProbeWire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * The background search for realtime voice on any OpenAI-compatible server. A server is asked once per address and key whether it has
 * a realtime endpoint; when the list states nothing, models are probed a bounded number at a time and a model that opened a session is
 * marked realtime exactly as a stated one is. Results are kept like refusals, see [RtProbe.no]: what passes is asked again with the next list.
 */
object RealtimeProbe {
    private data class Memo(val answer: RtProbeAnswer, val until: Long, val key: Int)

    private val servers = ConcurrentHashMap<String, Memo>()
    private val models = ConcurrentHashMap<String, Memo>()
    /** Models already tried for one unchanged list, so a reload never repeats a probe and the bound holds for that list. */
    private val books = ConcurrentHashMap<String, MutableSet<String>>()
    /** llama.cpp models already queried for `/props` voices for one unchanged list, and lists whose bounded pass finished in this run. */
    private val ttsBooks = ConcurrentHashMap<String, MutableSet<String>>()
    private val ttsDone: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val active = ConcurrentHashMap<String, Job>()

    /** For tests: a clock and bounds they can move. */
    @Volatile var clock: () -> Long = { System.currentTimeMillis() }
    @Volatile var timeoutMs: Long = RtProbe.TIMEOUT_MS
    @Volatile var spreadMs: Long = RtProbe.SPREAD_MS

    fun forget() {
        asked.clear(); servers.clear(); models.clear(); books.clear(); ttsBooks.clear(); ttsDone.clear(); active.clear()
    }

    fun sourceOf(list: SavedList): String = list.source.ifEmpty { listFingerprint(list.models) }

    /** True while a probe that belongs to this list has something left to do. */
    fun busy(list: SavedList, sv: ModelServer): Boolean {
        val source = sourceOf(list)
        return active.containsKey(key(sv, source))
    }

    private fun key(sv: ModelServer, source: String) = sv.url.trimEnd('/') + "|" + sv.key.hashCode() + "|" + source

    private fun needsProbe(list: SavedList): Boolean {
        if (list.models.isEmpty()) return false
        // What the list states is a fact and needs no probe.
        if (list.models.any { it.realtime && !it.probed }) return false
        // An unchanged list that already found a realtime model is not probed again.
        if (list.probed.isNotEmpty() || list.models.any { it.realtime && it.probed }) return false
        return true
    }

    private fun ttsCandidates(list: SavedList): List<RhModel> =
        if (list.models.isEmpty()) emptyList()
        else RtProbe.order(list.models.filter { it.llamaCpp && !it.ttsProbed })

    private fun needsVoices(sv: ModelServer, list: SavedList, source: String = sourceOf(list)): Boolean =
        key(sv, source) !in ttsDone && ttsCandidates(list).isNotEmpty()

    /** Starts the probe beside the screen, if this list still has something to ask. [onVoices] gets llama.cpp `/props` voices for chat rows; [onFound] gets the models that opened a realtime session, each with its voices. */
    fun start(
        scope: CoroutineScope,
        sv: ModelServer,
        list: SavedList,
        onVoices: (found: Map<String, List<String>>, source: String) -> Unit = { _, _ -> },
        onFound: (found: Map<String, List<String>>, source: String) -> Unit,
    ) {
        val source = sourceOf(list)
        if (!needsProbe(list) && !unasked(sv, list) && !needsVoices(sv, list, source)) return
        val k = key(sv, source)
        if (active.containsKey(k)) return
        val job = scope.launch(start = CoroutineStart.LAZY) { run(sv, list, source, onVoices, onFound) }
        val was = active.putIfAbsent(k, job)
        if (was != null) { job.cancel(); return }
        job.invokeOnCompletion { active.remove(k, job) }
        job.start()
    }

    /** The work itself, suspend so a test can wait for its end without a sleep. */
    suspend fun run(
        sv: ModelServer,
        list: SavedList,
        source: String = sourceOf(list),
        onVoices: (found: Map<String, List<String>>, source: String) -> Unit = { _, _ -> },
        onFound: (found: Map<String, List<String>>, source: String) -> Unit,
    ) {
        val queried = mutableSetOf<String>()
        if (unasked(sv, list)) {
            queried += list.probed
            voices(sv, list.probed).takeIf { v -> v.values.any { it.isNotEmpty() } }?.let { onFound(it, source) }
        }
        if (needsProbe(list)) {
            val kh = sv.key.hashCode()
            val now = clock()
            val cached = servers[sv.url]?.takeIf { it.key == kh && it.until > now }?.answer
            val endpoint = cached ?: RtProbeWire.endpoint(sv, timeoutMs).also { answer ->
                if (answer != RtProbeAnswer.UNKNOWN) {
                    servers[sv.url] = Memo(answer, if (answer == RtProbeAnswer.REFUSED) Long.MAX_VALUE else now + RtProbe.DAY_MS, kh)
                }
            }
            if (endpoint == RtProbeAnswer.YES) {
                val listKey = key(sv, source)
                val started = books.computeIfAbsent(listKey) { java.util.Collections.synchronizedSet(mutableSetOf()) }
                val found = mutableListOf<String>()
                var first = true
                for (m in RtProbe.order(list.models)) {
                    val id = m.id
                    val memo = models[sv.url + "|" + id]?.takeIf { it.key == kh && it.until > clock() }
                    if (memo != null) {
                        if (memo.answer == RtProbeAnswer.YES && id !in found) found += id
                        continue
                    }
                    val already = id in started
                    if (!already) {
                        val room = synchronized(started) { if (started.size < RtProbe.MAX_PROBES) { started.add(id); true } else false }
                        if (!room) continue
                    }
                    if (!first && spreadMs > 0) delay(spreadMs)
                    first = false
                    val answer = RtProbeWire.model(sv, id, timeoutMs)
                    if (answer != RtProbeAnswer.UNKNOWN) {
                        val until = if (answer == RtProbeAnswer.REFUSED) Long.MAX_VALUE else clock() + RtProbe.DAY_MS
                        models[sv.url + "|" + id] = Memo(answer, until, kh)
                    }
                    if (answer == RtProbeAnswer.YES && id !in found) found += id
                }
                if (found.isNotEmpty()) {
                    queried += found
                    onFound(voices(sv, found), source)
                }
            }
        }
        if (needsVoices(sv, list, source)) {
            val listKey = key(sv, source)
            val started = ttsBooks.computeIfAbsent(listKey) { java.util.Collections.synchronizedSet(mutableSetOf()) }
            val found = linkedMapOf<String, List<String>>()
            var first = queried.isEmpty()
            for (m in ttsCandidates(list)) {
                val id = m.id
                val allowed = synchronized(started) {
                    val already = id in started
                    already || (started.size < RtProbe.MAX_PROBES && started.add(id))
                }
                if (!allowed) continue
                if (id in queried) continue
                if (!first && spreadMs > 0) delay(spreadMs)
                first = false
                queried += id
                val listed = withTimeoutOrNull(timeoutMs) { Rh(sv).propsVoices(id) }.orEmpty()
                if (listed.isNotEmpty()) found[id] = listed
            }
            ttsDone += listKey
            if (found.isNotEmpty()) onVoices(found, source)
        }
    }

    /** Found by an earlier version, which did not ask for the voices: they are asked for once while the app runs. */
    private fun unasked(sv: ModelServer, list: SavedList) = list.probed.isNotEmpty() && list.models.none { it.speaks } && sv.url !in asked
    private val asked: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The voices the server names for each model that talks. With one it reads text aloud too. */
    private suspend fun voices(sv: ModelServer, ids: List<String>): Map<String, List<String>> {
        asked += sv.url
        return ids.associateWith { id -> withTimeoutOrNull(timeoutMs) { Rh(sv).propsVoices(id) }.orEmpty() }
    }
}
