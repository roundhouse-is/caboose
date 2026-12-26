package app.caboose.computer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** What the phone makes of works at the computer: what it reads, what it offers, and what it keeps. The iPhone app reads the same cases. */
class WorksTest {
    @get:Rule val tmp = TemporaryFolder()
    private val doc = Json.parseToJsonElement(javaClass.getResource("/computer/works.json")!!.readText()).jsonObject
    private fun cases(k: String, count: Int) = doc[k]!!.jsonArray.also { assertEquals(k, count, it.size) }
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun words(e: JsonElement?) = e?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
    private fun file(path: String) = ComputerPick("f-1", path)
    private fun tried(asked: Int, files: List<Pair<String, ComputerWhy>>, more: String? = null, failed: Int = files.size) =
        ComputerTried(asked, asked - failed, failed, files.map { ComputerNotDone(file(it.first), it.second) }, more)
    private fun work(state: ComputerWorkState, tried: ComputerTried? = null, id: String = "w-1") = ComputerWork(id, ComputerWorkKind.Job, "Holiday", 90, null, state, tried)

    private fun state(e: JsonElement) = work(ComputerWorkState.Going).let { Json.encodeToJsonElement(it).jsonObject }
        .let { ContractReading.read<ComputerWork>(JsonObject(it + ("state" to e)).toString())!!.state }

    @Test fun aWorkOffersOnlyWhatFitsItsEnd() {
        for (c in cases("works", 18).map { it.jsonObject }) {
            val name = c.text("name")
            val job = ComputerWhatJobInner(Json.decodeFromJsonElement(c["job"]!!), words(c["from"]).map(::file))
            val tried = (c["tried"] as? JsonObject)?.let { t ->
                fun n(k: String) = t[k]!!.jsonPrimitive.int
                ComputerTried(n("asked"), n("worked"), n("failed"), t["files"]!!.jsonArray.map(::words).map { (path, why) -> ComputerNotDone(file(path), ComputerWhy.entries.first { it.string == why }) }, t.text("more"))
            }
            val work = work(state(c["state"]!!), tried)
            assertEquals(name, c["over"]!!.jsonPrimitive.boolean, WorkRules.isOver(work))
            assertEquals(name, words(c["goOn"]), WorkRules.toGoOn(work, job).map { it.path })
            assertEquals(name, words(c["again"]), WorkRules.toTryAgain(work).map { it.path })
            assertEquals(name, words(c["without"]), WorkRules.withoutThoseInTheWay(work, job).map { it.path })
        }
    }

    @Test fun aCardThatComesAgainIsAnsweredTwiceAndThenThePersonIsAsked() {
        for (c in cases("cards", 8).map { it.jsonObject }) {
            val before = c["cards"]!!.jsonArray.map { it.jsonArray }.map { AnsweredCard(it[0].jsonPrimitive.content, it[1].jsonPrimitive.boolean) }
            assertEquals(c.text("name"), c["byItself"]!!.jsonPrimitive.boolean, WorkRules.byItself(before, c.text("ok")!!))
        }
    }

    @Test fun undoIsOfferedForSevenDaysAndNotWhileAFileIsMoved() {
        for (c in cases("undo", 6).map { it.jsonObject }) {
            val did = ComputerDid("d-1", "w-1", ComputerDeed.Move, "photos", "Holiday", 1, true, c["until"]!!.jsonPrimitive.longOrNull)
            val works = c["state"]?.let { listOf(work(state(it), id = c.text("work")!!)) }.orEmpty()
            assertEquals(c.text("name"), c["may"]!!.jsonPrimitive.boolean, WorkRules.mayUndo(did, works, c["now"]!!.jsonPrimitive.long))
        }
    }

    @Test fun goOnAndUndoAfterAnyWork() {
        for (c in cases("next", 10).map { it.jsonObject }) {
            val what = Json.decodeFromJsonElement<ComputerWhat>(c["what"]!!)
            val work = work(state(c["state"]!!), c["tried"]?.let { Json.decodeFromJsonElement<ComputerTried>(it) })
            assertEquals(c.text("name"), c["next"]?.let { Json.decodeFromJsonElement<ComputerWhat>(it) }, WorkRules.next(work, what))
            assertEquals(c.text("name"), c.text("undo"), WorkRules.undo(work))
        }
    }

