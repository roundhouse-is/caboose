package app.caboose.agent

import app.caboose.audio.AudioStore
import app.caboose.audio.IcuNumbers
import app.caboose.audio.Listen
import app.caboose.audio.ReadAloud
import app.caboose.audio.Speakable
import app.caboose.data.Message
import app.caboose.docs.DocTool
import app.caboose.net.RhException
import app.caboose.speech.WhoSpeaks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

/**
 * Reads a page, a file or an answer out loud and keeps the sound in the chat. The app takes the words from the source itself, so the
 * model does not type them, and nothing caps their length. Offered whenever somebody can speak, the server or the phone.
 */
object ReadOut {
    const val NAME = "read_out"
    const val LABEL = "read.out"
    /** The word for the newest answer, as the tool's description gives it. */
    const val ANSWER = "answer"
    /** How long the first sound may take before the call says that it failed. Only a bound: the first sound ends the wait. */
    private const val FIRST_MS = 90_000L
    /** Words a minute of speech, to tell the model about how long it is. */
    private const val PACE = 150

    val def = ToolDef(NAME, LABEL, "Read a web page, a file or document in this chat, or your last answer out loud to the user, and keep it as audio in the chat. Use it when the user wants to hear something, such as read this out, read it to me, or I want to listen to it. It starts playing at once and shows a player, so write none of its words yourself.",
        obj("source" to "What to read: a full web address, the name of a file or document in this chat, or $ANSWER for your last answer"), "remote", "auto", "Built in") { a, env ->
        run(a["source"]?.jsonPrimitive?.contentOrNull.orEmpty().trim(), env)
    }

    sealed interface Source {
        data class Page(val url: String) : Source
        data class Doc(val name: String) : Source
        /** [id] is the message, once it is known, so that making it again reads the same one. */
        data class Answer(val id: Long = 0) : Source
    }

    /** A failed page read: [message] is the plain reason a person sees, [said] is the warning the model reads. */
    class PageFault(message: String, said: String) : RhException(message, said = said)

    private val web = Regex("^(https?://|www\\.)", RegexOption.IGNORE_CASE)

    /** What [s] names. Null when it is empty. */
    fun source(s: String): Source? {
        val t = s.trim().trim('"', '\'', '<', '>')
        return when {
            t.isEmpty() -> null
            t.equals(ANSWER, true) || t.equals("last $ANSWER", true) || t.equals("your last $ANSWER", true) -> Source.Answer()
            t.startsWith("$ANSWER:") -> Source.Answer(t.substringAfter(':').toLongOrNull() ?: 0)
            web.containsMatchIn(t) -> Source.Page(if (t.startsWith("www.", true)) "https://$t" else t)
            else -> Source.Doc(t)
        }
    }

    /** How a source is kept with its sound, so that it can be read again. */
    fun keep(src: Source): String = when (src) { is Source.Page -> src.url; is Source.Doc -> src.name; is Source.Answer -> "$ANSWER:${src.id}" }

    /** What the message of a reading keeps in [Message.made]. */
    @Serializable data class Note(val read: String, val pictures: String = "")
    private val json = Json { ignoreUnknownKeys = true }
    fun note(src: Source, pictures: String = "") = json.encodeToString(Note.serializer(), Note(keep(src), pictures))
    fun of(m: Message): Source? = m.made?.takeIf { m.kind == "audio" && it.startsWith("{\"read\"") }?.let { runCatching { json.decodeFromString(Note.serializer(), it) }.getOrNull() }?.let { source(it.read) }
    fun cardLine(m: Message): String = m.made?.takeIf { m.kind == "audio" && it.startsWith("{\"read\"") }?.let { runCatching { json.decodeFromString(Note.serializer(), it) }.getOrNull() }?.pictures.orEmpty()

    class PictureGate(val picture: HtmlText.Picture, val look: Deferred<PictureLook?>)

    /** The words to read and what to call them. */
    class Words(val title: String, val text: String, val source: Source, val page: Web.Page? = null, val gates: List<PictureGate> = emptyList(), val cardLine: String = "")

