package app.caboose.documents

import app.caboose.agent.AgentEvent
import app.caboose.agent.Budget
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolStep
import app.caboose.agent.stepRounds
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.DocumentDao
import app.caboose.data.Message
import app.caboose.net.ChatEvent
import app.caboose.net.Json
import app.caboose.net.ToolCall
import app.caboose.page.PagePicture
import app.caboose.page.PageSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Writes and changes the documents of a chat. The wording and the rules are in docs/design/documents.md. */
object DocWrite {
    const val NAME = "document_write"
    const val LABEL = "document.write"
    const val MAX_CHARS = 200_000
    /** New documents in one answer. */
    const val MAX_NEW = 3
    const val VERSIONS = 10

    /** Frozen text: it sits in the tool block at the head of the prompt, so it never changes between turns. */
    const val DESCRIPTION = "Write or change a document to keep, send or print. Only when the result is one: a report, plan, letter, list or table the user will use again. " +
        "Answer questions in the chat, long answers too. Put [brackets] where a detail is missing, do not ask first. Afterwards say in one or two sentences what it holds, do not repeat it."

    private fun prop(d: String) = buildJsonObject { put("type", "string"); put("description", d) }
    private val schema = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            put("name", prop("Title, in the language of the user. The name of an existing document changes that one"))
            put("about", prop("One line on what it holds"))
            put("kind", buildJsonObject { put("type", "string"); put("description", "markdown if left out. text is for code. html is a page with a look of its own, such as an invitation: style inside, any width, no script, no form or button, nothing from the web. Colours of the app: var(--bg), var(--surface), var(--text), var(--accent)"); put("enum", JsonArray(listOf(DocKind.MARKDOWN, DocKind.CSV, DocKind.TEXT, DocKind.WEB).map(::JsonPrimitive))) })
            put("text", prop("The whole text. Leave out to change a part. Items to tick: - [ ] item. A chart: a code block named chart with {\"kind\":\"bar\",\"x\":[names],\"series\":[{\"name\":\"\",\"y\":[numbers]}]}"))
            put("change", buildJsonObject {
                put("type", "array")
                put("description", "Changes to an existing document. put is the new text. find: the words it replaces, copied exactly. part: the heading whose text it replaces. Neither: added at the end")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject { listOf("find", "part", "put").forEach { put(it, buildJsonObject { put("type", "string") }) } })
                    put("required", JsonArray(listOf(JsonPrimitive("put"))))
                })
            })
        })
        put("required", JsonArray(listOf(JsonPrimitive("name"))))
    }

    /** The turn loop answers the call itself, see [DocTurn]. Nothing else has a chat to put a document in. */
    val def = ToolDef(NAME, LABEL, DESCRIPTION, schema, "local", "auto", "Built in") { _, _ -> "Error: documents can only be written in a chat." }

    /** The call as it goes back to the server: one that was cut off is no JSON, and servers refuse a history with it. */
    fun sent(c: ToolCall): ToolCall = if (c.name != NAME || strict(c.args)) c else DocCall.read(c.args)?.let { c.copy(args = it.json()) } ?: c
    private fun strict(s: String) = runCatching { Json.parseToJsonElement(s) }.getOrNull() is JsonObject

    /** The call without its texts, for the list of steps: the card shows them. */
    fun shown(args: String): String = DocCall.read(args)?.let { c -> buildJsonObject { put("name", c.name); if (c.changes.isNotEmpty()) put("changes", c.changes.size) }.toString() } ?: "{}"

    /** A text that grows part by part is many steps of one size, like reading a file. */
    fun rounds(tool: String, b: Budget) = if (tool == NAME) (b.maxOut ?: (b.ctx / 8)).let { stepRounds(b.ctx, it * 36 / 10, it * 36 / 10) } else 0
}

/** The card of a document in the thread, as its message keeps it. The row has the role system, so it is in no replay: the call is. */
@Serializable
data class DocCard(val doc: Long, val name: String, val about: String = "", val version: Int = 1, val whole: Boolean = true, val kind: String = DocKind.MARKDOWN) {
    fun row(chat: String, now: Long) = Message(conversationId = chat, role = "system", content = Json.encodeToString(this), createdAt = now, kind = KIND)

