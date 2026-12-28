package app.caboose.eval

import android.app.Application
import android.net.Uri
import android.util.Base64
import app.caboose.agent.Action
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Budget
import app.caboose.agent.ContextWindow
import app.caboose.agent.Catalog
import app.caboose.agent.HtmlText
import app.caboose.agent.Jobs
import app.caboose.agent.PageReading
import app.caboose.agent.Router
import app.caboose.agent.RtRoutes
import app.caboose.agent.RtSetup
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.agent.userImageMessage
import app.caboose.audio.IcuNumbers
import app.caboose.audio.Pcm
import app.caboose.audio.PcmStream
import app.caboose.audio.ReadAloud
import app.caboose.audio.Speakable
import app.caboose.audio.pcmToWav
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.SavedSteps
import app.caboose.data.Prefs
import app.caboose.docs.DocMessage
import app.caboose.docs.DocReader
import app.caboose.docs.DocScan
import app.caboose.docs.DocText
import app.caboose.docs.Loaded
import app.caboose.net.Decide
import app.caboose.realtime.RtCall
import app.caboose.realtime.RtHost
import app.caboose.realtime.RtOwes
import app.caboose.realtime.RtProbe
import app.caboose.realtime.RtSession
import app.caboose.realtime.RtSink
import app.caboose.realtime.RtSource
import app.caboose.realtime.RtTalk
import app.caboose.realtime.RtTurn
import app.caboose.realtime.RtWire
import app.caboose.scan.PaperPage
import app.caboose.scan.PaperPages
import app.caboose.scan.PaperServer
import app.caboose.scan.PictureLook
import app.caboose.scan.Piece
import app.caboose.scan.ReadQuality
import app.caboose.scan.Reader
import app.caboose.speech.LanguageSoFar
import app.caboose.speech.WhoHears
import app.caboose.speech.WhoSpeaks
import app.caboose.ui.Attachment
import app.caboose.ui.LiveVoice
import app.caboose.ui.withDocs
import app.caboose.vision.FrameEncoder
import app.caboose.vision.Look
import app.caboose.vision.Photo
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What the app sees, hears and says, for [EvalEntry]: photos, papers, files, sound in and out, and Live without a microphone. */
internal class EvalSenses(private val app: Application) {
    private val db get() = AppDb.get(app)
    private val prefs get() = Prefs.get(app)
    private val media = File(app.filesDir, "media").apply { mkdirs() }
    private fun since(t0: Long) = (System.nanoTime() - t0) / 1_000_000

    // What goes with a message

    /** The rows of a message with [photos] and [files], as the chat writes them: one row for each photo, the last one carries the words. Returns what the agent gets as the newest message. */
    suspend fun attach(c: String, say: String, photos: List<String>, files: List<JsonObject>, at: Long): JsonObject? {
        val docs = files.map { f -> document(f) }
        val window = Router.pick(Action.Main, prefs.value, "").model.let { ContextWindow.of(app, prefs.value.url, it, Catalog.find(it)) }
        val words = withDocs(say, docs, if (docs.isEmpty()) 0 else window)
        docs.forEach { File(ToolEnv(app, db, prefs, {}).mediaDir(), it.id).writeText(it.text.encode()) }
        val paths = photos.mapIndexed { i, p -> File(media, "up_${System.nanoTime()}_$i.jpg").also { it.writeBytes(jpeg(p)) }.absolutePath }
        paths.dropLast(1).forEach { db.dao().insert(Message(conversationId = c, role = "user", content = "", createdAt = at, kind = "image", mediaPath = it)) }
        db.dao().insert(Message(conversationId = c, role = "user", content = words, createdAt = at, kind = if (paths.isEmpty()) "text" else "image", mediaPath = paths.lastOrNull()))
        return paths.lastOrNull()?.let { userImageMessage(words, Base64.encodeToString(File(it).readBytes(), Base64.NO_WRAP)) }
    }

    private suspend fun document(f: JsonObject): Attachment.Doc {
        val name = f.word("name"); val pages = f["pages"] as? JsonArray
        if (pages != null) return Attachment.Doc(DocMessage.name(name), DocText.ofPages(pages.map { it.jsonPrimitive.content }))
        return when (val r = DocReader.load(app, Uri.fromFile(File(f.word("path"))), name, f.word("mime").ifEmpty { null }, 5, true, true, { File(media, "page-${System.nanoTime()}.$it") }) {}) {
            is Loaded.No -> error(r.why)
            is Loaded.Ok -> r.items.first() as Attachment.Doc
        }
    }

