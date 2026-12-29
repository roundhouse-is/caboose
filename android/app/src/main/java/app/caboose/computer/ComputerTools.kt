package app.caboose.computer

import android.content.Context
import app.caboose.agent.AgentEvent
import app.caboose.agent.Answer
import app.caboose.agent.Budget
import app.caboose.agent.Gates
import app.caboose.agent.PageReading
import app.caboose.agent.ResearchPrep
import app.caboose.agent.StepText
import app.caboose.agent.ToolDef
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolLevels
import app.caboose.agent.ToolStep
import app.caboose.agent.WebPages
import app.caboose.agent.WebText
import app.caboose.browser.QuietRead
import app.caboose.data.AppDb
import app.caboose.data.Message
import app.caboose.net.Json
import app.caboose.turns.Journal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

/**
 * What a chat can do at a connected computer: look at the shared folders, small jobs, sorting, and websites. The
 * texts name no computer and no folder, so they are the same bytes everywhere. The iPhone app has the same, held by `computer/jobs.json`.
 */
object ComputerTools {
    const val FILES = "computer_files"
    const val JOB = "computer_job"
    const val SORT = "computer_sort"
    const val SITE = "computer_website"
    const val ACT = "computer_act"
    const val GROUP = "Your computer"
    val names = listOf(FILES, JOB, SORT, SITE, ACT)
    /** They ask with the card of the computer, which knows the files and the sums. So the chat does not ask before that. */
    val askThemselves = setOf(JOB, SORT, ACT)

    /** Which tools a computer with these words is good for, in the order of the block. */
    fun fit(can: Collection<String>): List<String> {
        val c = ComputerCan.read(can.toList())
        return listOfNotNull(FILES.takeIf { ComputerCan.Folders in c }, JOB.takeIf { ComputerCan.Jobs in c }, SORT.takeIf { ComputerCan.Sort in c }, SITE.takeIf { ComputerCan.Websites in c }, ACT.takeIf { ComputerCan.ActOnWebsites in c })
    }

    /**
     * The tools of a chat. [saved] is what [chat] had at its first message, as "computers|tools". It stays, whatever a computer says later, and only
     * connecting or disconnecting one makes it anew.
     */
    fun offered(computers: List<KnownComputer>, saved: String?): Pair<String, List<String>> {
        val mark = computers.map { it.pairing }.sorted().joinToString(",")
        if (saved != null && saved.substringBefore('|') == mark) return saved to saved.substringAfter('|').split(',').filter { it in names }
        val tools = fit(computers.flatMap { it.can })
        return "$mark|${tools.joinToString(",")}" to tools
    }

    fun of(ctx: Context, chat: String): List<ToolDef> {
        if (!ComputerSwitch.on) return emptyList()
        val computers = runCatching { ComputerStore.get(ctx).book.computers }.getOrDefault(emptyList()).filter { it.access == ComputerStanding.In }
        if (computers.isEmpty()) return emptyList()
        val sp = ctx.getSharedPreferences("computer_tools", Context.MODE_PRIVATE)
        val saved = if (chat.isEmpty()) null else sp.getString(chat, null)
        val (keep, tools) = offered(computers, saved)
        if (chat.isNotEmpty() && keep != saved) sp.edit().putString(chat, keep).apply()
        return all.filter { it.name in tools }
    }

    /** A chat that is gone. */
    fun forget(ctx: Context, chat: String) = ctx.getSharedPreferences("computer_tools", Context.MODE_PRIVATE).edit().remove(chat).apply()