    companion object {
        const val KIND = "document"
        fun of(m: Message): DocCard? = if (m.kind != KIND) null else runCatching { Json.decodeFromString<DocCard>(m.content) }.getOrNull()
    }
}

/** A document as an answer is writing it. [key] is that of the call, [doc] its row once there is one. */
@Serializable
data class DocLive(val key: String, val name: String, val about: String = "", val kind: String = DocKind.MARKDOWN, val text: String = "", val doc: Long? = null, val version: Int = 0, val state: State = State.Writing) {
    enum class State { Writing, Changing, Done, Cut }
    val busy get() = state == State.Writing || state == State.Changing
}

/**
 * The documents of one answer of [chat]. [again] are those whose answer is being written a second time: a new text takes the place
 * of one of them, also under another name. Everything one answer does to a document is one version of it.
 */
class DocTurn(private val dao: DocumentDao, private val chat: String, private val again: List<Long> = emptyList(), private val pictures: suspend () -> List<String> = { emptyList() }, private val clock: () -> Long = System::currentTimeMillis) {
    /** [spill] is text that belongs in the chat, because no document came of it. [live] takes the place of what was shown, null when nothing was. */
    class Out(val result: String, val spill: String? = null, val live: DocLive, val ok: Boolean = true)

    /** Writes the addresses in a text that no real source gave as plain words, see [app.caboose.agent.AnswerLinks]. Those of the last text, what the document had, stay. */
    var judge: suspend (kind: String, text: String, had: String) -> String = { _, t, _ -> t }
    private suspend fun judged(c: DocCall, had: Document?): DocCall {
        val was = had?.let { dao.newest(it.id)?.text }.orEmpty()
        if (c.text != null) return if (c.kind in linked) c.copy(text = judge(c.kind.orEmpty(), c.text, was)) else c
        val kind = had?.kind.takeIf { it in linked } ?: return c
        return c.copy(changes = c.changes.map { l -> when (l) {
            // The model may look for its own words of before, which the document has without their address.
            is Change.Find -> l.copy(find = if (l.find in was) l.find else judge(kind, l.find, was), put = judge(kind, l.put, was))
            is Change.Part -> l.copy(put = judge(kind, l.put, was))
            is Change.End -> l.copy(put = judge(kind, l.put, was))
        } })
    }

    /** The version of each document that this answer wrote. */
    private val touched = LinkedHashMap<Long, Int>()
    /** The last call had addresses that became plain words. */
    private var plainLinks = false
    private var made = 0
    private var faults = 0

    /** The documents of the chat as this answer found them. */
    suspend fun found() = DocsOf.load(dao, chat)
    /** By the name of the document it was for. */
    private val spilled = LinkedHashMap<String, String>()

    /** [write] for the turn loop. */
    suspend fun take(ev: ChatEvent.Writing, emit: suspend (AgentEvent) -> Unit) { if (ev.name == DocWrite.NAME) write(ev.index, ev.delta)?.let { emit(AgentEvent.Writing(it)) } }
    /** [handle] for the turn loop. The result for the model is that of the step, uncut. */
    suspend fun run(index: Int, call: ToolCall, step: ToolStep, emit: suspend (AgentEvent) -> Unit): Pair<ToolStep, String> {
        val o = handle(index, call.args)
        val name = plain(o.live.name.ifEmpty { DocCall.read(call.args)?.name.orEmpty() })
        if (o.spill != null) spilled[name] = o.spill else if (o.ok) spilled -= name
        emit(AgentEvent.Writing(o.live))
        return step.copy(status = if (o.ok) "done" else "failed", args = DocWrite.shown(call.args), result = o.result.take(400)) to o.result
    }
    /** What the end of an answer leaves: texts that could not be stored. They come last, so that the next turn finds its own words where they were. In the chat they are words of an answer, whatever they were in the document. */
    suspend fun spill(emit: suspend (AgentEvent) -> Unit) { spilled.values.forEach { emit(AgentEvent.Text("\n\n" + judge(DocKind.MARKDOWN, it, ""))) }; spilled.clear() }
    /** However the answer ended. */
    suspend fun close(emit: suspend (AgentEvent) -> Unit) { stop(); cards().forEach { emit(AgentEvent.Doc(it)) } }