    @Test fun filesThatWereThereAlreadyAreNotNothing() {
        for (c in cases("puts", 8).map { it.jsonArray })
            assertEquals(c[2].jsonPrimitive.content, ComputerWords.put(ComputerOutcome(emptyList(), c[0].jsonPrimitive.int, emptyList(), alreadyThere = c[1].jsonPrimitive.intOrNull)))
    }

    @Test fun aKeptAnswerIsTakenUpAsLongAsThereIsSomethingNew() = runBlocking {
        for (c in cases("takenUp", 6).map { it.jsonObject }) {
            fun end(word: String) = when (word) { "whole" -> KeptAnswer.End.Whole; "brokeOff" -> KeptAnswer.End.BrokeOff; else -> KeptAnswer.End.Refused(Refusal(ComputerWhy.entries.first { it.string == word })) }
            val tries = c["tries"]!!.jsonArray.map { it.jsonArray }.iterator(); val asked = mutableListOf<Long>()
            val came = KeptAnswer.takeUp(c["here"]!!.jsonPrimitive.long) { from -> asked += from; tries.next().let { KeptAnswer.Piece(it[0].jsonPrimitive.long, end(it[1].jsonPrimitive.content)) } }
            assertEquals(c.text("name"), c["asked"]!!.jsonArray.map { it.jsonPrimitive.long }, asked)
            assertEquals(c.text("name"), end(c.text("end")!!), came)
        }
    }

    private fun card(ok: String) = ComputerOkCard(ok, ComputerDeed.Move, "photos", ComputerPlace.Folder(ComputerPlaceFolderInner("f-1", "Holiday")), 3, null, emptyList(), 0)

    /** From the timetable as from a chat: auto mode counts as it is when the job starts. What it may not say yes to waits for the person. */
    @Test fun autoModeStartsAJobWithoutATap() = runBlocking {
        for (c in cases("byRule", 9).map { it.jsonObject }) {
            val name = c.text("name"); val sent = mutableListOf<ComputerAllow>(); var auto = c["auto"]!!.jsonPrimitive.boolean
            val said = c.text("why")?.let { w -> ComputerCallResult.Fault(ComputerFault(ComputerWhy.entries.first { it.string == w })) } ?: ComputerCallResult.Done
            val card = card("o-1").copy(thing = c.text("thing") ?: "Renew all", deed = ComputerDeed.entries.first { it.string == c.text("deed") }, items = c["items"]!!.jsonArray.map { it.jsonArray }.map { ComputerOkItem(it[0].jsonPrimitive.content, it[1].jsonPrimitive.contentOrNull) })
            val answers = CardAnswers(ComputerKeep(java.io.File(tmp.newFolder(), "computer")).of("c-1"), { 100 }) { sent += (it as ComputerCall.Allow).content; said }
            val yes = JobYes({ auto }, answers); auto = !auto
            assertEquals(name, c["person"]!!.jsonPrimitive.boolean, yes.to("w-1", card) == null)
            assertEquals(name, if (c["sent"]!!.jsonPrimitive.boolean) listOf(ComputerAllow("w-1", "o-1", yes = true, rule = true)) else emptyList(), sent)
            // A tap still counts after that.
            assertEquals(name, said, answers.answer("w-1", card, null, yes = true, byItself = false)); assertFalse(name, sent.last().rule)
        }
    }

    @Test fun theRealTerminalKeepsItsTap() {
        fun yes(auto: Boolean) = JobYes({ auto }, CardAnswers(ComputerKeep(java.io.File(tmp.newFolder(), "computer")).of("c-1"), { 100 }) { fail(); null })
        for (auto in listOf(true, false)) { assertNull(yes(auto).command(ComputerRunsOn.ThisComputer, tapped = false)); assertEquals(ComputerSaidYes.Person, yes(auto).command(ComputerRunsOn.ThisComputer, tapped = true)) }
        assertEquals(ComputerSaidYes.Rule, yes(true).command(ComputerRunsOn.SmallComputer, tapped = false)); assertNull(yes(false).command(ComputerRunsOn.SmallComputer, tapped = false))
    }