    /** A picture that stands in the chat already, made by Caboose from [prompt]. */
    suspend fun drawn(c: String, path: String, prompt: String, at: Long) {
        val to = File(media, "img_${System.nanoTime()}.png").also { File(path).copyTo(it) }
        db.dao().insert(Message(conversationId = c, role = "assistant", content = prompt, createdAt = at, kind = "image", mediaPath = to.absolutePath, model = "image"))
    }

    // Papers and pictures without a chat

    /** The words of a photo as the server reads them. Turning and cleaning it is the phone's own work and is not tried here. */
    suspend fun paper(path: String): PaperPage? = PaperServer.read(prefs.value, jpeg(path))?.let { said ->
        PaperPage(said.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { Piece(it, PaperPages.NOWHERE) }, emptyList(), true, ReadQuality.NONE, Reader.SERVER) { null } }
    private fun jpeg(path: String) = Photo.jpeg(app, Uri.fromFile(File(path))) ?: run { Photo.decode(app, Uri.fromFile(File(path)), Photo.LONG_EDGE); error("the photo cannot be opened") }

    suspend fun look(path: String): JsonObject = when (val o = PictureLook.look(prefs.value, jpeg(path))) {
        is PictureLook.Outcome.Stated -> buildJsonObject { put("kind", o.look.kind); put("sentence", o.look.sentence); put("text", o.look.lines.joinToString("\n")) }
        is PictureLook.Outcome.Plain -> buildJsonObject { put("kind", "plain"); put("text", o.text) }
        is PictureLook.Outcome.Refused -> buildJsonObject { put("kind", "refused"); put("code", o.code) }
        PictureLook.Outcome.CouldNotLook -> buildJsonObject { put("kind", "nothing") }
    }

    /** A picture of a web page, as the reader of pages looks at it. */
    suspend fun picture(i: JsonObject): JsonObject {
        PageReading.install(app); val h = PageReading.host!!
        val p = HtmlText.Picture("https://example.org/picture", i.word("alt"), i.word("caption"), true)
        val jpeg = h.prepareImage(File(i.word("photo")).readBytes()) ?: error("the picture cannot be opened")
        val look = PageReading.parseLook(h.look(h.looker(), PageReading.LOOK_SYSTEM, PageReading.lookPrompt(i.word("title"), p, i.word("before")), jpeg))
        return buildJsonObject { put("kind", look?.kind ?: "nothing"); put("sentence", look?.say); put("text", PageReading.toolLine(1, p, look)) }
    }

    suspend fun scan(path: String): JsonObject = buildJsonObject { put("text", DocScan.picture(ToolEnv(app, db, prefs, {}, model = prefs.value.chatModel), File(path), "scan.jpg")) }

    // Sound

    init {
        // There is no real encoder here, and the pretended one writes a file that nothing plays. When it fails the app keeps the plain sound.
        org.robolectric.shadows.ShadowMediaCodec.addEncoder("audio/mp4a-latm", org.robolectric.shadows.ShadowMediaCodec.CodecConfig(4096, 4096) { _, _ -> error("no encoder") })
    }

    suspend fun hear(path: String): JsonObject {
        val t0 = System.nanoTime(); var fell = false
        val text = WhoHears.hear(prefs, wav(path)) { fell = true }
        return buildJsonObject { put("text", text); put("heard_ms", since(t0)); put("by_phone", fell) }
    }

    /** What plays, and when it could. [quiet] is how long the person waited in the middle because the next part was not there yet. */
    private inner class Tape(val t0: Long) {
        val pcm = ByteArrayOutputStream(); var rate = RtWire.RATE; var first = -1L; var quiet = 0L; var longest = 0L; private var until = 0L
        fun take(b: ByteArray, n: Int, r: Int) {
            val now = since(t0); rate = r
            if (first < 0) { first = now; until = now } else if (now > until) { quiet += now - until; longest = maxOf(longest, now - until); until = now }
            until += n * 1000L / (r * 2); pcm.write(b, 0, n)
        }
        suspend fun take(s: PcmStream) = withContext(Dispatchers.IO) { val b = ByteArray(4_800); while (true) { val n = s.read(b); if (n <= 0) break; take(b, n, s.rate) } }
        fun JsonObjectBuilder.tell(to: String) {
            put("first_sound_ms", first); put("quiet_ms", quiet); put("longest_quiet_ms", longest); put("sound_ms", pcm.size() * 1000L / (rate * 2))
            if (pcm.size() > 0) { File(to).writeBytes(pcmToWav(pcm.toByteArray(), rate)); put("sound", File(to).name) }
        }
    }

