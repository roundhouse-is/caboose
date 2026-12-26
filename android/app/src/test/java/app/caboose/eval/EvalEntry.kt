package app.caboose.eval

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import app.caboose.audio.AudioStore
import app.caboose.TestKeyStore
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Catalog
import app.caboose.agent.RunCheck
import app.caboose.agent.SavedList
import app.caboose.agent.SearchKind
import app.caboose.agent.ToolRegistry
import app.caboose.agent.ToolStep
import app.caboose.bills.BillRun
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.McpServer
import app.caboose.data.Memory
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.PersonLanguage
import app.caboose.data.Prefs
import app.caboose.data.SearchLogin
import app.caboose.folders.BillMail
import app.caboose.folders.Folder
import app.caboose.folders.FolderChats
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderRead
import app.caboose.folders.FolderTool
import app.caboose.net.Decide
import app.caboose.net.parseModels
import app.caboose.scan.PaperPage
import app.caboose.scan.PaperPages
import app.caboose.scan.Piece
import app.caboose.scan.Sheet
import app.caboose.shop.ShopPageRead
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.time.LocalDate
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * One question to the app's own code without a phone: a real chat turn, or one of the small questions the app asks a model by itself. It is
 * the way in for the evaluation of models, which lies in a repository of its own and must not lean on the inside of the app: only the shape of
 * the JSON here is agreed on. Test code only. To be called from the main thread of a Robolectric test, one question after the other.
 *
 * In: `task` a name of its own, `kind` (chat, read, mail, price, bill, asks, look, picture, scan, hear, speak, talk, live), `server` the address and `models` its model list, `language`,
 * `zone`, `setup` (folders, services, about_me, history, in_folder, allow, tools_off, instructions) and `input`. An approval is given only for
 * the tools named in `allow`. Pictures and sounds are paths of files, and `keep` is a folder for those that came out.
 *
 * Out, for a chat, `turns`: `answer`, `steps`, `gates` (what was asked for approval), `cards`, `reminders`, `first_ms`, `all_ms`, `cut`. For
 * the others the fields that the app read. `fault` when it broke off.
 */
class EvalEntry : AutoCloseable {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db get() = AppDb.get(app)
    private val prefs get() = Prefs.get(app)
    private val usual = prefs.value; private val zone = TimeZone.getDefault(); private val locale = Locale.getDefault()

    init { TestKeyStore.install() }

    /** The next test in this process finds the app as it was. */
    override fun close() {
        prefs.update { usual }; Catalog.forget(ModelServer.FIRST); Decide.memory = Decide.InMemory(); noTools()
        runBlocking(Dispatchers.IO) { db.clearAllTables() }
        TimeZone.setDefault(zone); Locale.setDefault(locale)
    }

    private fun noTools() = ToolRegistry::class.java.getDeclaredField("inst").run { isAccessible = true; set(null, null) }

    fun answer(t: JsonObject): JsonObject {
        val work = CoroutineScope(Dispatchers.IO).async {
            try { withTimeout(t.long("limit_ms", 180_000)) { fresh(t); one(t) } } catch (e: Exception) { buildJsonObject { put("fault", "${e::class.simpleName}: ${e.message?.take(300)}") } }
        }
        // The app does some of its work on the main thread, which is this one, so it has to stay free for that.
        val main = shadowOf(android.os.Looper.getMainLooper()); val done = CountDownLatch(1)
        work.invokeOnCompletion { done.countDown() }
        do main.idle() while (!done.await(2, TimeUnit.MILLISECONDS))
        @OptIn(ExperimentalCoroutinesApi::class) return work.getCompleted()
    }

