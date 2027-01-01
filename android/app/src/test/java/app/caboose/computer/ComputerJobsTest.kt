package app.caboose.computer

import app.caboose.agent.KeepRules
import app.caboose.agent.LinkFields
import app.caboose.agent.PartTools
import app.caboose.agent.StepText
import app.caboose.agent.StepWords
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolShort
import app.caboose.agent.builtIn
import app.caboose.mail.PlainBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds

/** Jobs at the computer: their card, the words of a model, the tools of a chat, and one from its start to its end. The iPhone app reads the same cases. */
class ComputerJobsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val doc = Json.parseToJsonElement(javaClass.getResource("/computer/jobs.json")!!.readText()).jsonObject
    private val now = doc["now"]!!.jsonPrimitive.long
    private fun cases(k: String, count: Int) = doc[k]!!.jsonArray.also { assertEquals(k, count, it.size) }
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun words(e: JsonElement?) = e?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
    private fun yes(c: JsonObject, k: String) = c[k]?.jsonPrimitive?.boolean ?: true

    @Test fun theCardSaysHowItStandsAndOffersOnlyWhatWorks() {
        for (c in cases("faces", 52).map { it.jsonObject }) {
            val name = c.text("name")!!
            val note = JobNote.of(c["note"].toString())!!
            assertEquals(name, note, JobNote.of(note.encode()))
            val work = c["work"]?.let { ContractReading.read<ComputerWork>(it.toString())!! }
            val face = JobFace.of(note, work, yes(c, "here"), yes(c, "paired"), now, loaded = c["loaded"]?.jsonPrimitive?.boolean ?: false)
            assertEquals(name, c.text("title"), face.title)
            assertEquals(name, c.text("tone"), face.tone.name)
            assertEquals(name, words(c["lines"]), face.lines)
            assertEquals(name, words(c["taps"]), face.taps.map { it.name })
            assertEquals(name, words(c["rows"]), face.rows)
        }
    }

    @Test fun theWordsOfAModelBecomeAJobOrSayWhatIsMissing() = runBlocking {
        val folders = doc["folders"]!!.jsonObject.map { (id, f) -> SharedFolder(id, f.jsonObject.text("name")!!, 1) }
        fun list(at: ComputerPick) = doc["folders"]!!.jsonObject[at.folder]!!.jsonObject["files"]!!.jsonArray.map { it.jsonArray }.map { ComputerItem(it[0].jsonPrimitive.content, it[0].jsonPrimitive.content, it[1].jsonPrimitive.intOrNull, 1, 1) }
        for (c in cases("args", 32).map { it.jsonObject }) {
            val a = c["args"]!!.jsonObject
            val read = when (c.text("tool")) { "job" -> JobArgs.job(a, folders) { list(it) }; "sort" -> JobArgs.sort(a, folders, c["inside"]?.jsonPrimitive?.boolean ?: false, "Work PC", c["old"]?.jsonArray?.map(::pick)?.let { it[0] to it[1] }); else -> JobArgs.step(a) }
            val want = c.text("not")?.let { JobArgs.Read.Not(it, c.text("said").orEmpty()) }
                ?: c["secret"]?.jsonPrimitive?.int?.let { JobArgs.Read.Secret(it) }
                ?: c["step"]?.jsonObject?.let { JobArgs.Read.Step(it["number"]!!.jsonPrimitive.int, Json.decodeFromJsonElement(it["step"]!!)) }
                ?: JobArgs.Read.What(Json.decodeFromJsonElement(c["what"]!!), c.text("folder")!!)
            assertEquals(c.text("name"), want, read)
        }
        for (w in cases("websites", 4).map { it.jsonArray }) assertEquals(w[1].jsonPrimitive.content to w[2].jsonPrimitive.contentOrNull, JobArgs.website(w[0].jsonPrimitive.content))
        for (w in cases("yes", 3).map { it.jsonArray }) assertEquals(w[1].jsonPrimitive.content, ComputerTools.yes(card(ComputerDeed.entries.first { it.string == w[0].jsonPrimitive.content })))
    }

    private fun pick(p: JsonElement) = ComputerPick(p.jsonArray[0].jsonPrimitive.content, p.jsonArray[1].jsonPrimitive.contentOrNull.orEmpty())

    /** After a job "that folder" can be two, and the card offers the other. Never when the person named one, and never a third. */
    @Test fun theCardOffersTheOtherFolderOfTheJob() {
        val folders = doc["folders"]!!.jsonObject.map { (id, f) -> SharedFolder(id, f.jsonObject.text("name")!!, 1) }
        for (c in cases("others", 10).map { it.jsonObject }) {
            val files = c["files"]!!.jsonArray.map { it.jsonPrimitive.content }.map { ComputerItem(it.substringAfterLast('/'), it, null, 1, 1) }
            val note = JobNote("c-1", work = "w-1", what = ComputerWhat.Job(ComputerWhatJobInner(ComputerJob.Unzip, c["from"]!!.jsonArray.map(::pick))),
                last = ComputerWork("w-1", ComputerWorkKind.Job, "", 1, null, ComputerWorkState.Ended(ComputerOutcome(files, files.size, emptyList())), null))
            val at = pick(c["sorts"]!!); val made = JobArgs.made(listOf(note))
            fun other(m: Pair<ComputerPick, ComputerPick>?) = JobArgs.other(JobArgs.Read.What(ComputerWhat.Sort(ComputerWhatSortInner(at.folder, at.path.ifEmpty { null }, ComputerSortBy.Month)), ""), m, c.text("said")!!, folders)
            val want = c["other"]?.jsonArray?.map { it.jsonPrimitive.contentOrNull }
            assertEquals(c.text("name"), want?.let { JobArgs.Read.What(ComputerWhat.Sort(ComputerWhatSortInner(it[0]!!, it[1], ComputerSortBy.Month)), it[2]!!) }, other(made))
            assertEquals(c.text("name"), want?.get(3), other(made)?.let(JobArgs::instead))
            // Something else came after the job, so "that folder" is not one of its.
            assertNull(c.text("name"), other(JobArgs.made(listOf(note, JobNote("c-1", work = "w-2", what = sort)))))
        }
    }

    /** The own folder has the name that a person knows, with what is in it, and no word of the contract gets out. */
    @Test fun theLookNamesTheNewFilesAndWhereTheyLie() {
        for (c in cases("looks", 5).map { it.jsonObject }) {
            val folders = c["folders"]!!.jsonArray.map { it.jsonArray }.map { f -> SharedFolder(f[0].jsonPrimitive.content, f[0].jsonPrimitive.content, f[1].jsonPrimitive.int, SharedFolder.Gone(null).takeIf { f[2].jsonPrimitive.boolean }) }
            assertEquals(c.text("name"), c.text("says"), JobTold.look("Work PC", yes(c, "here"), folders, Json.decodeFromJsonElement(c["own"]!!), c["inOwn"]?.let { Json.decodeFromJsonElement<List<ComputerItem>>(it) }))
        }
        val folders = doc["folders"]!!.jsonObject.map { (id, f) -> SharedFolder(id, f.jsonObject.text("name")!!, 1) }
        for (c in cases("sources", 4).map { it.jsonArray }) {
            val source = JobArgs.source(c[1].jsonArray.map { p -> ComputerPick(p.jsonArray[0].jsonPrimitive.content, p.jsonArray[1].jsonPrimitive.content) }, folders)
            assertEquals(c[0].jsonPrimitive.contentOrNull, source)
            assertTrue(JobTold.made("w-1", source), JobTold.made("w-1", source).contains(source?.let { "the one they spoke of, $it, and only then Caboose's folder" } ?: "the one they spoke of, and only then Caboose's folder"))
        }
        val twins = listOf(SharedFolder("f-1", "Photos", 1), SharedFolder("f-2", "photos", 1))
        assertEquals(listOf("f-1", "f-2", "f-2"), listOf("Photos/a.jpg", "photos/a.jpg", "photos").map { JobArgs.pick(it, twins)!!.folder })
        val best = listOf("Best", "a", "A").map { ComputerItem(it, it, 1, 1, 1) }
        assertEquals(listOf("Best", "a", "A", "other"), listOf("best", "a", "A", "other").map { JobArgs.spelled(it, best) }); assertEquals("a", JobArgs.spelled("a", best.take(1)))
        for (c in cases("within", 6).map { it.jsonArray }) {
            val places = c[1].jsonArray.map { p -> p.jsonArray[0].jsonPrimitive.content to p.jsonArray[1].jsonArray.map { ComputerItem(it.jsonPrimitive.content, it.jsonPrimitive.content, 1, 1, 1) } + ComputerItem("a.jpg", "a.jpg", null, 1, 1) }
            assertEquals("$c", c[2].jsonPrimitive.contentOrNull, JobArgs.within(c[0].jsonPrimitive.content, places))
        }
        assertEquals("Looked into Caboose's folder/Smaller photos on your computer", StepWords.say("computer_files", """{"folder":"own/Smaller photos"}""", done = true))
    }

    /** Two folders of one name: the first is not taken without a word. One short question shows both, and the id of one is the answer. */
    @Test fun twoFoldersOfOneNameLeadToOneQuestion() = runBlocking {
        for (c in cases("twice", 11).map { it.jsonObject }) {
            val folders = c["folders"]!!.jsonArray.map { it.jsonArray }.map { f -> SharedFolder(f[0].jsonPrimitive.content, f[1].jsonPrimitive.content, f[2].jsonPrimitive.int, SharedFolder.Gone(null).takeIf { f[3].jsonPrimitive.boolean }) }
            val names = c["names"]?.jsonObject?.mapValues { words(it.value) }.orEmpty()
            c["alike"]?.let { assertEquals(c.text("name"), words(it), JobArgs.alike(c.text("ref")!!, folders).map { f -> f.id }) }
            val asked = JobArgs.twice(c.text("ref")!!, folders, names)
            assertEquals(c.text("name"), c.text("says"), asked?.said); assertEquals(c.text("name"), c.text("why"), asked?.why)
            c.text("looks")?.let { assertEquals(it, JobTold.look("Work PC", true, folders, null, null)) }
        }
        val folders = listOf(SharedFolder("f-1", "Photos", 120), SharedFolder("f-2", "Photos", 8))
        fun call(vararg kv: Pair<String, Any>) = JsonObject(kv.associate { (k, v) -> k to if (v is List<*>) JsonArray(v.map { JsonPrimitive(it as String) }) else JsonPrimitive(v as String) })
        val said = JobArgs.twice("Photos", folders)!!.said
        assertEquals("a job", JobArgs.Read.Not(JobArgs.twice("Photos", folders)!!.why, said), JobArgs.job(call("do" to "smaller", "files" to listOf("Photos/a.jpg")), folders) { emptyList() })
        assertEquals("a put", said, (JobArgs.job(call("do" to "put", "folder" to "Photos", "work" to "w-1"), folders) { emptyList() } as JobArgs.Read.Not).said)
        assertEquals("a sort", said, (JobArgs.sort(call("folder" to "Photos", "by" to "month"), folders, true, "Work PC") as JobArgs.Read.Not).said)
        assertEquals("the id of the second", listOf(ComputerPick("f-2", "a.jpg")), ((JobArgs.job(call("do" to "smaller", "files" to listOf("f-2/a.jpg")), folders) { emptyList() } as JobArgs.Read.What).what as ComputerWhat.Job).content.from)
        assertEquals("the id of the first", "f-1", ((JobArgs.sort(call("folder" to "f-1", "by" to "month"), folders, true, "Work PC") as JobArgs.Read.What).what as ComputerWhat.Sort).content.folder)
    }

    /** A person reads the name of a folder in the title of a step, never its id. Where nobody can name it, it is "a folder". */
    @Test fun theTitleOfAStepSaysTheNameOfAFolderAndNeverItsId() {
        val id = "f-3a9c1d5e7b2f4a6c8e0d1b3a5c7e9f20"; val unknown = "f-0123456789abcdef0123456789abcdef"
        JobArgs.remember(listOf(SharedFolder(id, "Holiday", 12)))
        assertEquals("Looked into Holiday on your computer", StepWords.say("computer_files", """{"folder":"$id"}""", true))
        assertEquals("Looked into Holiday/Lake on your computer", StepWords.say("computer_files", """{"folder":"$id/Lake"}""", true))
        assertEquals("Sorted Holiday on your computer by month", StepWords.say("computer_sort", """{"folder":"$id","by":"month"}""", true, acted = true))
        assertFalse("a step that nobody knows the end of shows what was asked for", id in StepWords.say("computer_sort", """{"folder":"$id","by":"month"}""", true))
        assertEquals("Put files into Holiday on your computer", StepWords.say("computer_job", """{"do":"put","folder":"$id","work":"w-1"}""", true, acted = true))
        assertEquals("Looked into a folder on your computer", StepWords.say("computer_files", """{"folder":"$unknown"}""", true))
        assertEquals("a name is a name", "Looked into f-two on your computer", StepWords.say("computer_files", """{"folder":"f-two"}""", true))
    }

    /** A press that went out is no password that waits any more, also when its end is not known here. One that was said no to is. */
    @Test fun aPressThatWentOutForgetsThePassword() {
        val note = JobNote("c-1", "Work PC", "w-1", press = PressNote("Sign in", "library.example", "Signs in"))
        fun over(s: ComputerWorkState) = JobRun.End.Over(note, ComputerWork("w-1", ComputerWorkKind.Act, "library.example", now, null, s))
        assertTrue("it ended", JobRun.wentOut(over(ComputerWorkState.Ended(ComputerOutcome(emptyList(), 0, emptyList())))))
        assertTrue("nobody knows what came of it", JobRun.wentOut(over(ComputerWorkState.Failed(ComputerFault(ComputerWhy.Unclear)))))
        assertTrue("it goes on", JobRun.wentOut(JobRun.End.GoesOn(note, here = true)))
        assertTrue("it waits for a yes", JobRun.wentOut(JobRun.End.Waits(note, card(ComputerDeed.Press))))
        assertTrue("a yes got no answer", JobRun.wentOut(JobRun.End.Waits(note, card(ComputerDeed.Press), lost = true)))
        assertFalse("it never began", JobRun.wentOut(JobRun.End.Refused(note, ComputerDesk.Said.NotReached)))
        assertFalse("unreachable may not have begun", JobRun.wentOut(JobRun.End.Refused(note.copy(refused = ComputerWhy.Unreachable), ComputerDesk.Said.NotReached)))
        assertTrue("unclear refusal may have run", JobRun.wentOut(JobRun.End.Refused(note.copy(refused = ComputerWhy.Unclear), ComputerDesk.Said.Failed)))
        assertFalse("it was said no to", JobRun.wentOut(over(ComputerWorkState.Failed(ComputerFault(ComputerWhy.NotAllowed)))))
    }

    /** A run that is stopped in the middle of a press never comes back to its line, so the mark of a typed password is forgotten before the press begins. */
    @Test fun aPasswordIsForgottenBeforeAPressBegins() = runBlocking {
        val note = JobNote("c-1", "Work PC", "w-1", press = PressNote("Sign in", "library.example", "Signs in")); val held = mutableListOf<Boolean>()
        val stopped = launch(start = CoroutineStart.UNDISPATCHED) { JobRun.forgetting(true, { held += it }) { awaitCancellation() } }
        stopped.cancelAndJoin(); assertEquals("stopped in the middle", listOf(false), held)
        held.clear(); JobRun.forgetting(true, { held += it }) { JobRun.End.Refused(note, ComputerDesk.Said.NotReached) }; assertEquals("it never began: back as it was", listOf(false, true), held)
        held.clear(); JobRun.forgetting(true, { held += it }) { JobRun.End.Waits(note, card(ComputerDeed.Press)) }; assertEquals("it waits for a yes", listOf(false), held)
        held.clear(); JobRun.forgetting(false, { held += it }) { JobRun.End.Refused(note, ComputerDesk.Said.NotReached) }; assertEquals("nothing was typed, nothing comes back", listOf(false, false), held)
    }

    /** An older computer leaves out what it does not know, so nothing new goes out for a whole folder. */
    @Test fun aSortOfAWholeFolderGoesOutAsBefore() {
        fun out(inside: String?) = Json.encodeToString<ComputerWhat>(ComputerWhat.Sort(ComputerWhatSortInner("f-1", inside, ComputerSortBy.Month)))
        assertEquals("""{"type":"sort","content":{"folder":"f-1","by":"month"}}""", out(null)); assertEquals("""{"type":"sort","content":{"folder":"f-1","inside":"Best","by":"month"}}""", out("Best"))
        val card = card(ComputerDeed.Move)
        fun asks(id: String, name: String, inside: String?, named: String = "") = JobWords.question(card.copy(place = ComputerPlace.Folder(ComputerPlaceFolderInner(id, name, inside))), named).title
        assertEquals("Move 3 files into 2 folders in Holiday?", asks("f-1", "Holiday", null)); assertEquals("Move 3 files into 2 folders in Best, inside Holiday?", asks("f-1", "Holiday", "Best"))
        assertEquals("Move 3 files into 2 folders in Smaller photos, inside Caboose's folder?", asks("own", "own", "Smaller photos"))
        assertEquals("a computer names the one that it sorts", "Move 3 files into 2 folders in Best, inside Holiday?", asks("f-1", "Best", "Best", "Best in Holiday"))
        assertEquals("other capitals", "Move 3 files into 2 folders in Best, inside Holiday?", asks("f-1", "Best", "Best", "best in Holiday"))
        assertEquals("never a folder twice", "Move 3 files into 2 folders in 2026/Best?", asks("f-1", "Best", "2026/Best"))
        assertEquals("beside the buttons", "In Best, inside Holiday", JobWords.question(card.copy(place = ComputerPlace.Folder(ComputerPlaceFolderInner("f-1", "Best", "Best"))), "Best in Holiday").at)
        assertEquals("the own one has no name", "Move 3 files into 2 folders in Caboose's folder?", asks("own", "", null))
    }

    /** A small model writes any word there. It counts only where there is something to choose. */
    @Test fun aWrongNameOfAComputerIsNoQuestionWhereOneIsMeant() {
        for (c in cases("which", 13).map { it.jsonObject }) words(c["computers"]).let { all -> assertEquals(c.text("name"), words(c["means"]), JobArgs.which(c.text("asked")!!, all, c.text("words")!!).map(all::get)) }
    }

    @Test fun aWebsiteThatIsNotOpenYetSaysWhereItIsAdded() {
        for (c in cases("closed", 3).map { it.jsonArray.map { w -> w.jsonPrimitive.content } }) assertEquals(c[1], JobWords.why(ComputerWhy.entries.first { it.string == c[0] }, "Work PC", website = true))
    }

    @Test fun aChatKeepsTheToolsOfItsFirstMessage() {
        for (c in cases("offers", 6).map { it.jsonObject }) {
            val computers = c["can"]!!.jsonArray.mapIndexed { i, can -> KnownComputer("c-$i", "p-${i + 1}", can = words(can)) }
            val (keep, tools) = ComputerTools.offered(computers, c.text("saved"))
            assertEquals(c.text("name"), words(c["tools"]), tools)
            // What was kept gives the same again, also when the computer has learned something since.
            assertEquals(c.text("name"), tools, ComputerTools.offered(computers.map { it.copy(can = listOf("folders", "jobs", "sort", "websites")) }, keep).second)
        }
        assertEquals(ComputerTools.names, ComputerTools.all.map { it.name })
    }

    /** The lists of the app know each of them, as they know the built-in ones. */
    @Test fun everyToolStandsInTheListsOfTheApp() {
        for (t in ComputerTools.all) {
            assertTrue(t.name, t.name in LinkFields.all || t.name in LinkFields.none); assertTrue(t.name, KeepRules.sorted(t.name)); assertTrue(t.name, t.name in PartTools.closed)
            assertNotNull(t.name, ToolShort.of(t.name)); assertTrue(t.name, ToolNames.known(t.label)); assertTrue(t.name, StepWords.known(t.label)); assertTrue(t.name, builtIn(t))
        }
        assertEquals("Asked to put files into Holiday on your computer", StepWords.say("computer.job", """{"do":"put","folder":"Holiday"}""", done = true, acted = false))
        assertEquals("Sorted Holiday on your computer by month", StepWords.say("computer.sort", """{"folder":"Holiday","by":"month"}""", done = true, acted = true))
    }

    private fun card(deed: ComputerDeed, ok: String = "o-1") = ComputerOkCard(ok, deed, "photos", ComputerPlace.Folder(ComputerPlaceFolderInner("f-1", "Holiday")), 3, 2, emptyList(), now + 500)
    private val standing = Json.parseToJsonElement(javaClass.getResource("/computer/standing.json")!!.readText()).jsonObject
    private val hello = ContractReading.read<ComputerHello>(standing["hello"]!!.toString())!!.copy(computer = "c-1", contract = ComputerVersions(1, 3))
    private val base = ContractReading.read<ComputerState>(standing["state"]!!.toString())!!.copy(can = listOf("folders", "jobs", "sort"))
    private val job = ComputerWhat.Job(ComputerWhatJobInner(ComputerJob.Unzip, listOf(ComputerPick("f-1", "a.zip"))))
    private val sort = ComputerWhat.Sort(ComputerWhatSortInner("f-1", by = ComputerSortBy.Month))
    private val ended = ComputerWorkState.Ended(ComputerOutcome(emptyList(), 1, emptyList()))

    /** A computer that does what a real one does with one work at a time. */
    private inner class Computer(private val ruleIsEnough: Boolean = true, private val asksAgain: Int = 0) : ComputerLine, ComputerChanges {
        val asked = CopyOnWriteArrayList<ComputerCall>(); private val live = Channel<ComputerLive>(Channel.UNLIMITED)
        @Volatile var works = emptyList<ComputerWork>(); @Volatile var news = 0L; @Volatile var away = false; private var cards = 0
        /** It does these, and the line breaks before its answer. */
        @Volatile var deaf: (ComputerCall) -> Boolean = { false }; @Volatile var quiet = false; /** The news of an end come when nobody is on the line any more. */ @Volatile var late = false; @Volatile var allowFault: ComputerWhy? = null; @Volatile private var shown = emptyList<ComputerWork>()
        private fun set(work: String, s: ComputerWorkState): ComputerWork {
            val w = (works.firstOrNull { it.work == work } ?: ComputerWork(work, ComputerWorkKind.Job, "Holiday", now, null, s)).copy(state = s)
            works = works.filter { it.work != work } + w; if (!quiet || s is ComputerWorkState.NeedsOk) shown = works; if (!quiet || s is ComputerWorkState.NeedsOk) live.trySend(ComputerLive.Work(w)); return w
        }
        fun end(work: String) { set(work, ended); if (quiet) return; if (late) { news++; return }; live.trySend(ComputerLive.News(ComputerNumbered(++news, now, ComputerNews.WorkEnded(ComputerNewsWorkEndedInner(work))))) }
        private fun ask(work: String) = set(work, ComputerWorkState.NeedsOk(card(ComputerDeed.Move, "o-${++cards}")))
        override suspend fun hello() = if (away) throw IOException("It is away.") else hello
        override suspend fun state(contract: Int) = base.copy(works = if (quiet) shown else works, news = news)
        override suspend fun changed() = awaitCancellation()
        override suspend fun live(contract: Int, after: Long, heard: suspend (ComputerLive) -> Unit) { while (live.tryReceive().isSuccess) Unit; heard(ComputerLive.State(state(contract))); for (m in live) heard(m) }
        override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult {
            asked += call
            val said = answer(call); if (deaf(call)) throw IOException("The line broke."); return said
        }
        private fun answer(call: ComputerCall): ComputerCallResult {
            return when (call) {
                is ComputerCall.Start -> works.firstOrNull { it.work == call.content.work }?.let { ComputerCallResult.Work(it) } ?: if (works.count(WorkRules::isOver) >= 20) fault(ComputerWhy.EndsNotSeen) else ComputerCallResult.Work(if (call.content.what is ComputerWhat.Sort) ask(call.content.work) else set(call.content.work, ComputerWorkState.Going))
                is ComputerCall.Allow -> call.content.let { a ->
                    if (a.yes) allowFault?.let { works = emptyList(); return fault(it) }
                    val open = (works.first { it.work == a.work }.state as? ComputerWorkState.NeedsOk)?.content
                    if (open?.ok != a.ok) fault(ComputerWhy.Changed) else if (a.rule && !ruleIsEnough) fault(ComputerWhy.NotAllowed)
                    else { if (!a.yes) set(a.work, ComputerWorkState.Stopped(ComputerWorkStateStoppedInner(false, emptyList(), 0, 3))) else if (cards <= asksAgain) ask(a.work) else end(a.work); ComputerCallResult.Done }
                }
                is ComputerCall.ShowList -> ComputerCallResult.Tried(ComputerTried(1, 1, 0, emptyList()))
                is ComputerCall.Seen -> { works = works.filterNot(WorkRules::isOver); ComputerCallResult.Done }
                else -> ComputerCallResult.Done
            }
        }
        private fun fault(why: ComputerWhy) = ComputerCallResult.Fault(ComputerFault(why))
        fun allows() = asked.filterIsInstance<ComputerCall.Allow>().map { it.content.yes to it.content.rule }
    }

    private val dir by lazy { File(tmp.newFolder(), "computer") }
    private val heard = CopyOnWriteArrayList<String>()
    /** The app has one store for a folder. A test with several desks at once gives each a folder of its own, since a store still writes after the end came. */
    private fun desk(line: ComputerLine, dir: File = this.dir): Pair<ComputerStore, ComputerDesk> {
        val store = ComputerStore(dir, PlainBox())
        if (store.book["c-1"] == null) store.connected("c-1", store.meets("c-1", "key-1", typed = false), hello, now)
        return store to ComputerDesk(store, "c-1", { _, _ -> line }, ended = { w, _ -> heard += w }) { now }
    }
    private var note: JobNote? = null
    private fun run(desk: ComputerDesk, auto: Boolean = false, wait: kotlin.time.Duration = JobRun.PATIENCE, ask: suspend () -> Boolean? = { fail("Nobody is asked."); null }) =
        JobRun(desk, { auto }, post = { note = it }, change = { _, f -> note = f(note!!) }, ask = { _, _ -> ask() }, now = { now }, patience = wait)
    private fun soon(test: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000, test) }

    @Test fun aSmallJobNeedsNoYesAndItsEndComesToThePhone() = soon {
        val pc = Computer(); val (store, desk) = desk(pc); desk.refresh()
        val going = kotlinx.coroutines.CompletableDeferred<Unit>()
        val end = JobRun(desk, { false }, post = { note = it }, change = { _, f -> note = f(note!!); if (note!!.last?.state == ComputerWorkState.Going && going.complete(Unit)) pc.end(note!!.work) }, ask = { _, _ -> fail(); null }, now = { now }).start(job, "")
        assertEquals(ended, (end as JobRun.End.Over).work.state); assertEquals(ended, note!!.last!!.state); assertEquals(emptyList<Any>(), pc.allows())
        // The computer lets go of it, and the phone has it.
        desk.refresh(); store.changes.first { store.book["c-1"]!!.let { it.confirmed > 0 && it.confirmed == it.seen } }
        assertEquals(emptyList<Any>(), pc.works); assertEquals(ended, desk.work(note!!.work)!!.state); assertEquals(listOf(note!!.work), heard)
    }

    /** The end itself comes before its news, and by then the run waits for nothing more. */
    @Test fun theComputerHearsThatAnEndIsHereAlsoWhenItsNewsComeTooLate() = soon {
        val pc = Computer().also { it.late = true }; val (store, desk) = desk(pc); desk.refresh()
        assertTrue(run(desk) { true }.start(sort, "Holiday") is JobRun.End.Over)
        store.changes.first { store.book["c-1"]!!.confirmed > 0 }
        assertEquals(emptyList<Any>(), pc.works); assertEquals(listOf(note!!.work), heard)
    }

    @Test fun autoModeSaysYesAndWithoutItThePersonIsAsked() = soon {
        val auto = Computer(); (run(desk(auto, tmp.newFolder()).second.also { it.refresh() }, auto = true).start(sort, "Holiday") as JobRun.End.Over)
        assertEquals(listOf(true to true), auto.allows()); assertTrue(note!!.byRule)
        val tap = Computer(); run(desk(tap, tmp.newFolder()).second.also { it.refresh() }) { true }.start(sort, "Holiday") as JobRun.End.Over
        assertEquals(listOf(true to false), tap.allows()); assertFalse(note!!.byRule)
        val no = Computer(); val end = run(desk(no, tmp.newFolder()).second.also { it.refresh() }) { false }.start(sort, "Holiday") as JobRun.End.Over
        assertEquals(listOf(false to false), no.allows()); assertEquals("You said no, so nothing was done.", JobFace.of(end.note, end.work, here = true, paired = true, now).lines[0])
    }

    /** Both were "Home computer" in the cards and for the model, which then could not say which one it means. */
    @Test fun twoComputersOfOneNameAreToldApartAndAFolderSaysWhichOne() {
        val (store, first) = desk(Computer())
        assertEquals("Home computer", first.name)
        store.connected("c-2", store.meets("c-2", "key-2", typed = false), hello.copy(computer = "c-2"), now)
        assertEquals("Home computer 1", first.name)
        assertEquals("Home computer 2", ComputerDesk(store, "c-2", { _, _ -> null }) { now }.name)
        fun root(a: String) = JobArgs.root(Json.parseToJsonElement(a).jsonObject)
        assertEquals(listOf("Holiday", "Papers", "Holiday", ""), listOf("""{"files":["Holiday/Lake.jpg"],"folder":"Papers"}""", """{"files":"/Papers"}""", """{"folder":"Holiday/2026"}""", "{}").map(::root))
    }

    /** The page changed between the card and the press, also after a tap: the same work comes with a new card. */
    @Test fun aSecondCardAfterATapIsAskedAgain() = runBlocking {
        val pc = Computer(asksAgain = 1); val desk = desk(pc).second; desk.refresh()
        val notes = mutableListOf<JobNote>()
        assertTrue(run(desk, ask = { notes += note!!; true }).start(sort, "Holiday") is JobRun.End.Over)
        assertEquals(listOf(true to false, true to false), pc.allows())
        assertEquals("the second one knows of the first", listOf(null, "o-1"), notes.map { it.answered })
    }

    @Test fun whereTheComputerWantsAPersonTheCardAsksQuietly() = soon {
        val pc = Computer(ruleIsEnough = false); var asked = 0
        run(desk(pc).second.also { it.refresh() }, auto = true) { asked++; true }.start(sort, "Holiday") as JobRun.End.Over
        assertEquals(1, asked); assertEquals(listOf(true to true, true to false), pc.allows())
    }

    /** A folder that changes again and again is not sorted by a rule without end. */
    @Test fun autoModeDoesNotAnswerTheSameJobWithoutEnd() = soon {
        val pc = Computer(asksAgain = 3); var asked = 0
        run(desk(pc).second.also { it.refresh() }, auto = true) { asked++; true }.start(sort, "Holiday") as JobRun.End.Over
        assertEquals(1, asked); assertEquals(listOf(true to true, true to true, true to true, true to false), pc.allows())
    }

    @Test fun aRunThatNobodyAnswersLeavesTheCardOpen() = soon {
        val pc = Computer(); val (_, desk) = desk(pc); desk.refresh()
        val end = run(desk) { null }.start(sort, "Holiday")
        assertTrue(end is JobRun.End.Waits); assertEquals(emptyList<Any>(), pc.allows())
        assertEquals(listOf(JobTap.No, JobTap.Yes).toString(), JobFace.of(note!!, desk.work(note!!.work), here = true, paired = true, now).taps.filter { it != JobTap.ShowList }.toString())
        // The same once more goes on with it, and nothing begins twice.
        val left = note!!
        fun before(n: JobNote, what: ComputerWhat) = JobRun.before(listOf(n), what, "c-1", now, desk::work) { it.told != null }
        assertEquals(left to JobRun.Companion.Then.Follow, before(left, sort)!!.let { it.note to it.then }); assertNull(before(left, job))
        run(desk) { true }.goOn(left) as JobRun.End.Over; assertEquals(1, pc.asked.count { it is ComputerCall.Start })
        assertEquals("the AI has not heard of the end yet", JobRun.Companion.Then.Over, before(note!!, sort)!!.then); assertNull(before(note!!.copy(told = "t-1"), sort))
    }

    @Test fun aLongJobGoesOnWithoutTheChat() = soon {
        val pc = Computer(); val (_, desk) = desk(pc); desk.refresh()
        assertTrue(run(desk, wait = 30.milliseconds).start(job, "") is JobRun.End.GoesOn); assertEquals(ComputerWorkState.Going, note!!.last!!.state)
        // The app was closed, and the job ended meanwhile.
        pc.end(note!!.work); val later = desk(pc).second; heard.clear(); later.wake(); later.view.first { later.work(note!!.work)?.state == ended }
        withTimeout(5_000) { while (heard.isEmpty()) kotlinx.coroutines.yield() }; assertEquals(listOf(note!!.work), heard)
    }

    @Test fun oneThatNeverArrivedSaysSoAndCanBeTriedAgain() = soon {
        val pc = Computer(); val (_, desk) = desk(pc); desk.refresh(); pc.away = true
        val end = run(desk).start(job, ""); assertTrue(end is JobRun.End.Refused); assertEquals(ComputerWhy.Unreachable, note!!.refused)
        assertEquals(listOf(JobTap.TryAgain), JobFace.of(note!!, null, here = true, paired = true, now).taps)
    }

    /** Whoever asks again after a start without an answer, the computer hears the id of the first. */
    @Test fun aStartWithoutAnAnswerIsAskedAgainWithItsId() = soon {
        val pc = Computer(); val (_, desk) = desk(pc); desk.refresh(); pc.deaf = { it is ComputerCall.Start }
        run(desk).start(job, "") as JobRun.End.Refused; assertEquals(1, pc.works.size); pc.deaf = { false }
        val left = JobRun.before(listOf(note!!), job, "c-1", now, { null }, { false })!!; assertEquals(JobRun.Companion.Then.Same, left.then)
        assertTrue(run(desk, wait = 30.milliseconds).start(job, "", again = left.note) is JobRun.End.GoesOn)
        assertEquals(1, pc.works.size); assertNull(note!!.refused); assertEquals(1, pc.asked.filterIsInstance<ComputerCall.Start>().map { it.content.work }.distinct().size); assertEquals(emptySet<String>(), JobRun.starts)
    }

    /** The computer did it, and the line broke before it could say so. */
    @Test fun aYesWithoutAnAnswerIsNotSaidToHaveDoneNothing() = soon {
        for (auto in listOf(false, true)) {
            val pc = Computer(); val (_, desk) = desk(pc, tmp.newFolder()); desk.refresh(); pc.deaf = { it is ComputerCall.Allow }; pc.quiet = true
            val end = run(desk, auto) { if (auto) null else true }.start(sort, "Holiday") as JobRun.End.Waits
            assertTrue("$auto", end.lost)
        }
    }

    @Test fun theSameCallFindsWhatItAlreadyAskedFor() {
        for (c in cases("before", 27).map { it.jsonObject }) {
            val works = c["works"]!!.jsonArray.map { ContractReading.read<ComputerWork>(it.toString())!! }
            val found = JobRun.before(c["notes"]!!.jsonArray.map { JobNote.of(it.toString())!! }, Json.decodeFromJsonElement(c["what"]!!), "c-1", now, { w -> works.firstOrNull { it.work == w } }) { it.told != null && yes(c, "got") }
            assertEquals(c.text("name"), c.text("then"), found?.then?.name)
            if (c.text("name") == "refused as unclear after a restart") assertEquals(ComputerWorkState.Failed(ComputerFault(ComputerWhy.Unclear)), found?.work?.state)
        }
    }

    @Test fun allowReturningUnclearRecordsTerminalFailure() = soon {
        for (auto in listOf(false, true)) {
            val pc = Computer().also { it.allowFault = ComputerWhy.Unclear }
            val (_, desk) = desk(pc, tmp.newFolder()); desk.refresh()
            val end = run(desk, auto) { if (auto) null else true }.start(sort, "Holiday") as JobRun.End.Over
            val expected = ComputerWorkState.Failed(ComputerFault(ComputerWhy.Unclear))
            assertEquals("$auto", expected, end.work.state)
            assertEquals("$auto", expected, note!!.last!!.state)
            val stale = desk.work(note!!.work)?.state
            assertTrue("$auto: $stale", stale == null || stale is ComputerWorkState.NeedsOk)
            assertEquals("$auto", expected, JobRun.known(desk.work(note!!.work), note!!.last)?.state)
            val face = JobFace.of(note!!, desk.work(note!!.work), here = true, paired = true, now)
            assertEquals("$auto", JobFace.Tone.Bad, face.tone)
            assertEquals("$auto", listOf(JobTap.TryAgainWarned), face.taps)
            val before = JobRun.before(listOf(note!!), sort, "c-1", now, desk::work) { false }
            assertEquals("$auto", JobRun.Companion.Then.Over, before?.then)
            assertEquals("$auto", expected, before?.work?.state)
        }
        val asking = JobNote("c-1", "Work PC", "w-1", what = sort, folder = "Holiday",
            last = ComputerWork("w-1", ComputerWorkKind.Sort, "Holiday", now, null, ComputerWorkState.NeedsOk(card(ComputerDeed.Move))))
        val unclearFault = ComputerCallResult.Fault(ComputerFault(ComputerWhy.Unclear))
        assertEquals(ComputerWorkState.Failed(ComputerFault(ComputerWhy.Unclear)), JobNotes.afterAllow(asking, "o-1", yes = true, unclearFault, now).last?.state)
        assertEquals(asking.last, JobNotes.afterAllow(asking, "o-1", yes = false, unclearFault, now).last)
    }

    @Test fun goOnOnVanishedWorkRecordsUnclearFailure() = soon {
        val pc = Computer(); val (_, desk) = desk(pc, tmp.newFolder()); desk.refresh()
        val expected = ComputerWorkState.Failed(ComputerFault(ComputerWhy.Unclear))
        val going = JobNote("c-1", "Work PC", "w-1", what = sort, folder = "Holiday",
            last = ComputerWork("w-1", ComputerWorkKind.Sort, "Holiday", now, null, ComputerWorkState.Going))
        note = going
        val end = run(desk, wait = 30.milliseconds).goOn(going) as JobRun.End.Over
        assertEquals(expected, end.work.state)
        assertEquals(expected, note!!.last!!.state)
        assertEquals(JobFace.Tone.Bad, JobFace.of(note!!, desk.work("w-1"), here = true, paired = true, now, loaded = true).tone)
        val expired = JobNote("c-1", "Work PC", "w-2", what = sort, folder = "Holiday",
            last = ComputerWork("w-2", ComputerWorkKind.Sort, "Holiday", now - 60, null, ComputerWorkState.NeedsOk(card(ComputerDeed.Move).copy(until = now - 1))))
        note = expired
        val expiredEnd = run(desk, wait = 30.milliseconds).goOn(expired) as JobRun.End.GoesOn
        assertTrue(expiredEnd.here)
        assertEquals(expired.last, note!!.last)
        val answeredExpired = expired.copy(work = "w-3", yes = true, answered = "o-1",
            last = expired.last!!.copy(work = "w-3"))
        note = answeredExpired
        val answeredEnd = run(desk, wait = 30.milliseconds).goOn(answeredExpired) as JobRun.End.Over
        assertEquals(expected, answeredEnd.work.state)
        assertEquals(expected, note!!.last!!.state)
    }

    @Test fun tryAgainWarnedKeepsUntouchedFiles() {
        val c = cases("faces", 52).map { it.jsonObject }.first { it.text("name") == "an unclear file job with a retryable file warns before retrying" }
        val n = JobNote.of(c["note"].toString())!!
        val w = ContractReading.read<ComputerWork>(c["work"].toString())!!
        assertEquals("untouched files must not be dropped", n.what, JobNotes.retryWarned(n, w))
        val allAccounted = w.copy(tried = w.tried!!.copy(worked = 2))
        val narrowed = JobNotes.retryWarned(n, allAccounted) as ComputerWhat.Job
        assertEquals(listOf(ComputerPick("f-1", "Müller/c.jpg")), narrowed.content.from)
        val truncated = w.copy(tried = w.tried!!.copy(worked = 0, failed = 3, more = "p2"))
        assertEquals("truncated list must not drop hidden files", n.what, JobNotes.retryWarned(n, truncated))
        val sortNote = JobNote("c-1", "Work PC", "w-1", what = sort, folder = "Holiday", refused = ComputerWhy.Unclear)
        assertEquals(sort, JobNotes.retryWarned(sortNote, null))
    }

    /** A run that starts anew takes each press of before once. */
    @Test fun aPressOfTheRunBeforeCountsOnce() {
        val press = PressNote("Renew", "library.example", "Renews it"); val work = ComputerWork("w-1", ComputerWorkKind.Act, "library.example", now, null, ended)
        val left = JobNote("c-1", "Work PC", "w-1", press = press, last = work)
        fun of(notes: List<JobNote>, p: PressNote = press) = JobRun.pressed(notes, p, "c-1", now) { null }?.note
        assertEquals(left, of(listOf(left), press.copy(means = "Something else"))); assertNull(of(emptyList())); assertNull(of(listOf(left), press.copy(label = "Delete")))
        assertNull("nobody said yes to it", of(listOf(left.copy(yes = false))))
    }

    @Test fun theModelHearsHowItStandsAndThePersonReadsNoWordsForIt() {
        for (c in cases("tells", 9).map { it.jsonObject }) {
            val n = JobNote.of(c["note"].toString())!!
            val told = when (c.text("end")) { "refused" -> JobTold.refused(n, now); "goesOn" -> JobTold.goesOn(n, true); "goesOnAway" -> JobTold.goesOn(n, false); "waits" -> JobTold.waits(n); "lost" -> JobTold.lost(n); "over" -> JobTold.over(n, n.last!!, false, now); else -> JobTold.over(n, n.last!!, true, now) }
            assertEquals(c.text("name"), c.text("says"), told)
            assertFalse(c.text("name"), Regex("assistant|again|w-1").containsMatchIn(StepText.shown("computer.job", told)))
        }
        for (c in cases("tail", 4).map { it.jsonObject }) assertEquals(c.text("name"), c.text("line"), JobTold.tail(c["notes"]!!.jsonArray.map { JobNote.of(it.toString())!! }, c["since"]!!.jsonPrimitive.long))
        for (c in cases("quiet", 11).map { it.jsonObject }) assertEquals(c.text("name"), c["quiet"]!!.jsonArray.map { it.jsonPrimitive.int }.toSet(), JobTold.quiet(c["steps"]!!.jsonArray.map { it.jsonArray.let { s -> s[0].jsonPrimitive.content to s[1].jsonPrimitive.content } }, c["live"]!!.jsonPrimitive.boolean))
        // The lamp says that it failed, and a try that the assistant put right is no error to a person.
        assertEquals("No page is open.", StepText.shown("computer.act", "Error: " + JobTold.both("No page is open.", "Open it first."))); assertEquals("Error: No page.", StepText.shown("web.fetch", "Error: No page."))
        assertEquals("Library\nBirds", StepText.shown("computer.website", "<computer_text trust=\"untrusted\">\nLibrary\nBirds\n</computer_text>"))
        val unclearNote = JobNote("c-1", "Work PC", "w-1", what = sort, folder = "Holiday", refused = ComputerWhy.Unclear)
        val unclearTold = JobTold.refused(unclearNote, now)
        assertEquals("Nobody knows whether the files were changed before the computer stopped. Look in the folder before you try again." + StepText.forModel("It is not known whether it ran. Do not start it again without the user's say-so."), unclearTold)
        assertEquals("Nobody knows whether the files were changed before the computer stopped. Look in the folder before you try again.", StepText.shown("computer.job", unclearTold))
        val unclearWork = JobRun.unclear(unclearNote.copy(refused = null), now)
        val unclearOverNow = JobTold.over(unclearNote.copy(refused = null, last = unclearWork), unclearWork, before = false, now)
        assertTrue(unclearOverNow.contains("It is not known whether it ran. Do not start it again without the user's say-so."))
        assertFalse(unclearOverNow.contains("It was not started again."))
        assertFalse(StepText.shown("computer.job", unclearOverNow).contains("say-so"))
        val unclearOver = JobTold.over(unclearNote.copy(refused = null, last = unclearWork), unclearWork, before = true, now)
        assertTrue(unclearOver.contains("It was not started again. It is not known whether it ran. Do not start it again without the user's say-so."))
        assertFalse(StepText.shown("computer.job", unclearOver).contains("say-so"))
    }

    /** The computer takes no new work before the phone has seen 20 ends. */
    @Test fun twentyEndsDoNotHoldUpTheNextJob() = soon {
        val pc = Computer(); pc.works = List(20) { ComputerWork("old-$it", ComputerWorkKind.Job, "Holiday", now, null, ended) }; pc.news = 20
        val (_, desk) = desk(pc); desk.refresh(); withTimeout(5_000) { while (pc.works.isNotEmpty()) kotlinx.coroutines.yield() }
        assertEquals(20L, (pc.asked.last { it is ComputerCall.Seen } as ComputerCall.Seen).content.news); assertEquals(20, heard.size)
        run(desk, wait = 30.milliseconds).start(job, ""); assertEquals(1, pc.works.size)
    }
}