    // ----- while it is written -----

    private class Draft { val args = StringBuilder(); var told = 0L }
    private val drafts = LinkedHashMap<Int, Draft>()
    private var round = 0

    /** A new request. What an earlier one left unfinished was tried again or is in a call by now. */
    fun round() { round++; drafts.clear() }

    /** More of the call [index]. Returns what to show, not more often than somebody can read. */
    suspend fun write(index: Int, delta: String): DocLive? {
        val d = drafts.getOrPut(index) { Draft() }
        d.args.append(delta)
        val now = clock()
        if (now - d.told < EVERY_MS) return null
        val c = DocCall.read(d.args.toString())?.takeIf { it.name.isNotBlank() && (it.text != null || it.changes.isNotEmpty()) } ?: return null
        d.told = now
        return DocLive("$round.$index", c.name, c.about, c.kind ?: DocKind.MARKDOWN, c.text.orEmpty(), find(dao.of(chat), c.name)?.id, state = if (c.text == null) DocLive.State.Changing else DocLive.State.Writing)
    }

    /** The answer was stopped in the middle of a call. What is there of a new document is kept; one that exists stays as it was. */
    suspend fun stop() {
        val left = drafts.values.mapNotNull { DocCall.read(it.args.toString()) }
        drafts.clear()
        for (c in left) {
            if (c.fault == null) keep(c.name, c.about, c.kind ?: DocKind.MARKDOWN, c.text.orEmpty(), c.closed)
        }
    }
    /** Stores a new document that an answer did not bring to its end, if there is enough of it. */
    suspend fun keep(name: String, about: String, kind: String, text: String, closed: Boolean) {
        if (name.isBlank() || text.length < KEEP_CHARS || made >= DocWrite.MAX_NEW || find(dao.of(chat), name) != null) return
        create(DocCall(name, about, kind, text, emptyList(), closed), DocPictures.settle((if (closed) text else DocEdit.cutBack(text, kind)).let { if (kind in linked) judge(kind, it, "") else it }, if ("picture:" in text) pictures() else emptyList()), closed)
    }

    // ----- a call -----

    suspend fun handle(index: Int, raw: String): Out {
        val key = "$round.$index"; drafts.remove(index)
        val sent = DocCall.read(raw) ?: return fault("the arguments were not valid JSON.", null, null, key)
        val docs = dao.of(chat); val old = find(docs, sent.name)
        val c = judged(sent, old ?: docs.singleOrNull())
        plainLinks = c != sent
        c.fault?.let { return fault("$it.", c, null, key) }
        val shown = if ("picture:" in raw) pictures() else emptyList()
        if (c.text != null) {
            if (c.name.isBlank()) return fault("name is needed.", c, null, key)
            val text = DocPictures.settle(if (c.closed) c.text else DocEdit.cutBack(c.text, c.kind!!), shown)
            page(c.kind!!, text, shown, c.closed)?.let { return fault(it, c, null, key) }
            val doc = old ?: docs.lastOrNull { it.id in again && it.id !in touched }
            if (doc == null && made >= DocWrite.MAX_NEW) return fault("an answer can make ${DocWrite.MAX_NEW} documents.", c, null, key)
            val v = if (doc == null) create(c, text, c.closed) else next(doc.copy(name = c.name, about = c.about.ifBlank { doc.about }, kind = c.kind!!), text, c.closed)
            return done(key, v, if (doc == null) "Saved" else "Changed", c.closed)
        }
        val doc = old ?: docs.singleOrNull()
            ?: return fault("no document \"${c.name}\" in this chat." + if (docs.isEmpty()) " Give its whole text to make it." else " There are: " + docs.joinToString(", ") { "\"${it.name}\"" } + ".", c, null, key)
        val was = dao.newest(doc.id) ?: return fault("\"${doc.name}\" has no text. Give the whole text.", c, doc, key)
        // The last change of a call that was cut off may have half of its words.
        val whole = if (c.closed) c.changes else c.changes.dropLast(1) + c.changes.last().let { l -> if (l is Change.End) listOf(l.copy(put = DocEdit.cutBack(l.put, doc.kind))) else emptyList() }
        if (whole.isEmpty()) return fault("the call was cut off before its end. Send a smaller change.", c, doc, key)
        return when (val o = DocEdit.apply(was.text, doc.kind, whole)) {
            is DocEdit.Out.Fault -> fault(o.line + " Nothing was changed.", c, doc, key)
            is DocEdit.Out.Done ->
                if (o.text == was.text) Out("\"${doc.name}\" already says this. Nothing was changed.", live = live(key, doc, was))
                else {
                    val text = DocPictures.settle(o.text, shown)
                    page(doc.kind, text, shown + DocPictures.used(was.text), c.closed)?.let { return fault("$it Nothing was changed.", c, doc, key) }
                    done(key, next(if (c.about.isBlank()) doc else doc.copy(about = c.about), text, c.closed), "Changed", c.closed)
                }
        }
    }
    /** Why a web page cannot be shown, null for one that can and for every other kind. */
    private fun page(kind: String, text: String, pictures: List<String>, closed: Boolean) = if (kind != DocKind.WEB || !closed) null else PageSource(text, "", pictures.associateWith { PagePicture("", ByteArray(0)) }).refusal()