    /** Nothing of the question before is left. */
    private suspend fun fresh(t: JsonObject) {
        TimeZone.setDefault(TimeZone.getTimeZone(t.text("zone").ifEmpty { "Europe/Berlin" }))
        val language = t.text("language").ifEmpty { "en" }
        Locale.setDefault(Locale.forLanguageTag(if (language == "en") "en-GB" else language))
        db.clearAllTables()
        app.getSharedPreferences("learned", 0).edit().clear().commit()
        app.getSharedPreferences("folder_chats", 0).edit().clear().commit()
        app.getSystemService(NotificationManager::class.java).cancelAll()
        Decide.memory = Decide.InMemory()
        noTools()
        val url = t.text("server"); val setup = t.obj("setup")
        val off = setup.list("tools_off").associate { it.jsonPrimitive.content to false }
        prefs.update {
            usual.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "not-the-key")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat")), onboarded = true, restored = false, autoMode = false,
                memOn = false, instructions = setup.text("instructions"), language = language, lockOn = true, toolPerm = emptyMap(), toolOn = off,
                searchBy = SearchKind.Searxng.id, searchLogins = mapOf(SearchKind.Searxng.id to SearchLogin(url = url)), searchFreeFallback = false)
        }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(t.text("models")), url = url, at = System.currentTimeMillis()), keep = false)
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    private suspend fun one(t: JsonObject): JsonObject = when (t.text("kind")) {
        "chat" -> chat(t); "read" -> read(t); "mail" -> mail(t); "price" -> price(t); "bill" -> bill(t); "asks" -> asks(t)
        "look" -> senses.look(t.obj("input").text("photo")); "picture" -> senses.picture(t.obj("input")); "scan" -> senses.scan(t.obj("input").text("photo")); "hear" -> senses.hear(t.obj("input").text("sound"))
        "speak" -> senses.speak(t.obj("input").text("text"), kept(t, "wav")); "talk" -> talk(t); "live" -> senses.live(chatOf(t), t.obj("input").list("sounds").map { it.jsonObject }, t.obj("setup").list("history").isNotEmpty(), kept(t, "wav"), gate(t))
        else -> error("unknown kind ${t.text("kind")}")
    }

    // A chat turn, from the message of the person to the last word of the answer

    private val senses = EvalSenses(app)
    private fun kept(t: JsonObject, kind: String, n: Int = 1) = File(t.text("keep").ifEmpty { app.cacheDir.path }, "${t.text("task")}.$n.$kind").path
    private fun gate(t: JsonObject): (AgentEvent.Gate) -> Boolean { val allow = t.obj("setup").list("allow").map { plain(it.jsonPrimitive.content) }.toSet(); return { ev -> listOf(ev.tool, ev.step.name).any { plain(it) in allow } } }

    private suspend fun talk(t: JsonObject): JsonObject { val c = chatOf(t); val i = t.obj("input")
        return buildJsonObject { putJsonArray("turns") { i.list("sounds").map { it.jsonObject }.forEachIndexed { n, s -> add(senses.talk(c, s.text("wav"), s.text("frame").ifEmpty { null }, kept(t, "wav", n + 1), gate(t))) } } } }

    /** The chat of a question, with all that was there before it. */
    private suspend fun chatOf(t: JsonObject): String {
        val setup = t.obj("setup"); val now = System.currentTimeMillis()
        for (a in setup.list("about_me").map { it.jsonObject }) db.dao().insert(Memory(text = a.text("text"), source = "you", pinned = a.flag("always"), createdAt = now - DAY, topic = a.text("topic"), said = true))
        for (s in setup.list("services").map { it.jsonObject }) db.dao().insert(McpServer(name = s.text("name"), url = "${t.text("server")}/mcp/${s.text("name")}", permission = "ask"))
        val ids = setup.list("folders").map { it.jsonObject }.associate { it.text("name") to folder(it, now) }
        // A name of its own: the app keeps for each chat which tools it carries.
        val c = "eval-" + t.text("task")
        db.dao().upsert(Conversation(c, "New chat", now, now))
        setup.text("in_folder").takeIf { it.isNotEmpty() }?.let { n -> FolderChats.mark(app, c, FolderTool.card(FolderDesk.dao(app).one(ids.getValue(n))!!)); AppLock.unlock(app) }
        val said = setup.list("history").map { it.jsonObject }
        said.forEachIndexed { i, m -> if (m.text("picture").isNotEmpty()) senses.drawn(c, m.text("picture"), m.text("text"), now - (said.size - i) * 60_000L) else db.dao().insert(Message(conversationId = c, role = m.text("role"), content = m.text("text"), createdAt = now - (said.size - i) * 60_000L)) }
        return c
    }

    private suspend fun chat(t: JsonObject): JsonObject {
        val c = chatOf(t); val i = t.obj("input"); val allowed = gate(t)
        val turns = ArrayList<JsonObject>(); val says = i.list("say").map { it.jsonPrimitive.content }
        for ((n, say) in says.withIndex()) {
            // Photos and files go with the first message.
            val newest = senses.attach(c, say, if (n > 0) emptyList() else i.list("photos").map { it.jsonPrimitive.content }, if (n > 0) emptyList() else i.list("files").map { it.jsonObject }, System.currentTimeMillis())
            val pictures = ArrayList<JsonObject>(); val clips = ArrayList<JsonObject>()
            val out = StringBuilder(); var steps: List<ToolStep> = emptyList(); val gates = ArrayList<JsonObject>(); val cards = ArrayList<String>()
            val t0 = System.nanoTime(); var first = -1L; var cut: String? = null
            Agent(app).run(c, db.dao().messagesOnce(c), newest, useTools = true) { ev ->
                when (ev) {
                    is AgentEvent.Text -> { if (first < 0 && ev.delta.isNotBlank()) first = (System.nanoTime() - t0) / 1_000_000; out.append(ev.delta) }
                    is AgentEvent.Unsay -> ev.from(out)
                    is AgentEvent.Reworded -> { out.setLength(0); out.append(ev.text) }
                    is AgentEvent.Steps -> steps = ev.steps
                    is AgentEvent.Gate -> {
                        gates += senses.asked(ev, allowed)
                    }
                    is AgentEvent.Image -> pictures += buildJsonObject { val to = File(kept(t, "jpg", turns.size * 10 + pictures.size + 1)); if (ev.path.isNotEmpty()) { to.writeBytes(senses.small(ev.path)); put("file", to.name) }; put("prompt", ev.prompt); put("model", ev.model); put("made", ev.made) }
                    is AgentEvent.Clip -> clips += buildJsonObject { val to = File(kept(t, "wav", turns.size * 10 + clips.size + 1)); AudioStore.sound(ev.path).copyTo(to, overwrite = true); put("sound", to.name); put("text", ev.text) }
                    is AgentEvent.Card -> cards += ev.stored ?: ev.fallback.orEmpty()
                    is AgentEvent.Finished -> cut = ev.cut
                    else -> {}
                }
            }
            db.dao().insert(Message(conversationId = c, role = "assistant", content = out.toString(), createdAt = System.currentTimeMillis()))
            turns += buildJsonObject {
                put("said", say); put("answer", out.toString()); put("first_ms", first); put("all_ms", (System.nanoTime() - t0) / 1_000_000); put("cut", cut)
                putJsonArray("steps") { steps.forEach { s -> addJsonObject { put("name", s.name); put("args", s.args); put("status", s.status); put("result", s.result.take(1_500)) } } }
                putJsonArray("gates") { gates.forEach { add(it) } }
                putJsonArray("pictures") { pictures.forEach { add(it) } }
                putJsonArray("clips") { clips.forEach { add(it) } }
                putJsonArray("cards") { cards.forEach { add(it) } }
                put("reminders", senses.reminders())
            }
        }
        return buildJsonObject { putJsonArray("turns") { turns.forEach { add(it) } } }
    }

    private suspend fun folder(f: JsonObject, now: Long): Long {
        val dao = FolderDesk.dao(app); val people = f.text("kind") == Folder.PEOPLE
        val id = dao.insert(Folder(name = f.text("name"), state = Folder.KEPT, kind = f.text("kind"), createdAt = 1, checkedAt = now, seenAt = now, said = f.text("stands").ifEmpty { Folder.NONE }))
        val mails = f.list("mails").mapIndexed { i, m -> mail(m.jsonObject, id * 100 + i + 1, id, now) }
        if (mails.isNotEmpty()) dao.insertMails(mails)
        val named = HashMap<String, Long>()
        for (e in f.list("entries").map { it.jsonObject }) {
            val from = e["mail"]?.jsonPrimitive?.intOrNull?.let { mails[it - 1] }
            val got = dao.insertEntries(listOf(FolderEntry(folderId = id, kind = e.text("kind"), label = e.text("label"), words = e.text("words"), value = e.text("value"), who = e.text("who"), due = e.text("due"),
                quote = e.text("quote").ifEmpty { "Added by you" }, source = if (from == null) FolderEntry.ADDED else FolderEntry.MAIL, sourceId = from?.id ?: 0, at = from?.at ?: (now - DAY), confirmed = true,
                fix = if (people) FolderEntry.MINE else "", plan = e.text("plan"), about = named[e.text("about")] ?: 0))).single()
            e.text("ref").takeIf { it.isNotEmpty() }?.let { named[it] = got }
        }
        return id
    }

    private fun mail(m: JsonObject, id: Long, folder: Long, now: Long) = FolderMail(id = id, folderId = folder, account = "", box = "", uid = id, sender = m.text("address").ifEmpty { "post@example.org" }, senderName = m.text("from"),
        subject = m.text("subject"), at = m.text("day").takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it).atTime(9, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() } ?: (now - DAY),
        text = m.text("text"), own = m.flag("own"), place = FolderMail.IN, readAt = 1, paper = if (m.flag("paper")) FolderMail.ATTACHED else "")

    // The mails of a folder, read into entries

    private suspend fun read(t: JsonObject): JsonObject {
        val i = t.obj("input"); val now = System.currentTimeMillis(); val zone = java.time.ZoneId.systemDefault()
        val mails = i.list("mails").mapIndexed { n, m -> mail(m.jsonObject, n + 1L, 1, now).copy(readAt = 0) }
        val model = FolderDesk.work(app).model(); val system = FolderRead.entries(PersonLanguage.name(prefs.value.language))
        val entries = ArrayList<FolderEntry>(); var unread = 0
        for (batch in FolderRead.batches(mails, model.room)) {
            val input = FolderRead.input(i.text("name"), batch, zone)
            val got = FolderRead.parsed(model.ask(system, input), batch, zone) ?: FolderRead.parsed(model.ask(system, input), batch, zone)
            if (got == null) unread++ else entries += got
        }
        return buildJsonObject {
            put("unreadable", unread)
            putJsonArray("entries") { entries.forEach { e -> addJsonObject { put("kind", e.kind); put("label", e.label); put("words", e.words); put("value", e.value); put("who", e.who); put("due", e.due); put("doubt", e.doubt); put("quote", e.quote); put("plan", e.plan) } } }
        }
    }

    // One small question each

    private suspend fun mail(t: JsonObject): JsonObject {
        val i = t.obj("input")
        val f = BillMail.MailFacts(i.text("from"), i.text("subject"), i.list("files").map { it.jsonPrimitive.content }, i.text("text"), listed = i.flag("listed"))
        val odds = FolderDesk.work(app).billMail(f)
        return buildJsonObject { put("choice", odds?.maxByOrNull { it.value }?.key); putJsonObject("odds") { odds?.forEach { (k, v) -> put(k, v) } } }
    }

    private suspend fun price(t: JsonObject): JsonObject {
        val r = ShopPageRead.ask(app, t.obj("input").text("page"))
        return if (r == null) buildJsonObject { put("fault", "no answer that can be read") } else buildJsonObject {
            put("title", r.title); put("cents", r.cents); put("currency", r.currency); put("delivery", r.deliveryCents); put("list", r.listCents); put("lowest30", r.stated30Cents)
            put("gone", r.gone); put("many", r.many); put("used", r.used); put("stock", r.stock); putJsonArray("dropped") { r.dropped.forEach { add(it) } }
        }
    }

    private suspend fun bill(t: JsonObject): JsonObject {
        val i = t.obj("input"); val dir = File(app.cacheDir, "eval").apply { mkdirs() }
        val page = if (i.text("photo").isNotEmpty()) senses.paper(i.text("photo")) ?: return buildJsonObject { put("kind", "nothing") } else PaperPage(i.text("page").lines().map { Piece(it, PaperPages.NOWHERE) }, emptyList(), false) { null }
        val made = BillRun.make(app, listOf(Sheet(null, page)), prefs.value, null, dir) ?: return buildJsonObject { put("kind", "nothing") }
        val b = made.note.bill
        return buildJsonObject {
            put("kind", b.kind); put("payee", b.payee); put("account", b.account); put("amount", b.amount); put("currency", b.currency); put("reference", b.reference); put("due", b.due)
            putJsonArray("wrong") { b.wrong.forEach { add(it) } }; putJsonArray("look") { b.look.forEach { add(it) } }; put("say", made.say)
        }
    }

    private suspend fun asks(t: JsonObject): JsonObject {
        val i = t.obj("input")
        val s = Decide.of(prefs.value).scores(RunCheck.questions(), RunCheck.state(i.text("task"), i.text("answer")), 30_000, "background")
        return buildJsonObject { put("asks", RunCheck.asks(s)); put("said", s::class.simpleName) }
    }

    private companion object {
        const val DAY = 86_400_000L
        fun plain(tool: String) = tool.lowercase().replace(Regex("[^a-z0-9]+"), "_")
        fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun JsonObject.flag(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
        fun JsonObject.long(k: String, or: Long) = (this[k] as? JsonPrimitive)?.longOrNull ?: or
        fun JsonObject.obj(k: String) = this[k] as? JsonObject ?: JsonObject(emptyMap())
        fun JsonObject.list(k: String) = this[k] as? JsonArray ?: JsonArray(emptyList())
    }
}