    suspend fun speak(text: String, to: String): JsonObject {
        val t = Tape(System.nanoTime()); var fell = ""
        val maker = WhoSpeaks.streamMaker(prefs, { IcuNumbers.language(app, it) }) { fell = it.message.orEmpty() }
        ReadAloud.read(text, maker, { IcuNumbers.of(app, it) }) { s -> s.use { t.take(it) } }
        return buildJsonObject { with(t) { tell(to) }; put("skipped", maker.skipped); put("fell", fell) }
    }

    // Live, one at a time: hear, think, speak

    /** One turn as LiveVm runs it, without the microphone and the loudspeaker. */
    suspend fun talk(c: String, sound: String, frame: String?, to: String, gate: (AgentEvent.Gate) -> Boolean): JsonObject = coroutineScope {
        val t0 = System.nanoTime(); val text = WhoHears.hear(prefs, wav(sound)) {}; val heard = since(t0)
        if (text.isBlank()) return@coroutineScope buildJsonObject { put("heard", ""); put("answer", ""); putJsonArray("steps") {}; putJsonArray("gates") {} }
        val jpeg = frame?.let { FrameEncoder.encode(File(it).readBytes(), 0) }
        db.dao().insert(Message(conversationId = c, role = "user", content = Look.stored(text, jpeg != null), createdAt = System.currentTimeMillis()))
        val tape = Tape(t0); val full = StringBuilder(); var steps: List<ToolStep> = emptyList(); val gates = ArrayList<JsonObject>(); var first = -1L; var broke = ""
        val language = LanguageSoFar { IcuNumbers.language(app, it, text) }
        val voice = LiveVoice(this, { Speakable.Stream(text) { IcuNumbers.of(app, it) } }, WhoSpeaks.streamMaker(prefs, language::of), play = { _, s -> tape.take(s) }, failed = { broke = it.message.orEmpty() }, close = { it.close() })
        Agent(app).run(c, db.dao().messagesOnce(c), jpeg?.let { userImageMessage(text, Base64.encodeToString(it, Base64.NO_WRAP)) }, useTools = true, action = Action.Live, spoken = true) { ev ->
            when (ev) {
                is AgentEvent.Text -> { if (first < 0 && ev.delta.isNotBlank()) first = since(t0); full.append(ev.delta); voice.add(ev.delta) }
                is AgentEvent.Unsay -> { ev.from(full); voice.patient = true; voice.unsay() }
                is AgentEvent.Hold -> { voice.patient = ev.on; voice.add("") }
                is AgentEvent.Reworded -> { full.setLength(0); full.append(ev.text) }
                is AgentEvent.Steps -> steps = ev.steps
                is AgentEvent.Gate -> gates += asked(ev, gate)
                else -> {}
            }
        }
        voice.last(); val spoke = voice.end()
        db.dao().insert(Message(conversationId = c, role = "assistant", content = full.toString(), createdAt = System.currentTimeMillis()))
        buildJsonObject { put("said", text); put("heard", text); put("heard_ms", heard); put("answer", full.toString()); put("first_ms", first); put("all_ms", since(t0)); put("spoke", spoke); if (broke.isNotEmpty()) put("broke", broke); with(tape) { tell(to) }
            putJsonArray("steps") { steps.forEach { add(told(it)) } }; putJsonArray("gates") { gates.forEach { add(it) } }; put("reminders", reminders()) }
    }

    fun asked(ev: AgentEvent.Gate, gate: (AgentEvent.Gate) -> Boolean): JsonObject { val yes = gate(ev); ev.decide.complete(yes)
        return buildJsonObject { put("tool", ev.step.name); put("summary", ev.summary); put("args", ev.step.args); put("allowed", yes) } }
    suspend fun reminders() = buildJsonArray { db.reminders().allOnce().forEach { r -> addJsonObject { put("text", r.text); put("at", java.time.Instant.ofEpochMilli(r.at).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().toString()) } } }
    /** A picture that was made, small enough to stay with the results. */
    fun small(path: String): ByteArray { val b = Photo.decode(app, Uri.fromFile(File(path)), 768)
        return ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray() }
    fun told(s: ToolStep) = buildJsonObject { put("name", s.name); put("args", s.args); put("status", s.status); put("result", s.result.take(1_500)) }

    // Live anytime: one session of a model that hears and speaks