    private fun live(key: String, d: Document, v: DocVersion) = DocLive(key, d.name, d.about, d.kind, v.text, d.id, v.number, if (v.whole) DocLive.State.Done else DocLive.State.Cut)

    private fun done(key: String, v: Pair<Document, DocVersion>, did: String, closed: Boolean): Out {
        val (d, t) = v
        val say = if (t.number == 1) "what it holds" else "what changed"
        val end = if (closed) "The user sees it as a card. Say in one or two sentences $say, do not repeat the text."
            else "The call was too long and was cut off. The text now ends with: \"${t.text.trimEnd().takeLast(160)}\". Write the rest from there with change and only put, in shorter calls."
        val not = if (d.kind == DocKind.WEB && closed) DocWeb.missing(t.text, PageSource(t.text, "").leftOut) else ""
        return Out("$did \"${d.name}\", version ${t.number}, ${t.text.length} characters.$not${if (plainLinks) PLAIN_LINKS else ""} $end", live = live(key, d, t))
    }

    /** The model gets one more try. After that the text it wrote stands in the chat, so that nothing is lost. */
    private fun fault(why: String, c: DocCall?, doc: Document?, key: String): Out {
        val gone = DocLive(key, "", doc = doc?.id, state = DocLive.State.Cut)
        if (++faults == 1 || c == null) return Out("Error: $why", live = gone, ok = false)
        // The document is still there, so nothing is lost and another try costs nothing.
        if (c.text == null && doc != null) return Out("Error: $why Or write the whole part again with part and put.", live = gone, ok = false)
        val text = (c.text ?: c.changes.joinToString("\n\n") { it.put }).trim()
        return Out("Error: $why" + if (text.isEmpty()) "" else " The text stands in the chat instead. Do not repeat it.", spill = text.ifEmpty { null }, live = gone, ok = false)
    }

    private suspend fun create(c: DocCall, text: String, whole: Boolean): Pair<Document, DocVersion> {
        val now = clock(); made++
        val d = Document(conversationId = chat, name = c.name, about = c.about, kind = c.kind!!, createdAt = now, updatedAt = now).let { it.copy(id = dao.insert(it)) }
        touched[d.id] = 1
        return d to DocVersion(documentId = d.id, number = 1, text = text, whole = whole, createdAt = now).let { it.copy(id = dao.insert(it)) }
    }