    /** Files are added while the person reads, so the second page belongs to another card. */
    @Test fun aYesGoesOutOnlyForTheListThatWasRead() = runBlocking {
        val asked = mutableListOf<String?>(); var now = "o-1"
        fun move(n: Int) = ComputerMove("$n.jpg", "June/$n.jpg")
        val lists = CardLists { _, after ->
            asked += after
            when (after) {
                null -> ComputerCallResult.Moves(ComputerMoves(listOf(move(1), move(2)), 3, "$now:2", now))
                "$now:2" -> ComputerCallResult.Moves(ComputerMoves(listOf(move(3)), 3, null, now))
                else -> ComputerCallResult.Fault(ComputerFault(ComputerWhy.Changed))
            }
        }
        val whole = lists.next("w-1", card("o-1"), lists.next("w-1", card("o-1")))!!
        assertEquals(CardList("o-1", (1..3).map(::move), 3, null), whole)
        assertEquals(whole, lists.next("w-1", card("o-1"), whole)); assertEquals(listOf(null, "o-1:2"), asked)
        val part = lists.next("w-1", card("o-1")); now = "o-2"; asked.clear()
        assertEquals(CardList("o-2", listOf(move(1), move(2)), 3, "o-2:2"), lists.next("w-1", card("o-1"), part)); assertEquals(listOf("o-1:2", null), asked)
        // A page of another card is never put behind the ones of before.
        val mixed = CardLists { _, after -> ComputerCallResult.Moves(ComputerMoves(listOf(move(4)), 1, null, if (after == null) "o-3" else "o-2")) }
        assertEquals(CardList("o-3", listOf(move(4)), 1, null), mixed.next("w-1", card("o-1"), part))
        // The newest card is not the one whose files were read.
        val sent = mutableListOf<String>()
        val cards = CardAnswers(ComputerKeep(store).of("c-1"), { 100 }) { sent += (it as ComputerCall.Allow).content.ok; ComputerCallResult.Done }
        cards.answer("w-1", card("o-2"), part, yes = true, byItself = false); cards.answer("w-1", card("o-2"), null, yes = true, byItself = false)
        assertEquals(listOf("o-1", "o-2"), sent)
        // An older computer does not say whose list it is, and after the end there is none.
        assertEquals("o-7", CardLists { _, _ -> ComputerCallResult.Moves(ComputerMoves(listOf(move(1)), 1)) }.next("w-1", card("o-7"))!!.ok)
        for (none in listOf(null, ComputerCallResult.Tried(tried(1, emptyList())), ComputerCallResult.Fault(ComputerFault(ComputerWhy.Changed)))) assertNull(CardLists { _, _ -> none }.next("w-1", card("o-7")))
    }

    @Test fun aWordThatIsNotKnownBreaksNothing() {
        fun answered(why: String) = """{"id":"k-1","result":{"type":"tried","content":{"asked":2,"worked":0,"failed":2,"files":[{"file":{"folder":"f-1","path":"why"},"why":"locked"},{"file":{"folder":"f-1","path":"b"},"why":"$why"}],"more":null}}}"""
        for ((why, says) in cases("reasons", 14).map(::words)) {
            val files = (ContractReading.read<ComputerAnswered>(answered(why))!!.result as ComputerCallResult.Tried).content.files
            assertEquals(listOf("why", "b"), files.map { it.file.path })
            assertEquals(ComputerWhy.Locked, files[0].why)
            assertEquals(why, says, ComputerWords.notDone(files[1].why))
        }
        // The end of a service has other reasons. One that is not known is an end all the same.
        for (c in cases("ended", 3).map { it.jsonArray }) {
            val news = ContractReading.read<ComputerNews>("""{"type":"serviceEnded","content":{"service":"s-1","name":"Chat","why":"${c[0].jsonPrimitive.content}"}}""")
            assertEquals("$c", c[1].jsonPrimitive.content, (news as? ComputerNews.ServiceEnded)?.content?.why?.string)
        }
        assertNull(ContractReading.read<ComputerLive>("""{"type":"later"}"""))
        assertNull(ContractReading.read<ComputerLive>("""{"type":"""))
        doc["leftBehind"]!!.jsonObject.let { assertEquals(words(it["known"]), LeftBehind.read(words(it["words"])).map { w -> w.word }); assertEquals(it.text("aPhoto"), ComputerWords.BEFORE_A_PHOTO) }
        assertEquals(emptySet<LeftBehind>(), LeftBehind.read(null))
        doc["can"]!!.jsonObject.let { assertEquals(words(it["known"]), ComputerCan.read(words(it["words"])).map { w -> w.word }) }
    }