    private val lookScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** A page as words: its title, then the text of its main part. Its pictures begin to be looked at ahead of the voice. */
    fun words(p: Web.Page, env: ToolEnv? = null): Words {
        val host = PageReading.host
        val caps = host?.caps ?: env?.prefs?.value?.let { Caps.of(it) } ?: Caps()
        val avail = PageReading.visionAvail(caps)
        val picks = PageReading.chosen(p.pictures, p.text, null)
        val gates = mutableListOf<PictureGate>()
        if (picks.isNotEmpty() && avail != VisionAvail.No && host != null) {
            val model = host.looker()
            val sem = Semaphore(PagePictures.AT_ONCE)
            for (pic in picks.take(PagePictures.LIMIT)) {
                val d = CompletableDeferred<PictureLook?>()
                gates += PictureGate(pic, d)
                lookScope.launch { sem.withPermit { d.complete(PageReading.lookOne(host, p, pic, model)) } }
            }
        }
        val line = when {
            p.pictures.isEmpty() -> ""
            avail == VisionAvail.No -> PageReading.cardLine(emptyList(), p.pictures.size, VisionAvail.No)
            gates.isNotEmpty() -> "${gates.size} ${if (gates.size == 1) "picture" else "pictures"} described by your server"
            else -> ""
        }
        return Words(p.title.ifBlank { p.url.toHttpUrlOrNull()?.host ?: p.url }, ((if (p.title.isBlank()) "" else "# ${p.title}\n\n") + (if (p.doubt) "${PageReading.DOUBT_SPOKEN}\n\n" else if (p.paid) "${PageReading.PAID_SPOKEN}\n\n" else "") + p.text).trim(), Source.Page(p.url), p, gates, line)
    }

    /** The chunks the voice reads: words as they stand, and one picture at its place. */
    fun chunks(w: Words): List<suspend () -> String> {
        val p = w.page ?: return listOf { w.text }
        if (p.pictures.isEmpty()) return listOf { w.text }
        val gates = w.gates.associateBy { it.picture.address }
        val pics = p.pictures.associateBy { it.address }
        val md = Regex("^\\s*!\\[[^\\]]*\\]\\(([^\\s)]+)\\)\\s*$")
        val out = mutableListOf<suspend () -> String>()
        val words = StringBuilder()
        fun flush() { if (words.isNotEmpty()) { val t = words.toString().trim(); words.clear(); if (t.isNotEmpty()) out += { t } } }
        for (line in w.text.lines()) {
            val m = md.matchEntire(line)
            val addr = m?.groupValues?.get(1)
            val pic = addr?.let { pics[it] }
            if (addr == null || pic == null) { words.append(line).append('\n'); continue }
            flush()
            val gate = gates[addr]
            if (gate != null) out += {
                val look = if (gate.look.isCompleted) runCatching { gate.look.getCompleted() }.getOrNull() else null
                PagePictures.speech(pic, look)
            } else out += { PagePictures.speech(pic, null) }
        }
        flush()
        return out
    }

    /** The newest answer with words of [history], or the one with [id]. */
    fun answer(history: List<Message>, id: Long = 0): Message? =
        if (id > 0) history.firstOrNull { it.id == id } else history.lastOrNull { it.role == "assistant" && it.kind == "text" && it.content.isNotBlank() }

    fun words(m: Message): Words = Words(title(m.content), m.content, Source.Answer(m.id))

    /** The first line of a text without its marks, short enough for a card. */
    fun title(text: String): String = Speakable.of(text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()).replace(Regex("\\s+"), " ").trim().trimEnd('.', ':').let { if (it.length > 60) it.take(60).substringBeforeLast(' ') + "..." else it }.ifBlank { "Answer" }

