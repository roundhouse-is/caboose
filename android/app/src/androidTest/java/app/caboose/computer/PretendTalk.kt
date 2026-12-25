package app.caboose.computer

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.net.Http
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.Assume.assumeTrue
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A talk with a pretend computer of the desktop project, a program for developers that CI does not have. Each talk needs a program of its own
 * that was just started: `am instrument -e pretend_<name> <window>,<door>`, the two addresses it prints. Without them the talk is skipped.
 * Everything that is asked goes into the log of the run, with what came and whether that was right. A wrong one does not end the talk.
 */
class PretendTalk(private val name: String, /** The contract in the path. */ var contract: Int = 3) {
    private val given = InstrumentationRegistry.getArguments().getString("pretend_$name")?.split(',')
        .also { assumeTrue("Skipped: no pretend computer. Give pretend_$name.", it?.size == 2) }!!
    private val window = given[0]
    val door = given[1]
    lateinit var met: PlainLine.Met
    var book = ComputerBook()
    val now get() = System.currentTimeMillis() / 1000

    // What was asked and what came

    private var right = 0
    private val wrong = mutableListOf<String>()
    fun <T> expect(asked: String, want: T, got: T) {
        val ok = want == got
        fun short(v: T) = v.toString().replace(Regex("""app\.caboose\.computer\.Computer[A-Za-z]*\$([A-Za-z]+)@[0-9a-f]+"""), "$1").let { if (it.length > 160) it.take(160) + " ..." else it }
        if (ok) right++ else wrong += "$asked: wanted ${short(want)}, came ${short(got)}"
        InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply { putString("talk", "$name | $asked | ${short(got)} | ${if (ok) "right" else "WRONG, wanted ${short(want)}"}") })
    }
    fun ends() { if (wrong.isNotEmpty()) throw AssertionError("$right right, ${wrong.size} wrong:\n" + wrong.joinToString("\n")) }

    /** Until it is there. The bound is only for a failure. */
    fun <T : Any> soon(what: String, look: () -> T?): T {
        val bound = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < bound) look()?.let { return it }
        throw AssertionError("$name: $what did not happen")
    }

    // The two sides

    fun send(rq: Request.Builder, body: String?, inside: Boolean = true): Response =
        Http.client.newCall(rq.apply { if (body != null) post(body.toRequestBody("application/json".toMediaType())); if (inside) header("Authorization", "Bearer ${met.key}") }.build()).execute()
    private fun Response.text() = use { it.body.string() }
    fun inside(path: String) = Request.Builder().url("$door/caboose/$path")

    private fun atTheWindow(path: String, body: String) = send(Request.Builder().url("$window/api/$path"), body, false).use { if (it.code != 204) throw AssertionError("$name: $path $body gave ${it.code}") }
    private fun view(path: String) = Json.parseToJsonElement(send(Request.Builder().url("$window/api/$path"), null, false).text())
    private fun does(path: String, kind: String, more: Map<String, Any?>) = atTheWindow(path, json(mapOf("kind" to kind) + more).toString())
    private fun json(v: Any?): JsonElement = when (v) { is Boolean -> JsonPrimitive(v); is Number -> JsonPrimitive(v); null -> JsonNull; is List<*> -> JsonArray(v.map(::json)); is Map<*, *> -> JsonObject(v.entries.associate { "${it.key}" to json(it.value) }); else -> JsonPrimitive("$v") }
    fun intends(kind: String, vararg more: Pair<String, Any?>) = does("intent", kind, more.toMap())
    fun happens(kind: String, vararg more: Pair<String, Any?>) = does("happen", kind, more.toMap())
    /** The AI of the computer itself, or this service, for all phones. */
    fun switches(on: Boolean, service: String? = null) =
        intends("setSharing", "source" to if (service == null) mapOf("kind" to "computer") else mapOf("kind" to "service", "service" to service.toInt()), "on" to on)
    fun addsAService() {
        intends("addService"); intends("moreBrands"); intends("pickBrand", "id" to "fernwood"); intends("tryKey", "key" to "fw-example-key")
        happens("timePasses", "seconds" to 10); stepIs("works"); intends("yes")
    }
    fun folders(kind: String, vararg more: Pair<String, Any?>) = does("door/folders", kind, mapOf("phone" to met.phone) + more)
    /** [look] is the time in milliseconds for all files of a look. */
    fun pace(holds: Boolean, look: Int = 30_000) = atTheWindow("door/pace", """{"milliseconds":0,"holds":$holds,"lookMilliseconds":$look}""")
    fun cutAfter(bytes: Int) = atTheWindow("door/cut", """{"phone":${met.phone},"after":$bytes}""")
    fun arrived(id: String) = view("door").jsonArray.map { it.jsonObject }.firstOrNull { it["request"]!!.jsonPrimitive.content == id }?.get("times")?.jsonPrimitive?.int ?: 0
    /** A work is in the middle of a file. */
    fun atAFile() { soon("a file under way") { Unit.takeIf { view("door/folders").jsonPrimitive.boolean } } }
    /** The file under way ends, and a pause keeps the next one from beginning. */
    fun endsOneFile() { intends("pause", "length" to "hour"); pace(holds = false); soon("the end of a file") { Unit.takeIf { !view("door/folders").jsonPrimitive.boolean } } }
    private fun step(key: String) = view("view").jsonObject["flow"]?.jsonObject?.get("step")?.jsonObject?.get(key)?.jsonPrimitive?.content
    fun stepIs(kind: String) { soon("the step $kind") { Unit.takeIf { step("kind") == kind } } }
    fun stopThere() = intends("stop", "work" to soon("a work") { view("view").jsonObject["sign"]!!.jsonObject["work"]?.jsonPrimitive?.int })

    fun code(): String { intends("addPhone"); return shownCode() }
    fun shownCode(): String { intends("typeCode"); return ContractRules.typedCode(step("code")!!.lowercase())!! }
    fun meet(code: String): Refusal.Code? = try { met = runBlocking { PlainLine(door).meet(code) }; null } catch (e: PlainLine.Refused) { e.refusal?.code }

    fun hello(wait: Int = 0): ComputerHello = ContractReading.read(send(inside("hello?wait=$wait"), null).text())!!
    fun state(): ComputerState = ContractReading.read(send(inside("$contract/state"), null).text())!!
    private var calls = 0
    fun call(call: ComputerCall, id: String = "k-${++calls}"): ComputerCallResult =
        ContractReading.read<ComputerAnswered>(send(inside("$contract/call"), Json.encodeToString(ComputerCalled(id, call))).text())!!.result
    fun introduces(pickKey: String? = null) = call(ComputerCall.Introduce(ComputerIntroduce(ContractRules.SPEAKS, pickKey, lacks = listOf("chat", "photos"), ownVoice = true)))

    /** The computer's answer, then the person compares the words on the phone. */
    fun paired(hello: ComputerHello) { book = book.meets(met.computer, "p-1", typed = true).connected(met.computer, "p-1", hello, now).theyMatch(met.computer, "p-1", now) }

    /** In, and with an AI: it is off until somebody switches it on, and the download begins only once a phone is there. */
    fun connects() {
        meet(code()); intends("yes")
        paired(hello(30))
        introduces(); switches(true)
        happens("timePasses", "seconds" to 7200); intends("no")
        soon("an AI") { state().takeIf { it.ai.state == ComputerAiState.Ready } }
    }

    // Questions

    class Got(val bytes: ByteArray, val status: Int?, val by: String?) {
        private val said = bytes.decodeToString().lines().filter { it.startsWith("data:") }.map { it.removePrefix("data:").trim() }
        /** The last line may be cut in the middle. */
        val text = said.mapNotNull { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }.joinToString("") {
            it["choices"]!!.jsonArray[0].jsonObject["delta"]!!.jsonObject["content"]?.jsonPrimitive?.content.orEmpty()
        }
        val whole = said.lastOrNull() == "[DONE]"
        val refusal = if (status in 200..299) null else Refusal.read(bytes.decodeToString())
        operator fun plus(rest: Got) = Got(bytes + rest.bytes, rest.status, rest.by)
    }

    fun got(rq: Request.Builder, body: String? = null): Got {
        val came = ByteArrayOutputStream()
        val r = try { send(rq, body) } catch (_: IOException) { return Got(came.toByteArray(), null, null) }
        r.use { try { it.body.byteStream().copyTo(came) } catch (_: IOException) { } }
        return Got(came.toByteArray(), r.code, r.header("caboose-by"))
    }

    /** [of] is whom it is for, such as `computer` or `service/4`. */
    fun ask(id: String?, keep: Boolean = true, purpose: String? = null, of: String = "answers") =
        got(Request.Builder().url("$door/v1/chat/completions").apply { id?.let { header("Caboose-Request", it) }; if (keep) header("Caboose-Keep", "1"); purpose?.let { header("Caboose-For", it) } },
            """{"model":"$of","stream":true,"messages":[{"role":"user","content":"Pack for three rainy days in March"}]}""")
    fun takeUp(id: String, from: Int = 0) = got(inside("$contract/${ContractRules.answerPath(id)}?from=$from"))
    /** The way of the chat, over the same door. [PlainLine] has no questions, because no screen of a debug build asks one there. */
    fun line(): ComputerLine = object : ComputerLine by PlainLine(door).with(met.key)!! {
        override suspend fun question(contract: Int, id: ComputerId, body: String?, from: Long, use: AskFor, take: suspend (ByteArray) -> Unit): Boolean? {
            val rq = if (body == null) inside("$contract/${ContractRules.answerPath(id)}?from=$from") else
                Request.Builder().url("$door/v1/chat/completions").header("Caboose-Request", id).header("Caboose-For", use.word).apply { if (use.kept) header("Caboose-Keep", "1") }
            send(rq, body).use { r ->
                if (!r.isSuccessful) r.body.string().let { said -> throw Refusal.read(said)?.let(::ComputerRefused) ?: ComputerServiceFault(r.code, said) }
                val piece = ByteArray(64); val from = r.body.byteStream()
                while (true) { val n = from.read(piece); if (n < 0) return true; take(piece.copyOf(n)) }
            }
        }
    }
    /** The phone has it all, or somebody pressed Stop. */
    fun drop(id: String) = got(inside("$contract/${ContractRules.answerPath(id)}").delete()).status

    // Works

    fun photos(from: Int, to: Int = from, folder: String = "f-1") = (from..to).map { ComputerPick(folder, "IMG_%04d.jpg".format(it)) }
    fun picks(vararg paths: String) = paths.map { ComputerPick("f-1", it) }
    fun smaller(from: List<ComputerPick>) = ComputerWhatJobInner(ComputerJob.SmallerPhotos(ComputerJobSmallerPhotosInner(1600)), from)
    fun breaks(path: String, why: String?) = folders("fileIsBroken", "folder" to "f-1", "path" to path, "why" to why)
    fun adds(path: String) = folders("fileIsAdded", "folder" to "f-1", "path" to path)
    fun start(work: String, job: ComputerWhatJobInner) = start(work, ComputerWhat.Job(job))
    fun start(work: String, what: ComputerWhat) = call(ComputerCall.Start(ComputerStart(work, what)))
    fun stop(work: String) = call(ComputerCall.Stop(ComputerCallStopInner(work)))
    fun list(work: String, after: String? = null) = call(ComputerCall.ShowList(ComputerCallShowListInner(work, after)))
    fun undo(did: String) = call(ComputerCall.Undo(ComputerCallUndoInner(did)))
    fun seen(news: Long) = call(ComputerCall.Seen(ComputerCallSeenInner(news)))
    fun allow(work: String, ok: String, yes: Boolean, rule: Boolean) = call(ComputerCall.Allow(ComputerAllow(work, ok, yes, rule)))
    fun own() = (call(ComputerCall.List(ComputerList("own", ""))) as ComputerCallResult.Page).content.items
    /** Several files of one work lie in a folder. */
    fun ownFiles() = own().sumOf { it.files ?: 1 }
    fun why(r: ComputerCallResult) = (r as? ComputerCallResult.Fault)?.content?.why

    /** What the app itself keeps of this computer, with the real key. */
    fun stored(dir: File): ComputerStore = ComputerStore(dir.apply { deleteRecursively() }).also {
        val pairing = it.meets(met.computer, met.key, typed = true)
        it.connected(met.computer, pairing, hello(), now); it.theyMatch(met.computer, pairing, now)
    }
    /** What came over the live line, and was shown up to [shown]. */
    fun ComputerStore.heard(live: Live, shown: Long) {
        change(met.computer, book[met.computer]!!.pairing) { live.heard.fold(it) { b, l -> b.hears(met.computer, l, now).book }.shown(met.computer, shown) }
    }

    fun known() = book[met.computer]!!
    fun stands(connected: Boolean = true) = Standing.of(known(), network = true, connected = connected, turn = null, key = KeyIs.There, now = now)
    fun work(id: String) = known().state?.works?.firstOrNull { it.work == id }

    /** The live line, each message put into the book. */
    inner class Live {
        private val lines = LinkedBlockingQueue<String>()
        val news = mutableListOf<ComputerNews>()
        val heard = mutableListOf<ComputerLive>()
        val turns = mutableListOf<ComputerTurn>()
        init {
            val r = send(inside("$contract/live?after=${known().seen}"), null)
            if (r.code != 200) throw AssertionError("$name: the live line gave ${r.code}")
            thread(isDaemon = true) {
                try { r.use { while (true) { val l = r.body.source().readUtf8Line() ?: break; if (l.startsWith("data:")) lines.put(l.removePrefix("data:").trim()) } } } catch (_: IOException) { }
                lines.put("")
            }
        }

        /** The next message, or false when the line has ended. The bound is only for a failure. */
        private fun hears(): Boolean {
            val line = lines.poll(20, TimeUnit.SECONDS) ?: throw AssertionError("$name: the live line says nothing")
            if (line.isEmpty()) return false
            val live = ContractReading.read<ComputerLive>(line) ?: throw AssertionError("$name: a message cannot be read")
            heard += live
            val now = book.hears(met.computer, live, now)
            book = now.book
            now.news?.let { news += it.news }
            (live as? ComputerLive.Turn)?.let { turns += it.content }
            return true
        }

        fun <T : Any> until(what: String, look: () -> T?): T {
            while (true) { look()?.let { return it }; if (!hears()) throw AssertionError("$name: the line ended before $what") }
        }
        fun until(want: Standing) { until("$want") { Unit.takeIf { stands() == want } } }
        fun over(id: String) = until("the end of $id") { work(id)?.takeIf(WorkRules::isOver) }
        fun card(id: String, not: Set<String> = emptySet()) = until("a card of $id") { (work(id)?.state as? ComputerWorkState.NeedsOk)?.content?.takeIf { it.ok !in not } }
        fun did(work: String) = until("the record of $work") { news.filterIsInstance<ComputerNews.Did>().firstOrNull { it.content.work == work }?.content }
        fun switchedOff(service: String?) = until("the news that $service is off") { heard.filterIsInstance<ComputerLive.News>().map { it.content }.lastOrNull { n -> (n.news as? ComputerNews.SwitchedOff)?.content?.let { it.service == service } == true } }
        fun untilItEnds() { while (hears()) { } }
    }
}