    // What the phone keeps

    private val names = (1..450).map { "IMG_%04d.jpg".format(it) }
    private val asked = mutableListOf<String?>()
    /** 450 files that did not work, 200 a page, as the computer gives them. */
    private fun page(after: String?): ComputerTried {
        val from = after?.toInt() ?: 0; val to = minOf(from + 200, names.size)
        return tried(500, names.subList(from, to).map { it to ComputerWhy.Locked }, "$to".takeIf { to < names.size }, failed = 450)
    }
    private val answers: suspend (String, String?) -> ComputerCallResult = { _, after -> asked += after; ComputerCallResult.Tried(page(after)) }
    private fun fault(why: ComputerWhy): suspend (String, String?) -> ComputerCallResult = { _, _ -> ComputerCallResult.Fault(ComputerFault(why)) }
    private val failed = ComputerWorkState.Failed(ComputerFault(ComputerWhy.Locked))
    private val store get() = File(tmp.root, "computer/works.json")
    private val now = 1_798_000_000L
    private fun ends(keep: ComputerKeep, state: suspend () -> List<ComputerWork>? = { emptyList() }, list: suspend (String, String?) -> ComputerCallResult?) = WorkEnds(keep.of("c-1"), { now }, state, list)
    /** What the phone would know after the app was closed and opened again. */
    private fun onDisk(work: String = "w-1") = ComputerKeep(store)["c-1", work]

    /** The app that ends takes everything with it but its files, and the computer keeps the list until it hears `seen`. */
    @Test fun anAppThatEndsBetweenTwoPagesGoesOnWithTheNextAndSaysSeenOnlyThen() = runBlocking {
        val hello = ComputerHello(ComputerVersions(1, 3), "0.1.0", "c-1", null, "en", ComputerStanding.In, emptyList())
        val ended = ComputerLive.News(ComputerNumbered(5, 100, ComputerNews.WorkEnded(ComputerNewsWorkEndedInner("w-1"))))
        val shown = work(failed, page(null))
        fun opened() = ComputerBook().meets("c-1", "p-1", typed = false).connected("c-1", "p-1", hello, 100).hears("c-1", ended, 100).book.shown("c-1", 5)

        var book = opened()
        assertEquals(4, book["c-1"]!!.seen)
        val dies = ends(ComputerKeep(store)) { work, after -> if (after == "400") throw CancellationException("the app ends") else answers(work, after) }
        assertThrows(CancellationException::class.java) { runBlocking { dies.fetch("w-1", shown) } }
        assertEquals(400, onDisk()!!.tried!!.files.size)
        assertFalse(onDisk()!!.whole)
        assertEquals(4, book["c-1"]!!.seen)

        // The next start knows only the file. The news comes again, because it was not seen.
        asked.clear(); book = opened()
        assertEquals(4, book["c-1"]!!.seen)
        val sent = mutableListOf<Pair<Long, Int>>()
        if (ends(ComputerKeep(store), list = answers).fetch("w-1", shown) == EndOf.Here) book = book.stored("c-1", "w-1")
        sent += book["c-1"]!!.seen to onDisk()!!.tried!!.files.size
        assertEquals(listOf<String?>("400"), asked)
        assertEquals(listOf(5L to 450), sent)
        assertEquals(names, onDisk()!!.end!!.tried!!.files.map { it.file.path })
        assertEquals(failed, onDisk()!!.end!!.state)
        // What is whole is not asked for again.
        assertEquals(EndOf.Here, ends(ComputerKeep(store), list = fault(ComputerWhy.Failed)).fetch("w-1", null))
    }