    /** The loudspeaker as a clock: what came plays as long as it is, and [stop] throws the rest away. */
    private class Speaker : RtSink {
        val pcm = ByteArrayOutputStream(); private var total = 0L; private var end = 0L; private var from = 0L; var stops = 0; var firstAt = -1L; var last = 0L
        private val timer = Executors.newSingleThreadScheduledExecutor { Thread(it).apply { isDaemon = true } }
        private fun now() = System.nanoTime() / 1_000_000
        private fun heard() = total - maxOf(0, end - now())
        @Synchronized override fun play(pcm: ByteArray) {
            val now = now(); if (firstAt < 0) firstAt = now; if (end < now) end = now
            val ms = pcm.size * 1000L / (RtWire.RATE * 2); end += ms; total += ms; last = now; this.pcm.write(pcm)
            timer.schedule({ if (!playing) drained() }, end - now + 5, TimeUnit.MILLISECONDS)
        }
        @Synchronized override fun stop() { if (end > now()) { stops++; total = heard(); end = now() } }
        @Synchronized override fun mark() { from = total }
        @Synchronized override fun playedMs() = (heard() - from).coerceAtLeast(0)
        override val playing get() = end > now()
        override var drained: () -> Unit = {}
        override val outDb get() = if (playing) -20f else -100f
        override fun duck(on: Boolean) {}
        fun shut() = timer.shutdownNow()
    }

    /** [sounds]: the parts of the talk, each with `wav` and `when`: after the answer before it, or over it while it is spoken. */
    suspend fun live(c: String, sounds: List<JsonObject>, inChat: Boolean, to: String, gate: (AgentEvent.Gate) -> Boolean): JsonObject {
        // A model that has to be loaded first can take longer than the app waits. A person taps again.
        for (n in 1..3) { val got = session(c, sounds, inChat, to, gate); if (n == 3 || !got.word("end").contains(RtProbe.SILENT)) return JsonObject(got + ("tries" to JsonPrimitive(n))) }
        error("not reached")
    }