    private fun field(type: String, text: String, one: List<String>? = null) = buildJsonObject {
        put("type", type)
        if (type == "array") put("items", buildJsonObject { put("type", "string") })
        one?.let { l -> put("enum", JsonArray(l.map(::JsonPrimitive))) }
        put("description", text)
    }
    private fun schema(vararg fields: Pair<String, JsonObject>, required: List<String> = emptyList()) = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(fields.toMap()))
        put("required", JsonArray(required.map(::JsonPrimitive)))
    }
    private val WHICH = "computer" to field("string", "Its name when the user says one, else blank")

    val all: List<ToolDef> by lazy { listOf(
        ToolDef(FILES, "computer.files", "Look at the folders of the user's computer that this phone sees, as they are now: nothing syncs, and what is not listed is not there. It gives names, sizes and days, never what is in a file or on a photo: the user can open one under Your computer, Folders. ${JobArgs.OURS} has the new files of jobs. Without folder: the computers, their folders and what each can do. A file is named as folder/path.",
            schema("folder" to field("string", "A folder, or one inside it, such as Holiday/2024"), "find" to field("string", "Words in the name of a file or a folder. Without folder it looks in all of them"), "after" to field("string", "The mark of the next page"), WHICH), "read", "auto", GROUP, run = ::files),
        ToolDef(JOB, "computer.job", "A small job on the user's computer. smaller, turn, jpeg and png make new photos; join and split make new PDFs; zip and unzip. The old files are never changed, and the new ones are kept apart in ${JobArgs.OURS} until put moves them into a folder. Look with computer_files first. A card shows the job, so do not repeat it.",
            schema("do" to field("string", "What to do", listOf("smaller", "turn", "jpeg", "png", "join", "split", "zip", "unzip", "put")),
                "files" to field("array", "Files as folder/path, in their order. A folder stands for all files in it that fit"),
                "side" to field("integer", "smaller: longest side in pixels, 1600 when left out"), "degrees" to field("integer", "turn: 90, 180 or 270 to the right"),
                "name" to field("string", "join, zip: name of the new file"), "pages" to field("array", "split: one new PDF for each, such as 1-3 and 7"),
                "work" to field("string", "put: the work that made the files"), "folder" to field("string", "put: where they go"), WHICH, required = listOf("do")), "remote", "ask", GROUP, run = ::job),
        ToolDef(SORT, "computer.sort", "Sort the loose files of a folder on the user's computer into folders by day, month, year or kind. Name exactly the folder that is meant, also when it is inside another, and never the one around it. The user sees the list first and can undo it for 7 days.",
            schema("folder" to field("string", "The folder, or one inside it, such as Holiday/2024"), "by" to field("string", "What decides the folder", listOf("day", "month", "year", "kind")), WHICH, required = listOf("folder", "by")), "remote", "ask", GROUP, run = ::sort),
        ToolDef(SITE, "computer.website", "Read a website in the browser of the user's computer. Use it for any page as soon as the user says to do it on their computer or names one of their computers, and do not search the web instead. Also for a page that needs their sign-in there. When they name no computer, use web_fetch. open an address, look again, follow a link by its number, back, close. A bank, a payment service or a device at home opens only after they added it there.",
            schema("do" to field("string", "What to do", listOf("open", "look", "follow", "back", "close")), "address" to field("string", "open: the address"), "number" to field("integer", "follow: the number of the link"), WHICH, required = listOf("do")), "read", "auto", GROUP, run = ::website),
        ToolDef(ACT, "computer.act", "One step on the page that computer_website shows: type into a field, choose, tick, or press. secret asks the user to type the password or code of a field, which you never see. The user is asked before each press. Never orders, buys or pays, and never types a password, code or card number as text.",
            schema("do" to field("string", "What to do", listOf("type", "choose", "tick", "press", "secret")), "number" to field("integer", "The number of the thing on the page"), "text" to field("string", "type, choose: the text or the option"),
                "on" to field("boolean", "tick: on or off"), "means" to field("string", "press: what it does, in one short sentence for the user"), WHICH, required = listOf("do", "number")), "remote", "ask", GROUP, run = ::act),
    ) }

    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    private fun JsonObject.number(k: String) = (this[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }?.toInt()

    /** What the computer says is not from the person. */
    private fun outside(text: String) = "<computer_text trust=\"untrusted\">\n${text.replace("computer_text", "computer text")}\n</computer_text>"

    /** [model] is what only the model needs, and no step shows it. */
    private class Not(message: String, model: String = "") : Exception(JobTold.both(message, model))
    private const val UNCLEAR = "That was not clear, so nothing was done."
    private suspend fun told(go: suspend () -> String) = try { go() } catch (e: Not) { "Error: ${e.message}" }

    private fun desks(ctx: Context) = ComputerStore.get(ctx).book.computers.filter { it.access == ComputerStanding.In }.map { ComputerDesk.of(ctx, it.id) }
    private fun name(d: ComputerDesk) = d.name

    /** The one that is meant: by its name, see [JobArgs.which], else the only one that can do it, else the only one that shares the folder, by its name or its id, else the one that answers the chats. */
    private suspend fun desk(a: JsonObject, env: ToolEnv, can: ComputerCan): ComputerDesk {
        val all = desks(env.ctx)
        if (all.isEmpty()) throw Not("No computer is connected.")
        for (d in all) if (d.view.value.computer?.state == null || d.view.value.reach != ComputerDesk.Reach.Here) d.refresh()
        for (d in all) JobArgs.remember(d.view.value.folders.orEmpty())
        val named = JobArgs.which(a.text("computer"), all.map(::name), env.userText).map(all::get).ifEmpty { throw several(all) }
        val able = named.filter { can in ComputerCan.read(it.view.value.computer?.can.orEmpty()) }.ifEmpty { throw Not("${named.joinToString(" and ", transform = ::name)} cannot do this.") }
        val here = able.filter { it.view.value.reach == ComputerDesk.Reach.Here }
        if (here.isEmpty()) throw Not("${name(able.first())} cannot be reached. It may be asleep or off.")
        val chats = env.prefs.value.of(app.caboose.data.ModelJob.Chat).computer
        val root = JobArgs.root(a)
        return here.singleOrNull() ?: here.singleOrNull { d -> d.view.value.folders.orEmpty().any { it.name.equals(root, ignoreCase = true) || it.id.equals(root, ignoreCase = true) } } ?: here.firstOrNull { it.id == chats } ?: throw several(here)
    }
    private fun several(all: List<ComputerDesk>) = Not("There are several computers: ${all.joinToString(", ", transform = ::name)}.", "Say which one as computer. Ask the user when it is not clear.")

    private fun why(said: ComputerDesk.Said, desk: ComputerDesk) = ComputerPageWords.said(said, name(desk), System.currentTimeMillis() / 1000)?.let { "${it.title} ${it.rest}".trim() } ?: ComputerPageWords.FAILED

    private suspend fun files(a: JsonObject, env: ToolEnv): String = told {
        if (a.text("folder").isEmpty() && a.text("find").isEmpty()) {
            val all = desks(env.ctx).ifEmpty { throw Not("No computer is connected.") }
            for (d in all) d.refresh()
            val tools = all.joinToString(" ") { d -> "${name(d)} can do ${fit(d.view.value.computer?.can.orEmpty()).joinToString(", ").ifEmpty { "nothing of this" }}." }
            return@told JobTold.both(outside(all.map { d ->
                val v = d.view.value; val here = v.reach == ComputerDesk.Reach.Here; val own = v.computer?.state?.ownFolder
                val inOwn = if (here && own != null && own.things > 0) (d.list(JobArgs.OWN, "", null, null) as? ComputerDesk.Said.Page)?.items else null
                JobTold.look(name(d), here, v.folders.orEmpty(), own, inOwn)
            }.joinToString("\n")), tools)
        }
        val desk = desk(a, env, ComputerCan.Folders); val find = a.text("find")
        val folders = desk.view.value.folders.orEmpty(); val named = known(desk, a.text("folder"))
        twice(desk, listOf(named))
        // Words without a folder are looked for in all of them.
        val at = if (named.isEmpty()) places(desk) else listOf(JobArgs.pick(named, folders) ?: throw Not("There is no folder \"$named\". The folders: ${(folders.map { it.name } + JobArgs.OURS).joinToString(", ")}."))
        var more: String? = null
        suspend fun look(pick: ComputerPick, alone: Boolean): List<String> {
            val shown = shown(pick, folders); val path = pick.path.trimEnd('/')
            val said = desk.list(pick.folder, path, find, a.text("after").ifEmpty { null })
            if (said !is ComputerDesk.Said.Page) { if (alone) throw Not(why(said, desk)); return listOf("$shown: ${why(said, desk)}") }
            if (alone) more = said.more
            // The computer looks at the names of files alone.
            val inName = if (find.isEmpty()) emptyList() else list(desk, ComputerPick(pick.folder, path)).orEmpty().filter { it.files != null && it.name.contains(find, ignoreCase = true) }
            val itself = if (alone || !shown.contains(find, ignoreCase = true)) emptyList() else listOf("$shown/ (folder)")
            return itself + (inName + said.items).map { i -> JobArgs.ref(shown, i.path) + if (i.files != null) "/ (folder, ${JobWords.files(i.files)})" else " (${ComputerPageWords.size(i.bytes)}, ${day(i.changed)})" }
        }
        var lines = at.flatMap { look(it, alone = named.isNotEmpty()) }
        // Somebody who looks in the wrong folder hears where it is.
        if (lines.isEmpty() && find.isNotEmpty() && named.isNotEmpty()) lines = places(desk).filter { it != at.single() }.flatMap { look(it, alone = false) }.let { l -> if (l.isEmpty()) l else listOf("Not in ${JobArgs.shown(named)}, but here:") + l }
        if (lines.isEmpty() && find.isNotEmpty()) JobTold.both("Nothing there has \"$find\" in its name.", "Say so to the user. Take no other folder in its place.")
        else outside(lines.joinToString("\n").ifEmpty { "There is nothing in it." }) + more?.let { StepText.forModel("There is more: the same again with after=\"$it\".") }.orEmpty() + ids(at, folders)
    }
    /** One short question where a call names one of two folders of a name, see [JobArgs.twice]. Two that hold the same are told apart by some of their files. */
    private suspend fun twice(desk: ComputerDesk, refs: List<String>, notBegun: Boolean = false) {
        val folders = desk.view.value.folders.orEmpty()
        for (ref in refs) {
            if (JobArgs.twice(ref, folders) == null) continue
            val asked = JobArgs.twice(ref, folders, JobArgs.alike(ref, folders).associate { it.id to firstFiles(desk, it) })!!
            throw Not(asked.said, if (notBegun) "${asked.why} ${JobTold.NOT_BEGUN}" else asked.why)
        }
    }
    private suspend fun firstFiles(desk: ComputerDesk, folder: SharedFolder): List<String> {
        val items = (desk.list(folder.id, "", null, null) as? ComputerDesk.Said.Page)?.items.orEmpty()
        return (items.filter { it.files == null }.ifEmpty { items }).take(JobArgs.FILE_NAMES).map { ComputerText.clean(it.name, ComputerText.NAME) }
    }
    /** For the model, where [at] holds a folder with the name of another: the lines say the name, and a file of it is named by the id. */
    private fun ids(at: List<ComputerPick>, folders: List<SharedFolder>): String {
        val same = at.mapNotNull { p -> folders.firstOrNull { it.id == p.folder } }.filter { f -> folders.count { it.name.equals(f.name, ignoreCase = true) } > 1 }
        return when {
            same.isEmpty() -> ""
            same.size == 1 -> StepText.forModel("This is ${same[0].id}, one of the folders called ${same[0].name}. Name it and its files with ${same[0].id} in place of the name.")
            else -> StepText.forModel("Several folders are called ${same[0].name}: ${same.joinToString(", ") { it.id }}. The lines with that name come from all of them. Look in one by its id before a file of it is named.")
        }
    }
    private fun places(desk: ComputerDesk) = desk.view.value.folders.orEmpty().filter { it.away == null }.map { ComputerPick(it.id, "") } + ComputerPick(JobArgs.OWN, "")
    /** The name of the folder, for the eye: a person never reads an id. */
    private fun shown(pick: ComputerPick, folders: List<SharedFolder>) = folders.firstOrNull { it.id == pick.folder }?.name ?: JobArgs.OURS
    /** How a call names the folder: by its id where another has the same name, which [JobArgs.pick] takes. */
    private fun by(pick: ComputerPick, folders: List<SharedFolder>) = folders.firstOrNull { it.id == pick.folder }?.let { f -> if (folders.count { it.name.equals(f.name, ignoreCase = true) } > 1) f.id else f.name } ?: JobArgs.OURS
    /** The folder as the computer spells it, with the one around it when somebody gave only the name of one inside. */
    private suspend fun known(desk: ComputerDesk, folder: String): String {
        val folders = desk.view.value.folders.orEmpty()
        if (folder.isEmpty() || JobArgs.twice(folder, folders) != null) return folder
        JobArgs.pick(folder, folders)?.let { pick ->
            val path = pick.path.trim('/').split('/').filter { it.isNotEmpty() }.fold("") { at, name -> JobArgs.ref(at, JobArgs.spelled(name, list(desk, ComputerPick(pick.folder, at)).orEmpty())).trimStart('/') }
            return JobArgs.ref(by(pick, folders), path)
        }
        return JobArgs.within(folder, places(desk).map { by(it, folders) to list(desk, it).orEmpty() }) ?: folder
    }
    private fun day(at: Long) = java.time.Instant.ofEpochSecond(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()

    private suspend fun list(desk: ComputerDesk, at: ComputerPick): List<ComputerItem>? {
        val all = mutableListOf<ComputerItem>(); var after: String? = null
        do {
            val page = desk.list(at.folder, at.path, null, after) as? ComputerDesk.Said.Page ?: return null
            all += page.items; after = page.more
        } while (after != null && page.items.isNotEmpty() && all.size <= 5_000)
        return all
    }

    private suspend fun job(a: JsonObject, env: ToolEnv): String = told {
        val desk = desk(a, env, ComputerCan.Jobs)
        twice(desk, JobArgs.refs(a), notBegun = true)
        begin(JobArgs.job(a, desk.view.value.folders.orEmpty()) { list(desk, it) }, desk, env, JOB)
    }
    private suspend fun sort(a: JsonObject, env: ToolEnv): String = told {
        val desk = desk(a, env, ComputerCan.Sort)
        twice(desk, listOf(a.text("folder")), notBegun = true)
        val folders = desk.view.value.folders.orEmpty(); val inside = ComputerCan.SortInside in ComputerCan.read(desk.view.value.computer?.can.orEmpty())
        val made = JobArgs.made(env.db.dao().messagesOnce(env.chat).mapNotNull(::note).filter { it.computer == desk.id })
        val read = JobArgs.sort(JsonObject(a + ("folder" to JsonPrimitive(known(desk, a.text("folder"))))), folders, inside, name(desk), made)
        begin(read, desk, env, SORT, if (inside) JobArgs.other(read, made, env.userText, folders) else null)
    }
    /** [other] is another folder that may be meant. The card offers it, and it gets a card of its own. */
    private suspend fun begin(read: JobArgs.Read, desk: ComputerDesk, env: ToolEnv, tool: String, other: JobArgs.Read.What? = null): String = when (read) {
        is JobArgs.Read.Not -> throw Not(read.said, "${read.why} ${JobTold.NOT_BEGUN}")
        is JobArgs.Read.Step, is JobArgs.Read.Secret -> throw Not(UNCLEAR)
        is JobArgs.Read.What -> {
            // An answer that was cut off asks for the same once more. It goes on with the one that is there.
            val offer = other?.let { OtherFolder(JobArgs.instead(it)) }
            val run = run(desk, env, tool, offer); val rows = env.db.dao().messagesOnce(env.chat)
            val before = JobRun.before(rows.mapNotNull(::note), read.what, desk.id, now(), desk::work) { n -> n.work in JobRun.handed || heard(n, rows, env) }
            val end = when (before?.then) {
                null -> run.start(read.what, read.folder)
                JobRun.Companion.Then.Same -> run.start(read.what, read.folder, again = before.note)
                JobRun.Companion.Then.Follow -> run.goOn(before.note)
                JobRun.Companion.Then.Over -> JobRun.End.Over(before.note, before.work!!).also { JobRun.handed += before.note.work }
            }
            if (done(end)) env.acted()
            if (other != null && offer?.taken == true && end is JobRun.End.Over) begin(other, desk, env, tool) + JobTold.instead(other.folder, read.folder)
            else tell(end, env, before = before?.then == JobRun.Companion.Then.Over)
        }
    }

    private fun now() = System.currentTimeMillis() / 1000
    private fun note(m: Message) = if (m.kind == JobNote.KIND) JobNote.of(m.content) else null
    /** The cards of a run of the timetable from before the system stopped it, without those whose end the model has heard. */
    private suspend fun left(env: ToolEnv): List<JobNote> = if (!env.resumed) emptyList() else env.db.dao().messagesOnce(env.chat).let { rows -> rows.mapNotNull(::note).filterNot { heard(it, rows, env) } }
    /** The chat still has the call that told the model how [n] ended. The answer stands after the card, and some models count their calls anew in each. */
    private fun heard(n: JobNote, rows: List<Message>, env: ToolEnv): Boolean {
        val call = n.told?.ifEmpty { null } ?: return false
        fun List<ToolStep>.has() = any { it.id == call && it.name.startsWith("computer.") && it.result != Journal.CLOSED }
        return env.before.has() || rows.dropWhile { note(it)?.work != n.work }.any { m -> m.toolJson?.let { runCatching { Json.decodeFromString<List<ToolStep>>(it) }.getOrNull() }.orEmpty().has() }
    }

    private fun done(end: JobRun.End) = end is JobRun.End.Over && end.work.state is ComputerWorkState.Ended && end.note.yes != false

    private fun run(desk: ComputerDesk, env: ToolEnv, tool: String, other: OtherFolder? = null) = JobRun(
        desk,
        auto = { env.prefs.value.autoMode || ToolLevels.of(env.prefs.value, all.first { it.name == tool }) == "auto" },
        post = { env.show(AgentEvent.AtComputer(it)) },
        change = { work, f -> JobNotes.change(env.ctx, work, f) },
        ask = { note, card -> ask(note, card, env, tool, other) },
        now = { System.currentTimeMillis() / 1000 },
        patience = if (env.alone) JobRun.ALONE else JobRun.PATIENCE,
    )

    /** The question of the card, on the ways of every other approval: Your turn, a notice while the app is away, and in Live. In a chat the card of the job asks it. */
    private suspend fun ask(note: JobNote, card: ComputerOkCard, env: ToolEnv, tool: String, other: OtherFolder? = null): Boolean? {
        val q = JobWords.question(card, note.folder)
        val press = card.deed == ComputerDeed.Press
        val step = ToolStep(env.call, all.first { it.name == tool }.label, "", "waiting", risk = "remote")
        // A press is always a tap, so "Always" would promise too much.
        val gate = AgentEvent.Gate(step, (listOf(q.title) + q.lines + q.rows).filter { it.isNotEmpty() }.joinToString("\n"), CompletableDeferred(), if (press) "" else tool, yes(card), own = tool, work = note.work, other = other)
        val title = AppDb.get(env.ctx).dao().conversation(env.chat)?.title.orEmpty()
        val yes = Gates.ask(gate, chatId = env.chat, chatTitle = title, isRun = env.alone, temporary = env.temporary) { env.show(gate) }
        return if (yes) true else false.takeIf { gate.answer == Answer.No || gate.answer == Answer.Stopped }
    }

    /** The word on the button. */
    fun yes(card: ComputerOkCard) = when (card.deed) { ComputerDeed.Press -> "Press it"; ComputerDeed.Move -> "Move them"; ComputerDeed.Put -> "Put them there"; ComputerDeed.Delete -> "Delete them"; else -> "Go on" }

    /** The end of a work is told once: from then on the chat has it. */
    private suspend fun tell(end: JobRun.End, env: ToolEnv, before: Boolean = false): String {
        val note = end.note
        return when (end) {
            is JobRun.End.Refused -> "Error: ${JobTold.refused(note, now())}"
            is JobRun.End.GoesOn -> JobTold.goesOn(note, end.here)
            is JobRun.End.Waits -> if (end.lost) JobTold.lost(note) else JobTold.waits(note)
            is JobRun.End.Over -> {
                JobNotes.change(env.ctx, note.work) { it.copy(told = env.call) }
                val made = (end.work.state as? ComputerWorkState.Ended)?.content?.files.orEmpty().takeIf { note.what is ComputerWhat.Job }.orEmpty()
                val more = (end.work.state as? ComputerWorkState.Ended)?.content?.count?.minus(made.size)?.takeIf { it > 0 && made.isNotEmpty() }
                val files = (if (made.isEmpty()) "" else "\nThe new files, kept apart from the old ones:\n" + outside(made.joinToString("\n") { JobArgs.ref(JobArgs.OURS, it.path) } + (more?.let { "\nand $it more" }.orEmpty()))) +
                    JobWords.notDone(end.work.tried).let { if (it.isEmpty()) "" else "\n" + outside(it.joinToString("\n")) }
                (if (JobFace.of(note, end.work, here = true, paired = true, now()).tone == JobFace.Tone.Bad) "Error: " else "") +
                    JobTold.over(note, end.work, before, now(), files, if (made.isEmpty()) "" else JobTold.made(note.work, JobArgs.source((note.what as ComputerWhat.Job).content.from, ComputerDesk.of(env.ctx, note.computer).view.value.folders.orEmpty())))
            }
        }
    }

    // Websites

    /** The page that is open, for each chat and computer: a number means something only on the page that the model has read. */
    private class Open(val stamp: String, val things: List<ComputerWebThing>, val website: String, val address: String, /** The person typed its password on the phone, and it was not sent since. */ var typed: Boolean = false)
    private val pages = ConcurrentHashMap<String, Open>()
    private fun at(env: ToolEnv, desk: ComputerDesk) = "${env.chat} ${desk.id}"

    private suspend fun website(a: JsonObject, env: ToolEnv): String = told {
        val desk = desk(a, env, ComputerCan.Websites)
        val here = pages[at(env, desk)]
        when (a.text("do")) {
            "open" -> {
                val (site, address) = JobArgs.website(a.text("address")).also { if (it.first.isEmpty()) throw Not(UNCLEAR, "\"open\" needs \"address\".") }
                page(desk.hear(ComputerCall.OpenWebsite(ComputerCallOpenWebsiteInner(site, address)), PAGE), desk, env, site, read = address ?: "https://$site/")
            }
            "look" -> page(desk.hear(ComputerCall.LookAtPage, PAGE), desk, env, here?.website.orEmpty(), here?.typed == true)
            "follow" -> {
                here ?: throw Not(JobWords.why(ComputerWhy.NothingOpen, name(desk)))
                page(desk.hear(ComputerCall.FollowLink(ComputerCallFollowLinkInner(here.stamp, a.number("number") ?: throw Not(UNCLEAR, "\"follow\" needs \"number\"."))), PAGE), desk, env, here.website)
            }
            "back" -> page(desk.hear(ComputerCall.GoBack, PAGE), desk, env, here?.website.orEmpty())
            "close" -> { pages.remove(at(env, desk)); desk.hear(ComputerCall.CloseWebsite); "The page is closed." }
            else -> throw Not(UNCLEAR, "\"do\" is one of open, look, follow, back, close.")
        }
    }

    private suspend fun act(a: JsonObject, env: ToolEnv): String = told {
        val desk = desk(a, env, ComputerCan.ActOnWebsites)
        val here = pages[at(env, desk)] ?: throw Not("No page is open.", "Open it with computer_website first.")
        val step = when (val s = JobArgs.step(a)) { is JobArgs.Read.Step -> s; is JobArgs.Read.Secret -> return@told secret(s.number, here, desk, env); is JobArgs.Read.Not -> throw Not(UNCLEAR, s.why); else -> throw Not(UNCLEAR) }
        val press = PressNote(ComputerText.clean(here.things.firstOrNull { it.number == step.number }?.label.orEmpty(), ComputerText.NAME), here.website, a.text("means"))
        // The run was stopped and goes on: each press of before counts once, and is not done a second time.
        if (step.step is ComputerStep.Press) JobRun.pressed(left(env), press, desk.id, now(), desk::work)?.let { b ->
            here.typed = false
            val end = if (b.then == JobRun.Companion.Then.Over) JobRun.End.Over(b.note, b.work!!) else run(desk, env, ACT).goOn(b.note)
            if (done(end)) env.acted()
            return@told tell(end, env, before = true)
        }
        val heard = desk.hear(ComputerCall.ActOnPage(ComputerCallActOnPageInner(here.stamp, step.number, step.step)), PAGE)
        if (step.step is ComputerStep.Type && (heard.result as? ComputerCallResult.Fault)?.content?.why == ComputerWhy.Secret)
            throw Not("Caboose types nothing into this field by itself.", "For a password or a code use do=secret: the user types it on the phone. A card number only the user types, at ${name(desk)}.")
        val work = (heard.result as? ComputerCallResult.Work)?.content ?: return@told page(heard, desk, env, here.website, here.typed)
        val end = JobRun.forgetting(here.typed, { here.typed = it }) { run(desk, env, ACT).press(work, press) }
        val told = tell(end, env)
        if (!done(end)) return@told told
        env.acted()
        told + "\nThe page after it:\n" + page(desk.hear(ComputerCall.LookAtPage, PAGE), desk, env, here.website)
    }

    /** The person types a password or a code on the card, and it goes from there to the computer. Only that it was done comes back. */
    private suspend fun secret(number: Int, here: Open, desk: ComputerDesk, env: ToolEnv): String {
        val thing = here.things.firstOrNull { it.number == number } ?: throw Not("There is no $number on the page.")
        // In any other field the page would show it afterwards, and the model reads the page.
        val code = when (thing.kind) { ComputerThingKind.Password -> false; ComputerThingKind.Code -> true; else -> throw Not("This is no field for a password or a code.") }
        val site = ComputerWebsites.at(here.address, desk.view.value.sites)
        if (site?.onlyLooking == true) throw Not("Caboose only looks there, so nothing was filled in.", "Do not ask for the ${if (code) "code" else "password"}. The user signs in again at ${name(desk)}.")
        val typed = TypedSecret(code)
        val website = JobWords.website(here.address).ifEmpty { here.website }
        val step = ToolStep(env.call, all.first { it.name == ACT }.label, "", "waiting", risk = "remote")
        val gate = AgentEvent.Gate(step, JobWords.secret(code, website, ComputerText.clean(thing.label, ComputerText.NAME), name(desk), site?.let { ComputerWebsites.day(it.signedIn, now()) }, site?.host?.takeUnless { ComputerWebsites.isAt("https://$it/", website) }), CompletableDeferred(), "", JobWords.FILL, own = ACT, secret = typed)
        val title = AppDb.get(env.ctx).dao().conversation(env.chat)?.title.orEmpty()
        try {
            if (!Gates.ask(gate, chatId = env.chat, chatTitle = title, isRun = env.alone, temporary = env.temporary) { env.show(gate) } || !typed.ready)
                return JobTold.both("The ${if (code) "code" else "password"} was not typed${if (gate.answer == Answer.CannotAsk) ", because nobody was there" else ""}, so nothing was filled in.",
                    "Do not ask for it in the chat." + if (site != null && gate.answer != Answer.CannotAsk) " Say in one short sentence that the user can also sign in at ${name(desk)}." else "")
            val heard = desk.hear(ComputerCall.ActOnPage(ComputerCallActOnPageInner(here.stamp, number, ComputerStep.Secret(ComputerStepSecretInner(typed.take())), ComputerSaidYes.Person)), PAGE)
            if ((heard.result as? ComputerCallResult.Fault)?.content?.why == ComputerWhy.CallNotKnown)
                throw Not("Caboose on ${name(desk)} is too old to take a password from the phone. The user can sign in there, under Websites, or update it.")
            return page(heard, desk, env, here.website, typed = !code || here.typed)
        } finally { typed.take() }
    }

    /** [read] is the address that was asked for, which the phone reads itself where the computer has no browser, see [noBrowser]. */
    private suspend fun page(heard: ComputerDesk.Heard, desk: ComputerDesk, env: ToolEnv, site: String, typed: Boolean = false, read: String? = null): String {
        val p = when (val r = heard.result) {
            is ComputerCallResult.WebPage -> r.content
            is ComputerCallResult.Fault -> if (r.content.why == ComputerWhy.NoBrowser) return noBrowser(desk, env, site, read) else throw Not(JobWords.why(r.content.why, name(desk), website = true))
            else -> throw Not(why(heard.said, desk))
        }
        // A card of before about this website says nothing that is still true.
        env.show(AgentEvent.SignIn(p.address))
        val filled = ComputerWebsites.stillFilled(typed, pages[at(env, desk)]?.address, p.address, p.things.any { it.kind == ComputerThingKind.Password })
        pages[at(env, desk)] = Open(p.stamp, p.things, site, p.address, filled)
        return outside(ComputerPageText.of(p)) + if (filled) "\n${ComputerWebsites.FILLED}" else again(p, desk, env)
    }

    /** Where the computer can show the links to browsers, the chat gets a card with the button for it. The call itself is only for the person, see [BrowserLinks]. */
    private suspend fun noBrowser(desk: ComputerDesk, env: ToolEnv, site: String, read: String?): String {
        val system = desk.view.value.computer?.state?.computer?.system
        val card = ComputerCan.ShowBrowsers in desk.view.value.can && site.isNotEmpty() && !env.alone && !env.part && !env.voice
        if (card) env.show(AgentEvent.SignIn("https://$site/", SignInNote(desk.id, name(desk), site, now(), system ?: ComputerSystem.Mac)))
        val phone = read?.let { onPhone(it, desk, card, system, env) }
        return phone?.text ?: throw Not(JobWords.why(ComputerWhy.NoBrowser, name(desk), system = system), ComputerWebsites.noBrowser(card, name(desk), tried = phone?.tried == true, signedIn = phone?.signedIn == true))
    }

    /**
     * [text] is the page, null where it was not read. [tried]: the phone looked, and the page did not come, so the model is not sent to web_fetch for it.
     * [signedIn]: the person signed in to that website at the computer, so the public page is not what they asked for, and the model is told that.
     */
    private class Phoned(val text: String? = null, val tried: Boolean = false, val signedIn: Boolean = false)

    /**
     * A public page is read here, in the same step, as web_fetch reads it and under its limits: it has to be set to read without asking, and the
     * text is marked as from outside. Nothing is read where the person signed in to that website at the computer: the public page is not what they
     * asked for there. And nothing of a page that wants a sign-in, or that went through an address which is not public: only a browser at the computer helps there.
     */
    private suspend fun onPhone(url: String, desk: ComputerDesk, card: Boolean, system: ComputerSystem?, env: ToolEnv): Phoned {
        if (!PageReading.isPublic(url) || (env.prefs.value.toolOn[WebPages.NAME] == false) || (env.prefs.value.toolPerm[WebPages.NAME] ?: "auto") != "auto") return Phoned()
        // The news of a sign-in may still be on its way, and what is kept will do when no answer comes.
        if (ComputerCan.SignIns in desk.view.value.can) desk.askSites()
        fun signedIn(addresses: List<String>) = addresses.any { ComputerWebsites.at(it, desk.view.value.sites) != null }
        if (signedIn(listOf(url))) return Phoned(signedIn = true)
        val page = (try { QuietRead.look(url) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }) ?: return Phoned(tried = true)
        val seen = ResearchPrep.pageAddresses(page)
        if (seen.any { !PageReading.isPublic(it) }) return Phoned(tried = true)
        if (signedIn(seen)) return Phoned(signedIn = true)
        val head = ComputerWebsites.readHere(name(desk), page.readBy) + StepText.forModel(ComputerWebsites.readOnly(card, name(desk), system))
        return Phoned(head + "\n" + WebText.web(WebPages.show(page, "", "", minOf(WebPages.room(env), Budget.forCtx(env.window).toolResultChars) - head.length - 80)))
    }

    /** What the model hears when the page asks for a password on a website where the person signed in before. Where the phone types nothing, the chat gets a card for it. */
    private suspend fun again(p: ComputerWebPage, desk: ComputerDesk, env: ToolEnv): String {
        val can = desk.view.value.can
        if (ComputerCan.SignIns !in can) return ""
        if (p.things.none { it.kind == ComputerThingKind.Password }) return ""
        // The news of a sign-in may still be on its way, and what is kept will do when no answer comes.
        desk.askSites()
        val site = ComputerWebsites.at(p.address, desk.view.value.sites) ?: return ""
        val may = when {
            site.onlyLooking != true && ComputerCan.ActOnWebsites in can && !env.alone -> ComputerWebsites.May.Type
            env.alone || env.part || env.voice -> ComputerWebsites.May.Words
            else -> ComputerWebsites.May.Card
        }
        if (may == ComputerWebsites.May.Card) env.show(AgentEvent.SignIn(p.address, SignInNote(desk.id, name(desk), site.host, site.signedIn)))
        return StepText.forModel(ComputerWebsites.told(may, site.signedIn, name(desk), now()))
    }

    /** A browser may need a while for a page, and the computer ends it by itself after that. */
    private val PAGE = ComputerBound.ANSWER * 4
}

/** A page of a website for the model. */
object ComputerPageText {
    fun of(p: ComputerWebPage): String = buildString {
        appendLine("${p.title}\n${p.address}\n")
        appendLine(p.text)
        if (p.cut) appendLine("(The text goes on. Follow a link to a page that says more.)")
        if (p.things.isNotEmpty()) appendLine("\nOn the page, by number:")
        for (t in p.things) appendLine("${t.number} ${t.kind.string} \"${t.label}\"" + (if (t.sameSite == false) ", leads to another website" else "") + (t.value?.let { ", has \"$it\"" }.orEmpty()) + (t.on?.let { if (it) ", on" else ", off" }.orEmpty()) + (t.options?.let { o -> ": ${o.joinToString(", ") { "\"$it\"" }}" }.orEmpty()))
        if (p.more) appendLine("(There are more things than these.)")
        if (p.loads) appendLine("(It still loads. Look again for the rest.)")
        if (p.heldBack == true) appendLine("(The page wanted to send something, and that was held back. Only a press sends.)")
    }.trimEnd()
}