    @Test fun anEndIsWholeOnlyWhenTheComputerHasNoMoreOfIt() = runBlocking {
        val keep = ComputerKeep(store)
        // No answer, or one that may be another tomorrow.
        assertThrows(IOException::class.java) { runBlocking { ends(keep) { _, _ -> throw IOException() }.fetch("w-1", work(failed, page(null))) } }
        assertEquals(EndOf.NotYet, ends(keep, list = fault(ComputerWhy.Paused)).fetch("w-1", null))
        assertEquals(EndOf.NotYet, ends(keep) { _, _ -> null }.fetch("w-1", null))
        assertFalse(onDisk()!!.whole)
        // The rest is gone there: what is here stays, and its number says that some are missing.
        assertEquals(EndOf.Here, ends(keep, list = fault(ComputerWhy.NotFound)).fetch("w-1", null))
        onDisk()!!.tried!!.let { assertEquals(200, it.files.size); assertEquals(450, it.failed); assertNotNull(it.more) }
        assertEquals(250, onDisk()!!.unnamed)
        // The state does not show it any more, but the list is there.
        assertEquals(EndOf.Here, ends(keep, list = answers).fetch("w-2", null))
        assertEquals(names.size, onDisk("w-2")!!.tried!!.files.size)
        // A state with many works leaves the files out, and says where they are.
        assertEquals(EndOf.Here, ends(keep, list = answers).fetch("w-7", work(failed, tried(500, emptyList(), "0", failed = 450), "w-7")))
        assertEquals(names, onDisk("w-7")!!.tried!!.files.map { it.file.path })
        // Nothing failed, and an older computer has no list at all.
        val done = ComputerWorkState.Ended(ComputerOutcome(emptyList(), 3, emptyList()))
        for ((id, tried) in listOf("w-3" to tried(3, emptyList()), "w-4" to null)) {
            assertEquals(EndOf.Here, ends(keep, list = fault(ComputerWhy.Failed)).fetch(id, work(done, tried, id)))
            assertEquals(done, onDisk(id)!!.end!!.state)
        }
        // The last file is being finished: nothing is kept yet.
        val ending = ComputerWorkState.Stopped(ComputerWorkStateStoppedInner(false, emptyList(), 1, 2, ending = true))
        assertEquals(EndOf.NotYet, ends(keep, list = answers).fetch("w-6", work(ending, tried(3, emptyList()), "w-6")))
        assertNull(onDisk("w-6"))
    }

    @Test fun anEndThatTheComputerDoesNotHaveIsNotKnownInsteadOfWhole() = runBlocking {
        val keep = ComputerKeep(store)
        val done = ComputerWorkState.Ended(ComputerOutcome(emptyList(), 3, emptyList()))
        // The last state did not show the work, and there is no list. The state is taken again and has it.
        assertEquals(EndOf.Here, ends(keep, { listOf(work(done, id = "w-1")) }, fault(ComputerWhy.NotFound)).fetch("w-1", null))
        assertEquals(done, onDisk()!!.end!!.state)
        assertEquals(EndOf.NotYet, ends(keep, { listOf(work(ComputerWorkState.Going, id = "w-2")) }, answers).fetch("w-2", null))
        assertEquals(EndOf.NotYet, ends(keep, { null }, answers).fetch("w-2", null))
        assertNull(onDisk("w-2"))
        for (why in listOf(ComputerWhy.NotFound, ComputerWhy.Expired, ComputerWhy.CallNotKnown)) {
            assertEquals(EndOf.NotKnown, ends(keep, list = fault(why)).fetch("w-3", null))
            assertNull(onDisk("w-3"))
        }
    }