    private suspend fun session(c: String, sounds: List<JsonObject>, inChat: Boolean, to: String, gate: (AgentEvent.Gate) -> Boolean): JsonObject = coroutineScope {
        val route = RtRoutes.pick(prefs.value) ?: return@coroutineScope buildJsonObject { put("end", "no model"); putJsonArray("turns") {} }
        val setup = RtSetup(app, db, Agent(app))
        val scribe = Jobs.use(prefs.value, ModelJob.Stt, Catalog.lists.value)?.model?.takeIf { it.isNotBlank() }
        val plan = setup.plan(route, c, scribe) ?: return@coroutineScope buildJsonObject { put("end", "no room"); putJsonArray("turns") {} }
        val out = Speaker(); val saved = ArrayList<Pair<RtTurn, Long>>(); val late = HashMap<String, String>(); val steps = ArrayList<ToolStep>(); val gates = ArrayList<JsonObject>()
        val ends = ArrayList<Long>(); val firsts = ArrayList<Long>(); var asking = false; var answering = false; var noted = 0
        fun now() = System.nanoTime() / 1_000_000
        val mic = object : RtSource {
            override val headset = true
            override suspend fun run(part: (ByteArray) -> Unit) {
                val size = RtWire.RATE * 2 * RtWire.PART_MS / 1000; var at = now(); val rng = java.util.Random(7)
                /** A room is never quite silent. */
                fun hush() = ByteArray(size).also { b -> for (i in b.indices step 2) b[i] = (rng.nextInt(9) - 4).toByte().also { v -> b[i + 1] = if (v < 0) -1 else 0 } }
                suspend fun send(b: ByteArray) { part(b); at += RtWire.PART_MS; delay((at - now()).coerceAtLeast(0)) }
                suspend fun wait(most: Int, until: () -> Boolean): Boolean { repeat(most / RtWire.PART_MS) { if (until()) return true; send(hush()) }; return until() }
                wait(600) { false }
                for ((i, s) in sounds.withIndex()) {
                    val before = firsts.size
                    if (i > 0) { if (s.word("when") == "over") wait(30_000) { out.playing && out.playedMs() > 1_200 } else { wait(60_000) { saved.size >= i && !out.playing && !answering && !asking }; wait(800) { false } } }
                    val pcm = wav(s.word("wav")).let { w -> Pcm.resample(w.copyOfRange(44, w.size), rate(w), RtWire.RATE) }
                    out.firstAt = -1
                    for (o in pcm.indices step size) send(pcm.copyOfRange(o, minOf(o + size, pcm.size)).copyOf(size))
                    ends += now()
                    if (i + 1 < sounds.size && sounds[i + 1].word("when") == "over") { wait(60_000) { out.firstAt >= 0 }; firsts += if (out.firstAt < 0) -1 else out.firstAt - ends.last(); continue }
                    wait(60_000) { out.firstAt >= 0 && saved.size > before || saved.size > sounds.size }
                    firsts += if (out.firstAt < 0) -1 else out.firstAt - ends.last()
                    // It may say that it looks, and look then: the talk is over when nothing is said or done for a while.
                    var calm = 0; wait(90_000) { if (out.playing || answering || asking) calm = 0 else calm += RtWire.PART_MS; calm >= 3_000 }
                }
                done.complete(Unit); awaitCancellation()
            }
            val done = CompletableDeferred<Unit>()
        }
        val host = object : RtHost {
            override suspend fun tail() = RtSetup.tail()
            override suspend fun run(calls: List<RtCall>) = calls.map { k -> k.callId to one(k) }
            private suspend fun one(k: RtCall): String {
                if (!RtSetup.asks(k)) return RtSetup.ONLY_ASK
                val q = RtSetup.question(k.arguments) ?: return "Error: say the question in the argument question."
                asking = true; val before = steps.toList()
                return try { setup.ask(plan, c, q, inChat, k.person, k.heard) { ev -> when (ev) { is AgentEvent.Steps -> { steps.clear(); steps += before + ev.steps }; is AgentEvent.Gate -> gates += asked(ev, gate); else -> {} } }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { "Error: the chat model did not answer." } finally { asking = false }
            }
            override suspend fun saved(turn: RtTurn) { saved += turn to now()
                db.dao().insert(Message(conversationId = c, role = "user", content = turn.user, createdAt = System.currentTimeMillis()))
                if (turn.assistant.isNotBlank()) db.dao().insert(Message(conversationId = c, role = "assistant", content = turn.assistant, createdAt = System.currentTimeMillis(), toolJson = SavedSteps.encode(steps.drop(noted)))); noted = steps.size }
            override suspend fun reheard(key: String, user: String) { late[key] = user }
            override fun changed(talk: RtTalk, playing: Boolean) { answering = talk.answering || talk.asking }
            override fun muted() = false
            override suspend fun owes(person: String, answer: String, claims: Boolean): Boolean { val s = prefs.value
                return RtOwes.ask(person, answer, claims, { q, st, ms -> Decide.of(s).scores(q, st, ms, "interactive") }) { q, data, ms -> Decide(s.of(ModelJob.Chat), null).word(Router.pick(Action.Background, s, "").model, q, data, ms, "$c.owes", "interactive") } }
        }
        val session = RtSession(route.server.url, route.server.key, route.model.id, plan.config.copy(interrupt = true), mic, out, host, path = RtProbe.realtimePath(route.server.path(ModelJob.Chat)))
        val ran = async { session.run().toString() }
        val end = select(ran, mic.done); ran.cancelAndJoin(); out.shut(); val asked = reminders()
        buildJsonObject {
            put("end", end); put("stops", out.stops); putJsonArray("first_sounds_ms") { firsts.forEach { add(it) } }
            if (out.pcm.size() > 0) { File(to).writeBytes(pcmToWav(out.pcm.toByteArray(), RtWire.RATE)); put("sound", File(to).name) }
            putJsonArray("turns") { val n = saved.size; saved.forEachIndexed { i, (t, _) -> addJsonObject { val user = late[t.key] ?: t.user; put("said", user); put("heard", user); put("answer", t.assistant); put("cut_in", t.cut); put("first_ms", firsts.getOrElse(minOf(i, firsts.size - 1)) { -1 }); put("all_ms", 0)
                putJsonArray("steps") { if (i == n - 1) steps.forEach { add(told(it)) } }; putJsonArray("gates") { if (i == n - 1) gates.forEach { add(it) } }; put("reminders", asked) } } }
        }
    }
    private suspend fun select(ran: Deferred<String>, done: Deferred<Unit>): String = kotlinx.coroutines.selects.select { ran.onAwait { it }; done.onAwait { "ended by the person" } }

    private fun rate(w: ByteArray) = java.nio.ByteBuffer.wrap(w, 24, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
    /** The recording as the app's own recorder gives it: 16 kHz, one channel, a head of 44 bytes. */
    private fun wav(path: String) = File(path).readBytes()

    companion object { fun JsonObject.word(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty() }
}