    private suspend fun next(d: Document, text: String, whole: Boolean): Pair<Document, DocVersion> {
        val now = clock(); val doc = d.copy(updatedAt = now); dao.update(doc)
        val top = dao.newest(d.id)
        // The second call of one answer goes on with the version of the first.
        if (top != null && touched[d.id] == top.number) return doc to top.copy(text = text, whole = whole, createdAt = now).also { dao.update(it) }
        val v = Versions.add(dao, d.id, text, whole, false, now)
        touched[d.id] = v.number
        return doc to v
    }

    /** One card for each document this answer wrote or changed. Handed out once. */
    suspend fun cards(): List<DocCard> = touched.keys.toList().mapNotNull { card(dao, it) }.also { touched.clear() }

    companion object {
        /** The card of a document as it is now. Null when it is gone or has no text. */
        suspend fun card(dao: DocumentDao, id: Long): DocCard? {
            val d = dao.one(id) ?: return null; val v = dao.newest(id) ?: return null
            return DocCard(d.id, d.name, d.about, v.number, v.whole, d.kind)
        }
        /** In the others nothing is a link. */
        private val linked = setOf(DocKind.MARKDOWN, DocKind.WEB)
        const val PLAIN_LINKS = " An address in it that no search, page or message of this chat gave is written as plain text, not as a link."
        const val EVERY_MS = 250L
        /** Less than this of a text that was stopped is no document yet. */
        const val KEEP_CHARS = 200

        private fun plain(s: String) = s.replace(Regex("\\s+"), " ").trim().trim('"', '\'').lowercase()
        fun find(docs: List<Document>, name: String): Document? = plain(name).let { n -> docs.lastOrNull { plain(it.name) == n } }
    }
}

/** What a person does with the texts of a document. */
object Versions {
    /** A new text on top. Only the last [DocWrite.VERSIONS] stay. */
    suspend fun add(dao: DocumentDao, doc: Long, text: String, whole: Boolean, byUser: Boolean, now: Long): DocVersion {
        val v = DocVersion(documentId = doc, number = (dao.newest(doc)?.number ?: 0) + 1, text = text, whole = whole, byUser = byUser, createdAt = now)
        return v.copy(id = dao.insert(v)).also { dao.dropUpTo(doc, v.number - DocWrite.VERSIONS) }
    }

    /** Puts an earlier text on top again. Nothing is taken away, so this can be undone in the same way. Null when that version is gone or is the newest. */
    suspend fun back(dao: DocumentDao, doc: Long, number: Int, now: Long = System.currentTimeMillis()): DocVersion? {
        val old = dao.version(doc, number) ?: return null
        if (dao.newest(doc)?.number == number) return null
        val v = add(dao, doc, old.text, old.whole, true, now)
        dao.one(doc)?.let { dao.update(it.copy(updatedAt = now)) }
        return v
    }

    /** Sets or clears the tick of the [nth] item of a checklist. That is no version: it is what the list is for. */
    suspend fun tick(dao: DocumentDao, doc: Long, nth: Int) {
        val v = dao.newest(doc) ?: return
        Ticks.flip(v.text, nth)?.let { dao.update(v.copy(text = it)) }
    }
    /** A picture from the web that was loaded takes the place of its address, in the text that is read. */
    suspend fun loaded(dao: DocumentDao, doc: Long, address: String, name: String) {
        val v = dao.newest(doc) ?: return
        dao.update(v.copy(text = WebPicture.put(v.text, address, name)))
    }
}

/** The boxes of checklists in a text, counted from its start. One in a block of code is none. */
object Ticks {
    private val box = Regex("^(\\s*(?:[-*+]|\\d+[.)])\\s+)\\[([ xX])](?=\\s)")
    fun flip(text: String, nth: Int): String? {
        var n = 0; var code = false; val l = text.split("\n").toMutableList()
        for (i in l.indices) {
            if (l[i].trimStart().startsWith("```")) { code = !code; continue }
            if (code) continue
            val m = box.find(l[i]) ?: continue
            if (n++ == nth) { l[i] = l[i].replaceRange(m.groups[2]!!.range, if (m.groupValues[2] == " ") "x" else " "); return l.joinToString("\n") }
        }
        return null
    }
}