    @Test fun pagesComeToAnEndWhateverTheComputerSays() = runBlocking {
        val keep = ComputerKeep(store)
        var asked = 0
        fun list(page: (Int) -> ComputerTried) = ends(keep) { _, _ -> if (++asked > 20) error("without end"); ComputerCallResult.Tried(page(asked)) }
        fun one(n: Int, more: String?, failed: Int = 1000) = tried(1000, listOf("$n.jpg" to ComputerWhy.Locked), more, failed)
        // The next page is always the same one, or two lead to each other: then the files of the page seen before are here once.
        assertEquals(EndOf.Here, list { one(1, "a") }.fetch("w-1", null)); assertEquals(2, asked)
        assertEquals(1, onDisk("w-1")!!.tried!!.files.size)
        asked = 0
        assertEquals(EndOf.Here, list { one(it % 2, if (it % 2 == 1) "a" else "b") }.fetch("w-2", null)); assertEquals(3, asked)
        assertEquals(2, onDisk("w-2")!!.tried!!.files.size)
        // A page with nothing in it.
        asked = 0
        assertEquals(EndOf.Here, list { tried(1000, emptyList(), "$it", 1000) }.fetch("w-3", null)); assertEquals(1, asked)
        // As many as failed are here.
        asked = 0
        assertEquals(EndOf.Here, list { one(it, "$it", failed = 3) }.fetch("w-4", null)); assertEquals(3, asked)
        assertNull(onDisk("w-4")!!.tried!!.more)
        // More than one go takes: the next look goes on from there.
        asked = 0
        val slow = ends(keep) { _, _ -> asked++; ComputerCallResult.Tried(one(asked, "$asked", failed = 300)) }
        assertEquals(EndOf.NotYet, slow.fetch("w-7", null)); assertEquals(200, asked)
        assertEquals(EndOf.Here, slow.fetch("w-7", null)); assertEquals(300, onDisk("w-7")!!.tried!!.files.size)
        // A sort takes a whole folder. Always something new ends far above that, and says how many are not named.
        asked = 0
        val many = ends(keep) { _, _ -> asked++; ComputerCallResult.Tried(tried(900, List(200) { "$asked-$it.jpg" to ComputerWhy.Locked }, "$asked".takeIf { asked < 4 }, failed = 800)) }
        assertEquals(EndOf.Here, many.fetch("w-8", null)); assertEquals(800 to 0, onDisk("w-8")!!.let { it.tried!!.files.size to it.unnamed })
        asked = 0
        val without = ends(keep) { _, _ -> asked++; ComputerCallResult.Tried(tried(Int.MAX_VALUE, List(200) { "$asked-$it.jpg" to ComputerWhy.Locked }, "$asked", 10_300)) }
        assertEquals(EndOf.Here, without.fetch("w-6", null)); assertEquals(50, asked)
        assertEquals(10_000 to 300, onDisk("w-6")!!.let { it.tried!!.files.size to it.unnamed })
        asked = 0
        assertEquals(EndOf.Here, list { one(it, "$it") }.fetch("w-5", work(failed, one(0, "0", failed = 1), "w-5"))); assertEquals(0, asked)
    }

    /** Such as after an update of the computer. Without it the end would hold back `seen` for days. */
    @Test fun aMarkOfAnotherListBeginsAnewOnce() = runBlocking {
        val keep = ComputerKeep(store)
        keep.change("c-1", "w-1", now) { it.copy(shown = work(failed), tried = page(null).copy(more = "old")) }
        val list: suspend (String, String?) -> ComputerCallResult = { work, after -> if (after == "old") { asked += after; ComputerCallResult.Fault(ComputerFault(ComputerWhy.Changed)) } else answers(work, after) }
        assertEquals(EndOf.Here, ends(keep, list = list).fetch("w-1", null))
        assertEquals(listOf("old", null, "200", "400"), asked); assertEquals(names, onDisk()!!.tried!!.files.map { it.file.path })
        // One that says so again and again is asked another time.
        var count = 0
        val never = ends(keep) { _, after -> count++; if (after == null) ComputerCallResult.Tried(page(null)) else ComputerCallResult.Fault(ComputerFault(ComputerWhy.Changed)) }
        assertEquals(EndOf.NotYet, never.fetch("w-2", work(failed, page(null)))); assertEquals(3, count)
    }