    /** The words of the page at [url], fetched now. The same judged text as web_fetch: a page that is only a form is not read. A failure leaves its card on the step and says why in plain words. */
    suspend fun page(url: String, env: ToolEnv? = null): Words {
        if (env?.tempSwitches != null && (!env.tempSwitches.pageReading || env.tempSwitches.localOnly)) {
            throw RhException("Page reading is off for this temporary chat.")
        }
        suspend fun failed(status: Int, detail: String): RhException {
            val card = app.caboose.browser.ReadPageCard.failed(url, status, detail, privateTask = env != null && (env.temporary || env.prefs.value.privateBrowser))
            if (env != null && url.isNotBlank()) env.step { it.copy(readPage = card) }
            return PageFault(card.reason.ifBlank { "Could not read this page." }, WebPages.couldNot(url, detail.ifBlank { card.reason }))
        }
        val ephemeral = env?.temporary == true
        val w = try {
            words(
                WebPages.page(
                    url,
                    allowReaderFallbacks = env?.tempSwitches?.readerFallbacks ?: true,
                    ephemeral = ephemeral,
                    proxyUrl = if (ephemeral) env?.prefs?.value?.tempProxyUrl.orEmpty() else "",
                ),
                env,
            )
        }
            catch (e: PageAnswered) { throw failed(e.status, e.message.orEmpty()) }
            catch (e: PageUnread) { throw failed(0, e.reason) }
        if (Speakable.of(w.text).isBlank()) throw RhException("That page has no words to read.")
        return w
    }

    suspend fun words(src: Source, env: ToolEnv): Words = when (src) {
        is Source.Page -> page(src.url, env)
        is Source.Doc -> {
            val w = DocTool.whole(src.name, env)
            Words(w.name, w.text, Source.Doc(w.name))
        }
        is Source.Answer -> words(answer(env.db.dao().messagesOnce(env.chat.removeSuffix(".think")), src.id) ?: throw RhException("There is no answer in this chat to read."))
    }

    /** What the model is told, so that it does not write the text out as well. */
    fun said(title: String, chars: Int): String {
        val min = maxOf(1, chars / 6 / PACE)
        return "Playing to the user now: \"${title.replace('"', '\'')}\", about $min minute${if (min == 1) "" else "s"}. A player is in the chat. Do not write out or summarise its text; one short line is enough."
    }

    /** A new, empty file for the sound. A temporary chat keeps it in its own folder. */
    fun file(env: ToolEnv): File = if (env.tempDir != null) env.mediaDir().resolve("read_${System.nanoTime()}.${AudioStore.KEPT}") else AudioStore.file(env.ctx, "read")

    /** Starts making [w] into [f] and playing it. The words go to whoever speaks, as for Read aloud. */
    suspend fun begin(env: ToolEnv, w: Words, f: File, chat: String?) {
        val words = Speakable.of(w.text)
        val language = IcuNumbers.language(env.ctx, words.take(LANGUAGE))
        val spoken = Speakable.of(w.text, if (w.text.any { it.isDigit() }) language?.let { IcuNumbers.of(it) } else null)
        val maker = WhoSpeaks.maker(env.prefs, { language })
        if (w.page?.pictures?.isNotEmpty() == true) {
            val chunks = chunks(w)
            val nums = if (w.text.any { it.isDigit() }) language?.let { IcuNumbers.of(it) } else null
            Listen.start(f, chunks, maker, nums, { ReadAloud.why(it, env.prefs.value.ttsVoice) }) { if (env.tempDir == null) AudioStore.trim(env.ctx) }
        } else {
            Listen.start(f, spoken, maker, { ReadAloud.why(it, env.prefs.value.ttsVoice) }) { if (env.tempDir == null) AudioStore.trim(env.ctx) }
        }
        Listen.play(env.ctx, f.path, w.title, chat)
    }
    private const val LANGUAGE = 2_000

    private suspend fun run(arg: String, env: ToolEnv): String {
        val src = source(arg) ?: return "Error: say what to read: a web address, the name of a file, or $ANSWER."
        if (WhoSpeaks.now(env.prefs.value).isEmpty()) return "Error: neither the server nor this phone has a voice."
        val w = try { words(src, env) } catch (e: CancellationException) { throw e } catch (e: PageFault) { throw e } catch (e: Exception) { return "Error: ${e.message ?: "that could not be read."}" }
        if (Speakable.of(w.text).isBlank()) return "Error: there is nothing to read aloud in ${w.title}."
        val f = file(env)
        begin(env, w, f, env.chat.removeSuffix(".think").takeIf { !env.temporary && it.isNotEmpty() })
        env.show(AgentEvent.Clip(f.path, w.title, note(w.source)))
        Listen.firstSound(f.path, FIRST_MS)?.let { return "Error: $it" }
        return said(w.title, w.text.length)
    }
}