    /** The pages of before are no list without failed files, whatever comes between them and the new ones. */
    @Test fun oldPagesStayUntilANewOneIsHere() = runBlocking {
        for ((n, c) in cases("anew", 6).map { it.jsonObject }.withIndex()) {
            val id = "w-$n"; val name = c.text("name"); val marks = mutableListOf<String?>()
            fun page(files: List<String>, more: String?) = tried(3, files.map { it to ComputerWhy.Locked }, more, 3)
            ComputerKeep(store).change("c-1", id, now) { it.copy(shown = work(failed, id = id), tried = page(listOf("a", "b"), "old")) }
            var came: EndOf? = null
            for (look in c["looks"]!!.jsonArray) {
                val answers = look.jsonArray.iterator()
                came = ends(ComputerKeep(store)) { _, after ->
                    marks += after
                    when (val a = answers.next()) {
                        is JsonObject -> ComputerCallResult.Tried(page(a["files"]!!.jsonArray.map { it.jsonPrimitive.content }, a.text("more")))
                        else -> ComputerCallResult.Fault(ComputerFault(ComputerWhy.entries.first { it.string == a.jsonPrimitive.content }))
                    }
                }.fetch(id, null)
            }
            val kept = onDisk(id)!!
            assertEquals(name, c["asked"]!!.jsonArray.map { it.jsonPrimitive.contentOrNull }, marks)
            assertEquals(name, c["files"]!!.jsonArray.map { it.jsonPrimitive.content }, kept.tried?.files?.map { it.file.path })
            assertEquals(name, listOf(c["whole"]!!.jsonPrimitive.boolean, c["restIsGone"]!!.jsonPrimitive.boolean), listOf(kept.whole, kept.restIsGone))
            assertEquals(name, if (kept.whole) EndOf.Here else EndOf.NotYet, came)
            assertEquals(name, 3 - kept.tried!!.files.size, kept.unnamed)
        }
    }

    /** With contract 3 a list that is not there means that the work is gone, and an empty one that every file worked. */
    @Test fun anEmptyListIsAWholeEnd() = runBlocking {
        assertEquals(EndOf.Here, ends(ComputerKeep(store)) { _, _ -> ComputerCallResult.Tried(tried(5, emptyList())) }.fetch("w-1", null))
        onDisk()!!.let { assertEquals(tried(5, emptyList()), it.tried); assertEquals(0, it.unnamed) }
        assertEquals(EndOf.NotKnown, ends(ComputerKeep(store), list = fault(ComputerWhy.NotFound)).fetch("w-2", null))
    }

    @Test fun aPageThatCameTwiceIsKeptOnce() = runBlocking {
        val keep = ComputerKeep(store)
        // The same work is fetched a second time in the middle of the first, which brings one page and then breaks off.
        val other = ends(keep) { work, after -> if (after == "400") throw IOException() else answers(work, after) }
        var again = true
        val ends = ends(keep) { work, after ->
            if (again) { again = false; assertThrows(IOException::class.java) { runBlocking { other.fetch("w-1", null) } } }
            answers(work, after)
        }
        assertEquals(EndOf.Here, ends.fetch("w-1", work(failed, page(null))))
        assertEquals(names, onDisk()!!.tried!!.files.map { it.file.path })
        assertEquals(listOf<String?>("200", "200", "400"), asked)
    }

    @Test fun whatIsKeptLastsAWeekAndGoesWithItsComputer() {
        val keep = ComputerKeep(store)
        val whole: (KeptWork) -> KeptWork = { it.copy(whole = true) }
        keep.change("c-1", "w-1", now) { it.copy(whole = true, cards = it.cards + AnsweredCard("o-1", true)) }
        assertEquals(listOf(AnsweredCard("o-1", true)), onDisk()!!.cards)
        keep.change("c-2", "w-1", now + 604_799, whole)
        assertNotNull(onDisk())
        keep.change("c-2", "w-2", now + 604_800, whole)
        assertNotNull(onDisk())
        // The start of the app looks too, when no other work is written.
        keep.tidy(now + 604_800 + 86_400)
        assertNotNull(onDisk())
        ComputerKeep(store).tidy(now + 604_800 + 2 * 86_400)
        assertNull(onDisk()); assertNotNull(ComputerKeep(store)["c-2", "w-2"])
        keep.change("c-1", "w-1", now + 604_800, whole)
        keep.without("c-2")
        assertNotNull(onDisk()); assertNull(ComputerKeep(store)["c-2", "w-2"])
        // A damaged file counts as empty, and one that cannot be read is an error and is not written over.
        store.writeText("[{"); assertNull(onDisk())
        store.delete(); store.mkdirs()
        assertThrows(IOException::class.java) { onDisk() }
        assertThrows(IOException::class.java) { ComputerKeep(store).change("c-1", "w-1", now, whole) }
    }

    @Test fun aClockFarAheadTakesNothingAwayThatIsStillOpen() {
        val keep = ComputerKeep(store)
        keep.change("c-1", "w-1", now) { it.copy(shown = work(failed), tried = page(null)) }
        keep.change("c-1", "w-2", now) { it.copy(cards = listOf(AnsweredCard("o-1", true))) }
        keep.change("c-1", "w-3", now) { it.copy(whole = true) }
        keep.change("c-1", "w-4", now + 1_000_000_000) { it.copy(whole = true) }
        assertEquals(200, onDisk("w-1")!!.tried!!.files.size)
        assertEquals(1, onDisk("w-2")!!.cards.size)
        assertNotNull(onDisk("w-3"))
        // Right again, and ahead once more: still one look each.
        keep.change("c-1", "w-5", now) { it.copy(whole = true) }
        keep.change("c-1", "w-6", now + 1_000_000_000) { it.copy(whole = true) }
        assertNotNull(onDisk("w-3"))
        // What was written while the clock was ahead counts from when it is right.
        keep.change("c-1", "w-7", now + 100) { it.copy(whole = true) }
        assertEquals(listOf(Since(now, now + 1_000_000_000), Since(now + 100, now + 1_000_000_000)), listOf(onDisk("w-4")!!.noted, onDisk("w-6")!!.noted))
    }

    /** An app that ends after the yes went out must still know the card. */
    @Test fun anAnsweredCardIsOnTheDiskBeforeTheComputerHearsIt() = runBlocking {
        val sent = mutableListOf<Pair<ComputerAllow, List<String>>>()
        fun cards() = CardAnswers(ComputerKeep(store).of("c-1"), { now }) { sent += (it as ComputerCall.Allow).content to onDisk()!!.cards.map { c -> c.ok }; throw IOException() }
        for (ok in listOf("o-1", "o-2", "o-2", "o-3")) assertThrows(IOException::class.java) { runBlocking { cards().answer("w-1", card(ok), null, yes = true, byItself = true) } }
        assertEquals(listOf(listOf("o-1"), listOf("o-1", "o-2"), listOf("o-1", "o-2"), listOf("o-1", "o-2", "o-3")), sent.map { it.second })
        // Auto mode has said yes to it twice again, so the person is asked. Their own yes always goes out.
        assertNull(cards().answer("w-1", card("o-4"), null, yes = true, byItself = true))
        assertEquals(4, sent.size); assertEquals(3, onDisk()!!.cards.size)
        assertThrows(IOException::class.java) { runBlocking { cards().answer("w-1", card("o-4"), null, yes = true, byItself = false) } }
        assertEquals(ComputerAllow("w-1", "o-4", yes = true, rule = false), sent.last().first)
        assertEquals(AnsweredCard("o-4", false), onDisk()!!.cards.last())
    }
}
