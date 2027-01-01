package app.caboose.computer

import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Settings
import app.caboose.data.serverCopies
import app.caboose.data.withoutComputers
import app.caboose.mail.PlainBox
import app.caboose.net.Broke
import app.caboose.net.ChatEvent
import app.caboose.net.Checked
import app.caboose.net.CutOff
import app.caboose.net.Rh
import app.caboose.net.RhException
import app.caboose.net.RhModel
import app.caboose.net.Unreachable
import app.caboose.agent.AnswerTag
import app.caboose.agent.Catalog
import app.caboose.agent.ImageAsk
import app.caboose.agent.ImageMaker
import app.caboose.agent.Jobs
import app.caboose.agent.RunCheck
import app.caboose.agent.SavedList
import app.caboose.agent.Source
import app.caboose.agent.TextCalls
import app.caboose.agent.Wish
import app.caboose.agent.Wishes
import app.caboose.net.Decide
import app.caboose.ui.AskAnother
import app.caboose.ui.Link
import app.caboose.ui.LinkNote
import app.caboose.ui.Report
import app.caboose.share.ChatText
import app.caboose.ui.ServerLogic
import app.caboose.ui.answerModelName
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.time.Duration.Companion.milliseconds

/** A chat with a computer of the person: one id for each question, and nobody answers it twice, wherever the line breaks. */
class ComputerChatTest {
    @get:Rule val tmp = TemporaryFolder()
    private val base = Json.parseToJsonElement(javaClass.getResource("/computer/standing.json")!!.readText()).jsonObject
    private val hello = ContractReading.read<ComputerHello>(base["hello"]!!.toString())!!.copy(computer = "c-1", contract = ComputerVersions(1, 3))
    private val state = ContractReading.read<ComputerState>(base["state"]!!.toString())!!.copy(can = listOf("chat", "services"))
    private val answer = listOf("""{"model":"home","choices":[{"delta":{"content":"Grüße "}}]}""", """{"choices":[{"delta":{"content":"von zu Hause"},"finish_reason":"stop"}]}""", "[DONE]").joinToString("") { "data: $it\n\n" }.toByteArray()

    /**
     * It keeps answers as the contract says, and counts who was answered. [cuts] are the places where the line breaks, one for each try: -1 is
     * before the question arrives, 0 after that and before the first byte.
     */
    private inner class Keeping(cuts: List<Int> = emptyList(), var refuses: ((AskFor) -> IOException?) = { null }, private val answer: ByteArray = this.answer, named: String? = hello.name) : ComputerLine, ComputerChanges {
        private val cuts = ArrayDeque(cuts)
        val answered = mutableListOf<String>(); val bodies = mutableListOf<String>(); val uses = mutableListOf<AskFor>(); val let = CompletableDeferred<String>(); var stays = false; var deaf = false; val begun = CompletableDeferred<Unit>()
        var now = state.copy(computer = state.computer.copy(name = named))
        var helloNow: ComputerHello = hello.copy(name = named)
        var onDone: (suspend () -> Unit)? = null
        /** What it says of an answer that it did not keep. */ var kept: ComputerWhy? = null
        override suspend fun changed() = Unit
        /** What the computer says of itself while the line is open. */ var news = emptyList<ComputerLive>(); val told = CompletableDeferred<Unit>()
        override suspend fun live(contract: Int, after: Long, heard: suspend (ComputerLive) -> Unit) { news.forEach { heard(it) }; if (news.isNotEmpty()) told.complete(Unit) }
        override suspend fun hello() = helloNow
        override suspend fun state(contract: Int) = now
        override suspend fun call(contract: Int, call: ComputerCall, id: String) = ComputerCallResult.Done
        override suspend fun lets(contract: Int, question: ComputerId) { let.complete(question) }
        override suspend fun question(contract: Int, id: ComputerId, body: String?, from: Long, use: AskFor, take: suspend (ByteArray) -> Unit): Boolean? {
            val cut = if (deaf) -1 else cuts.removeFirstOrNull()
            if (body != null) {
                bodies += body; uses += use
                if (cut == -1) throw IOException("The line broke.")
                refuses(use)?.let { throw it }
                if (id in answered) throw ComputerRefused(Refusal(ComputerWhy.AlreadyAsked))
                answered += id
            } else if (cut == -1) throw IOException("The line broke.") else if (kept != null) throw ComputerRefused(Refusal(kept!!)) else if (id !in answered) throw ComputerRefused(Refusal(ComputerWhy.NotFound))
            begun.complete(Unit); if (stays) awaitCancellation()
            val rest = answer.drop(from.toInt()).toByteArray()
            // In small pieces, as a line brings them, also in the middle of a letter.
            for (piece in rest.take(cut ?: rest.size).chunked(7)) take(piece.toByteArray())
            if (cut != null) throw IOException("The line broke.")
            onDone?.invoke()
            return true
        }
    }
    private val sv = ModelServer("computer-c-1", ComputerAsServer.url("c-1"), "Studio")
    private fun rh(line: ComputerLine, named: String? = hello.name): Rh {
        val store = ComputerStore(File(tmp.newFolder(), "computer"), PlainBox())
        store.connected("c-1", store.meets("c-1", "key-1", typed = false), hello.copy(name = named), 1_798_051_320L)
        val desk = ComputerDesk(store, "c-1", { _, _ -> line }, kept = 200.milliseconds) { 1_798_051_320L }
        ComputerAsServer.desk = { desk }
        return Rh(sv)
    }
    @After fun after() { ComputerAsServer.desk = { null } }
    private val messages = buildJsonArray { addJsonObject { put("role", "user"); put("content", "Hallo") } }
    private suspend fun Rh.said(intent: String = "interactive") = StringBuilder().also { s -> chat("answers", messages, null, "chat-1", intent) { if (it is ChatEvent.Delta) s.append(it.text) } }.toString()
    private fun soon(test: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(60_000, test) }

    @Test fun aCutAtAnyByteAsksNobodyTwice() = soon {
        for (cut in -1..answer.size) for (then in listOf(null, -1, 0)) {
            val line = Keeping(listOfNotNull(cut, then)); val name = "cut at $cut, then $then"
            assertEquals(name, "Grüße von zu Hause", rh(line).said()); assertEquals(name, 1, line.answered.size); assertEquals(name, line.answered[0], line.let.await())
        }
    }

    @Test fun everyQuestionHasAnIdOfItsOwn() = soon {
        val line = Keeping(); val rh = rh(line); rh.said(); rh.said("batch"); rh.said("background"); rh.said(Rh.WARM)
        assertEquals(4, line.answered.toSet().size); assertEquals(listOf(AskFor.Question, AskFor.Task, AskFor.Small, AskFor.Warm), line.uses)
    }

    /** The line is lost for good: nobody knows whether it was answered, so only the person asks again. */
    @Test fun whatMayHaveArrivedIsNeverSentAgainByItself() = soon {
        val line = Keeping().apply { deaf = true }
        val e = runCatching { rh(line).said() }.exceptionOrNull(); assertTrue("$e", e is CutOff && e.again); assertEquals(1, line.bodies.size)
        assertEquals("The line to Studio broke. It may have the question already. You can ask again.", e!!.message)
    }

    /** Then the message goes back into the queue. */
    @Test fun whatNobodyHadCanGoOutLater() = soon {
        for (why in listOf(ComputerWhy.Paused, ComputerWhy.NoRoom, ComputerWhy.SwitchedOff, ComputerWhy.Busy)) {
            val line = Keeping(refuses = { ComputerRefused(Refusal(why)) }); val e = runCatching { rh(line).said() }.exceptionOrNull()
            assertTrue("$why $e", e is Unreachable && e.server == sv.id); assertEquals(1, line.bodies.size); assertEquals(0, line.answered.size)
        }
        val never = Keeping(refuses = { ComputerNeverLeft(IOException("No line.")) }); assertEquals("Studio cannot be reached.", (runCatching { rh(never).said() }.exceptionOrNull() as Unreachable).message); assertEquals(1, never.bodies.size)
        val none = Keeping().apply { now = state.copy(can = listOf("folders")) }; assertEquals("No AI answers at Studio now.", (runCatching { rh(none).said() }.exceptionOrNull() as Unreachable).message); assertEquals(0, none.bodies.size)
    }

    /** What a service says reaches the chat as from any server, and is no reason to ask again by itself. */
    @Test fun aFaultOfWhoeverAnswersIsReadAsFromAnyServer() = soon {
        val long = Keeping(refuses = { ComputerServiceFault(400, """{"error":{"message":"maximum context length is 4096 tokens"}}""") })
        (runCatching { rh(long).said() }.exceptionOrNull() as RhException).let { assertEquals(400, it.code); assertEquals("maximum context length is 4096 tokens", it.said) }
        val busy = Keeping(refuses = { ComputerServiceFault(503, """{"error":{"message":"overloaded"}}""") }); assertTrue((runCatching { rh(busy).said() }.exceptionOrNull() as Broke).again); assertEquals(1, busy.bodies.size)
        val broken = Keeping(answer = "data: {\"error\":{\"message\":\"overloaded\",\"code\":503}}\n\n".toByteArray()); assertTrue((runCatching { rh(broken).said() }.exceptionOrNull() as Broke).again); assertEquals(1, broken.answered.size)
    }

    /** Its place counts for the question on the screen, and only until the answer begins. */
    @Test fun thePlaceInTheLineIsThatOfTheQuestionOnTheScreen() = soon {
        val line = Keeping().apply { stays = true }; val rh = rh(line); val desk = ComputerAsServer.desk("c-1")!!; val work = async(Dispatchers.Default) { rh.said() }; line.begun.await()
        val mine = ComputerTurn(line.answered.single(), 2, 40)
        line.news = listOf(ComputerLive.Turn(mine), ComputerLive.Turn(ComputerTurn("somebody-else", 7))); val page = async(Dispatchers.Default) { desk.watch() }
        line.told.await(); assertEquals(mine, desk.turn.value); page.cancelAndJoin(); work.cancelAndJoin(); assertNull(desk.turn.value)
    }

    @Test fun stopReachesTheComputer() = soon {
        val line = Keeping().apply { stays = true }; val rh = rh(line); val work = async(Dispatchers.Default) { rh.said() }
        line.begun.await(); work.cancelAndJoin(); assertEquals(line.answered.single(), line.let.await())
    }

    /** The beginning can be used again only when it is the same to the byte, whoever answers. */
    @Test fun theBeginningOfAChatStaysTheSame() = soon {
        val line = Keeping(); val rh = rh(line); val one = messages.toList(); val two = one + buildJsonObject { put("role", "assistant"); put("content", "Grüße") } + buildJsonObject { put("role", "user"); put("content", "Und?") }
        for (m in listOf(one, two)) rh.chat("answers", JsonArray(m), null, "chat-1") {}
        val front = line.bodies[0].substringBefore("}],\"stream\""); assertTrue(line.bodies[0], front.startsWith("""{"model":"computer","messages":[""")); assertTrue(line.bodies[1].startsWith(front))
    }

    @Test fun whetherAQuestionGoesOutIsSaidInItsWords() {
        fun laid(under: JsonElement?, over: JsonElement): JsonElement = if (under is JsonObject && over is JsonObject && "type" !in over) JsonObject(under + over.mapValues { (k, v) -> laid(under[k], v) }) else over
        val cases = Json.parseToJsonElement(javaClass.getResource("/computer/server.json")!!.readText()).jsonObject["stands"]!!.jsonArray.map { it.jsonObject }; assertEquals(10, cases.size)
        for (c in cases) {
            val name = c["name"]!!.jsonPrimitive.content; val over = c["state"]!!
            val known = KnownComputer("c-1", "p-1", null, state = if (over is JsonNull) null else ContractReading.read<ComputerState>(laid(base["state"]!!, over).toString())!!)
            val view = ComputerDesk.View(known, KeyIs.There, if (c["reach"]!!.jsonPrimitive.content == "here") ComputerDesk.Reach.Here else ComputerDesk.Reach.NotHere)
            val at = ComputerAsServer.stands(view, "Studio", 1_798_051_320L)
            assertEquals(name, c["lists"]?.jsonArray?.map { it.jsonPrimitive.content }, (at as? Checked.Listed)?.list?.models?.map { it.id }); assertEquals(name, c["says"]?.jsonPrimitive?.content, (at as? Checked.Waits)?.said)
        }
    }

    @Test fun theListSaysWhatTheComputerCan() = soon {
        val line = Keeping(); val rh = rh(line); val list = (rh.look() as Checked.Listed).list
        assertEquals(listOf("answers"), list.models.map { it.id }); assertEquals(state.ai.room, list.models[0].ctx); assertFalse(list.roundhouse); assertTrue(rh.reachable())
        line.now = state.copy(can = listOf("folders")); assertEquals(Checked.Waits("No AI answers at Studio now."), rh.look()); assertFalse(rh.reachable())
        assertTrue(sv.does(ModelJob.Chat) && sv.does(ModelJob.Research)); assertFalse(sv.does(ModelJob.Stt) || sv.does(ModelJob.Images))
        assertTrue(runCatching { rh.transcribe(ByteArray(2), "x") }.exceptionOrNull() is RhException)
    }

    /** The answer carries the name that the person knows, and the row that was asked. */
    @Test fun anAnswerNamesItsComputer() = soon {
        val cases = Json.parseToJsonElement(javaClass.getResource("/computer/server.json")!!.readText()).jsonObject["signed"]!!.jsonArray.map { it.jsonObject }; assertEquals(5, cases.size)
        for (c in cases) {
            val name = c["name"]!!.jsonPrimitive.content; val kept = c["kept"]!!.jsonPrimitive.content
            if ("old" !in c) {
                val computer = c["computer"]?.jsonPrimitive?.content ?: "Studio"
                val says = c["served"]!!.jsonPrimitive.contentOrNull?.let { "\"model\":\"$it\"," }.orEmpty(); var by: String? = null
                val named = computer.ifEmpty { hello.name }
                val line = Keeping(answer = "data: {$says\"choices\":[{\"delta\":{\"content\":\"Yes.\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n".toByteArray(), named = named)
                val target = Rh(sv.copy(name = computer)).also { rh(line, named = named) }
                // Disconnect mid-answer when unnamed so currentName exercises its fallback path through Rh.chat.
                if (computer.isEmpty()) { val desk = ComputerAsServer.desk("c-1")!!; line.onDone = { desk.disconnect() } }
                target.chat("answers", messages, null, "chat-1") { if (it is ChatEvent.Done) by = it.model }
                assertEquals(name, kept, by)
            }
            val m = Message(conversationId = "c", role = "assistant", content = "Yes.", createdAt = 1, mediaPath = AnswerTag.by("answers"), model = kept)
            assertEquals(name, c["shows"]!!.jsonPrimitive.contentOrNull, answerModelName(m)); c["wrote"]!!.jsonPrimitive.contentOrNull?.let { assertEquals(name, it, AnswerTag.about(m.mediaPath, m.model!!)) }
            assertFalse(name, AnswerTag.unusual(m.mediaPath, kept, emptyList()))
        }
    }

    /** When a computer is renamed, new answers carry its current name while older answers keep theirs. */
    @Test fun aRenamedComputerSignsNewAnswersWithItsNewName() = soon {
        val store = ComputerStore(File(tmp.newFolder(), "computer"), PlainBox())
        val pairing = store.meets("c-1", "key-1", typed = false)
        store.connected("c-1", pairing, hello.copy(name = "Studio"), 1_798_051_320L)
        val line = Keeping(answer = "data: {\"model\":\"answers\",\"choices\":[{\"delta\":{\"content\":\"Yes.\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n".toByteArray(), named = "Studio")
        val desk = ComputerDesk(store, "c-1", { _, _ -> line }, kept = 200.milliseconds) { 1_798_051_320L }
        ComputerAsServer.desk = { desk }
        val stale = Rh(sv)
        suspend fun signed(): String? {
            var by: String? = null
            stale.chat("answers", messages, null, "chat-1") { if (it is ChatEvent.Done) by = it.model }
            return by
        }
        val old = Message(conversationId = "c", role = "assistant", content = "Yes.", createdAt = 1, mediaPath = AnswerTag.by("answers"), model = signed())
        assertEquals("Studio", old.model)
        line.helloNow = hello.copy(name = "Workshop")
        store.change("c-1", pairing) { it.hears("c-1", line.helloNow, 1_798_051_321L) }
        assertEquals("Workshop", signed())
        assertEquals("Studio", old.model)
        line.helloNow = hello.copy(name = null)
        store.change("c-1", pairing) { it.hears("c-1", line.helloNow, 1_798_051_322L) }
        assertEquals("Home computer", signed())
        assertEquals("Studio", old.model)
    }

    /** A rename received in line.hello() updates the stored name, view, and answer signing without watch() or refresh(). */
    @Test fun aRenameHeardOnHelloSignsNewAnswersAndUpdatesStore() = soon {
        val store = ComputerStore(File(tmp.newFolder(), "computer"), PlainBox())
        val pairing = store.meets("c-1", "key-1", typed = false)
        store.connected("c-1", pairing, hello.copy(name = "Studio"), 1_798_051_320L)
        val line = Keeping(answer = "data: {\"model\":\"answers\",\"choices\":[{\"delta\":{\"content\":\"Yes.\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n".toByteArray(), named = "Studio")
        val desk = ComputerDesk(store, "c-1", { _, _ -> line }, kept = 200.milliseconds) { 1_798_051_320L }
        ComputerAsServer.desk = { desk }
        val stale = Rh(sv)
        suspend fun signed(): String? {
            var by: String? = null
            stale.chat("answers", messages, null, "chat-1") { if (it is ChatEvent.Done) by = it.model }
            return by
        }
        val old = Message(conversationId = "c", role = "assistant", content = "Yes.", createdAt = 1, mediaPath = AnswerTag.by("answers"), model = signed())
        assertEquals("Studio", old.model)
        line.helloNow = hello.copy(name = "Workshop")
        assertEquals("Workshop", signed())
        assertEquals("Workshop", store.book["c-1"]?.name)
        assertEquals("Workshop", desk.view.value.computer?.name)
        assertEquals("Studio", old.model)
        line.helloNow = hello.copy(name = null)
        assertEquals("Home computer", signed())
        assertNull(store.book["c-1"]?.name)
        assertNull(desk.view.value.computer?.name)
        assertEquals("Studio", old.model)
    }

    /** Syncing connected computer names updates the stored server label without changing other fields. */
    @Test fun settledUpdatesRenamedComputerServerName() {
        val gateway = ModelServer("first", "https://gateway.example", "Gateway", "key")
        val there = ComputerAsServer.chosen(Settings(servers = listOf(gateway)).choose(ModelJob.Chat, "coder"), "c-1", "Studio")
        val renamed = ComputerAsServer.settled(there, setOf("c-1"), mapOf("c-1" to "Workshop"))
        assertEquals("Workshop", renamed.of(ModelJob.Chat).name)
        assertEquals(there, ComputerAsServer.settled(there, setOf("c-1")))
        assertEquals(Settings(servers = listOf(gateway)).choose(ModelJob.Chat, "coder"), ComputerAsServer.settled(renamed, emptySet(), mapOf("c-1" to "Workshop")))
    }

    /** What was asked stays the row, so the same computer is not offered for a second opinion. Moved and disconnected the answer keeps its name. */
    @Test fun aSecondOpinionIsNotAskedOfTheSameComputer() {
        val before = Settings(servers = listOf(ModelServer("first", "https://gateway.example", "Gateway", "key"))).choose(ModelJob.Chat, "coder"); val there = ComputerAsServer.chosen(before, "c-1", "Studio")
        val said = listOf(Message(conversationId = "c", role = "user", content = "Is it warm?", createdAt = 1), Message(conversationId = "c", role = "assistant", content = "Yes.", createdAt = 2, mediaPath = AnswerTag.by("answers"), model = "Studio"))
        val lists = mapOf("first" to SavedList(listOf(RhModel("coder", "text", "coder", false))), "computer-c-1" to ComputerAsServer.list(state, "Studio"))
        fun offered(s: Settings) = AskAnother.choices(s, lists, AskAnother.offer(said, s.pick(ModelJob.Chat))!!).map { it.pick }
        assertEquals(listOf(JobPick("first", "coder")), offered(there))
        for (s in listOf(there.choose(ModelJob.Chat, "coder", "first"), ComputerAsServer.left(there, "c-1"))) { offered(s); assertEquals("Studio", answerModelName(said[1])) }
    }

    /** Its row has a name for the machine only. No list, sentence or export shows it, and a report has no name that the person gave. */
    @Test fun nobodyReadsTheNameOfItsRow() {
        val cases = Json.parseToJsonElement(javaClass.getResource("/computer/server.json")!!.readText()).jsonObject["called"]!!.jsonArray.map { it.jsonObject }; assertEquals(2, cases.size)
        val gateway = Settings(servers = listOf(ModelServer("first", "https://gateway.example", "Orla's box", "key"))).choose(ModelJob.Chat, "coder")
        for (c in cases) {
            fun says(k: String) = c[k]!!.jsonPrimitive.content
            val name = says("name"); val called = says("computer")
            val s = ComputerAsServer.chosen(gateway, "c-1", called); val pick = JobPick("computer-c-1", "answers"); val second = gateway.put(s.server("computer-c-1")!!).choose(ModelJob.Second, "answers", "computer-c-1")
            val lists = mapOf("first" to SavedList(listOf(RhModel("coder", "text", "coder", false))), "computer-c-1" to ComputerAsServer.list(state, called))
            fun offer(photo: Boolean, vararg by: JobPick) = AskAnother.Offer(Message(conversationId = "c", role = "assistant", content = "Yes.", createdAt = 2), photo, by.toSet())
            val choice = AskAnother.choices(second, lists, offer(false, JobPick("first", "coder"))).single()
            assertEquals(name, says("list"), AskAnother.named(choice.model, choice.on)); assertEquals(name, says("list"), AskAnother.who(second, choice))
            assertFalse(name, "Studio" in AskAnother.about(choice, JobPick())); assertEquals(emptyList<AskAnother.Choice>(), AskAnother.find(listOf(choice), "answers"))
            assertEquals(name, says("asked"), AskAnother.tap(second, lists, offer(false, pick)).why)
            val blind = lists + ("computer-c-1" to lists["computer-c-1"]!!.let { l -> l.copy(models = l.models.map { it.copy(vision = false) }) })
            assertEquals(name, says("photo"), AskAnother.tap(second, blind, offer(true)).why)
            val also = AnswerTag.also("answers", "computer-c-1"); val added = Message(conversationId = "c", role = "assistant", content = "Yes.", createdAt = 2, mediaPath = also, model = ComputerAsServer.signed("answers", called))
            assertEquals(name, says("next"), AskAnother.next(listOf(Message(conversationId = "c", role = "user", content = "Is it warm?", createdAt = 1), added), AskAnother.named(s.chatModel, s.of(ModelJob.Chat).name)))
            assertEquals(name, says("failed"), AskAnother.card("c", also, "The connection was lost.", partial = false, first = true, called = AskAnother.named("answers", called)).content)
            assertEquals("nobody knows its name any more", "Your computer did not answer.", AskAnother.card("c", also, null, partial = false, first = false).content)
            assertEquals(name, says("export"), ChatText.who(ChatText.answer(added))); assertFalse("its name stands above it", AnswerTag.unusual(also, "Studio", emptyList()))
            assertEquals(name, says("report"), Report.server(s, lists, added.model, AnswerTag.model(also))); assertEquals(says("report"), Report.server(s, lists, "answers")); assertEquals(says("report"), Report.server(s, lists, null))
        }
        assertEquals("an answer from before", "Caboose", ChatText.who(ChatText.answer(Message(conversationId = "c", role = "assistant", content = "Yes.", createdAt = 2, mediaPath = AnswerTag.by("answers"), model = "answers"))))
        // The name of any other server stays on the phone too.
        for (l in listOf(emptyMap(), mapOf("first" to SavedList(listOf(RhModel("coder", "text", "coder", false)), url = "https://gateway.example")))) assertEquals("coder", Report.server(gateway, l, "coder").substringAfterLast(", ").also { assertFalse("Orla" in Report.server(gateway, l, null)) })
    }

    /** Only the person chooses it, and what they had before comes back. */
    @Test fun theChatsGoThereAndBack() {
        val gateway = ModelServer("first", "https://gateway.example", "Gateway", "key"); val before = Settings(servers = listOf(gateway)).choose(ModelJob.Chat, "coder")
        val there = ComputerAsServer.chosen(before, "c-1", "Studio"); assertTrue(ComputerAsServer.answersChats(there, "c-1")); assertEquals("answers", there.named(ModelJob.Chat)); assertEquals("nothing else moves", gateway, there.of(ModelJob.Stt))
        assertEquals(before, ComputerAsServer.left(there, "c-1")); assertEquals(there, ComputerAsServer.settled(there, setOf("c-1"))); assertEquals("disconnected", before, ComputerAsServer.settled(there, emptySet()))
        val second = ComputerAsServer.chosen(there, "c-2", "Laptop"); assertEquals("coder", ComputerAsServer.left(second, "c-2").named(ModelJob.Chat))
        assertEquals(listOf("first"), there.withoutComputers().serverCopies().map { it.id }); assertEquals(JobPick("", "coder"), there.withoutComputers().jobs[ModelJob.Chat])
        val alone = ComputerAsServer.chosen(Settings(), "c-1", "Studio"); assertTrue(ComputerAsServer.answersChats(alone, "c-1")); assertEquals(emptyList<ModelServer>(), ComputerAsServer.left(alone, "c-1").servers)
    }

    /** What goes along with a chat would take words of it to the server that had the chats before. While a computer has them, it answers or nobody does. */
    @Test fun nothingOfAChatGoesToTheServerOfBefore() = soon {
        val got = java.util.Collections.synchronizedList(mutableListOf<String>())
        val old = app.caboose.MockWebServer().apply { dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest) = okhttp3.mockwebserver.MockResponse().setResponseCode(404).also { got += "${request.method} ${request.path}" }
        }; start() }
        val line = Keeping(); rh(line)
        fun m(id: String, kind: String, decides: Boolean = false) = app.caboose.net.RhModel(id, kind, id, false, decision = decides)
        val gateway = ModelServer("first", old.url("/").toString(), "Gateway", "key")
        val s = ComputerAsServer.chosen(Settings(servers = listOf(gateway)).choose(ModelJob.Chat, "coder"), "c-1", "Studio")
        Decide.memory = Decide.InMemory(); Catalog.chat.value = s.of(ModelJob.Chat).id
        Catalog.put("first", app.caboose.agent.SavedList(listOf(m("coder", "text"), m("decision", "text", true), m("flux", "image_generation"), m("small-embed", "embedding"))), keep = false)
        Catalog.put(sv.id, ComputerAsServer.list(state, "Studio"), keep = false)
        try {
            val words = buildJsonObject { put("message", "A private word.") }; val ask = Decide.noul("Is it?")
            Wishes.of(s, "A private word.", listOf(Wish.Search), true, emptyList())
            Decide.of(s).score("Is it?", words, 2_000, "background")
            RunCheck.asks(Decide.of(s).scores(RunCheck.questions(), RunCheck.state("A private task", "A private answer"), RunCheck.WAIT_MS, "background"))
            TextCalls.ask(s, Decide.model(s), buildJsonObject { put(Decide.ONE, ask) }, words)
            val fault = runCatching { ImageMaker(s).let { it.one(it.plan(ImageAsk("a cat"), "answers"), "answers") } }.exceptionOrNull()
            val again = Source(4, null, "", "a cat with a blue hat", 42, "flux"); runCatching { ImageMaker(s).let { it.one(it.plan(ImageAsk("make the hat red", source = again, sure = true), "answers"), "answers") } }
            val here = line.answered.size
            // The name of a chat, a summary, memory work and what could be asked next.
            repeat(4) { Rh(s).chat(s.chatModel, messages, null, "chat-1", "background") {} }
            Decide(s.of(ModelJob.Chat), null).word(s.chatModel, "Is it?", "A private word.", 2_000, "chat-1", "background")
            assertEquals("the computer has them", here + 5, line.answered.size); assertEquals(setOf(AskFor.Small), line.uses.takeLast(5).toSet())
            assertNull("no model decides", Jobs.use(s, ModelJob.Decisions)); assertEquals("who drew before still draws", "first", Jobs.use(s, ModelJob.Images)?.server?.id)
            assertTrue("only the pictures go to Gateway: $got", got.isNotEmpty() && got.all { "images" in it })
        } finally { old.shutdown(); Decide.memory = Decide.InMemory(); Catalog.chat.value = ModelServer.FIRST; Catalog.forget("first"); Catalog.forget(sv.id) }
    }

    /** Pictures are the exception that the person makes by hand, and it ends with the chats. */
    @Test fun aServerThatWasGivenThePicturesKeepsThem() {
        val before = Settings(servers = listOf(ModelServer("first", "https://gateway.example", "Gateway", "key"), ModelServer("draw", "https://draw.example", "Draw", "key"))).choose(ModelJob.Chat, "coder")
        val there = ComputerAsServer.chosen(before, "c-1", "Studio"); assertFalse(ComputerAsServer.nobody(there, ModelJob.Images)); assertTrue(ComputerAsServer.nobody(there, ModelJob.Decisions))
        assertFalse("a voice is no word of a chat to another AI", ComputerAsServer.nobody(there, ModelJob.Tts)); assertFalse(ComputerAsServer.nobody(before, ModelJob.Images))
        for (id in listOf("first", "draw")) there.choose(ModelJob.Images, "flux", id).let { assertFalse(id, ComputerAsServer.nobody(it, ModelJob.Images)); assertEquals(id, it.of(ModelJob.Images).id); assertTrue("never a decision", ComputerAsServer.nobody(it, ModelJob.Decisions)) }
        assertFalse("given before", ComputerAsServer.nobody(ComputerAsServer.chosen(before.choose(ModelJob.Images, "flux", "draw"), "c-1", "Studio"), ModelJob.Images))
    }

    /** The one that drew before is named once before it hears words of a chat with a computer. */
    @Test fun whoDrawsIsNamedBeforeTheFirstPicture() {
        val rules = Json.parseToJsonElement(javaClass.getResource("/computer/server.json")!!.readText()).jsonObject["pictures"]!!.jsonArray
        for (r in rules) {
            val c = r.jsonObject; val name = c["name"]!!.jsonPrimitive.content; fun yes(k: String) = c[k]?.jsonPrimitive?.booleanOrNull == true
            var s = Settings(servers = listOf(ModelServer("first", "https://gateway.example", c["server"]?.jsonPrimitive?.content ?: "Gateway", "key"))).choose(ModelJob.Chat, "coder").copy(autoMode = yes("auto"))
            if (yes("computer")) s = ComputerAsServer.chosen(s, "c-1", "Studio")
            if (yes("chosen")) s = s.choose(ModelJob.Images, "flux", "first")
            if (yes("none")) Catalog.put("first", app.caboose.agent.SavedList(listOf(app.caboose.net.RhModel("coder", "text", "coder", false))), keep = false)
            try {
                val asks = PictureServer.question(s); assertEquals(name, c["asks"]?.jsonPrimitive?.contentOrNull, asks)
                val after = PictureServer.agreed(s); assertNull(name, PictureServer.question(after)); assertEquals(name, s.of(ModelJob.Images).id, after.of(ModelJob.Images).id)
                if (asks == null) assertEquals(name, s, after)
            } finally { Catalog.forget("first") }
        }
    }

    /** The pause cut off a question that nobody goes on with. At home it goes out again by itself, unless a word of an answer was there. */
    @Test fun aPauseGivesAQuestionBackWhereItCostsNothing() = soon {
        fun service(runs: ComputerRuns) = state.copy(ai = state.ai.copy(answers = ComputerDoer.Service(ComputerDoerServiceInner("4"))), services = listOf(ComputerService("4", "Fernwood AI", ComputerWhose.Yours, signedIn = true, used = true, runs = runs, addedAtComputer = true)))
        suspend fun ends(now: ComputerState, first: List<Int> = emptyList()): Throwable? {
            val line = Keeping(first, { ComputerRefused(Refusal(ComputerWhy.Paused)) }).apply { this.now = now; kept = ComputerWhy.Expired }
            val rh = rh(line); ComputerAsServer.desk("c-1")!!.sees("4"); return runCatching { rh.said() }.exceptionOrNull()
        }
        for (runs in listOf(null, ComputerRuns.ThisComputer, ComputerRuns.HomeNetwork)) assertTrue("$runs", ends(if (runs == null) state else service(runs)) is Unreachable)
        val e = ends(service(ComputerRuns.Outside)); assertTrue("$e", e is CutOff && e.again); assertEquals("Studio is paused. It may have the question already. You can ask again.", e!!.message)
    }

    /** Only words that came keep it from going out again. */
    @Test fun aHalfAnswerIsNotAskedAgainAfterAPause() = soon {
        val line = Keeping(listOf(answer.size / 2)).apply { kept = ComputerWhy.Paused }; val e = runCatching { rh(line).said() }.exceptionOrNull()
        assertTrue("$e", e is CutOff && e.again); assertTrue(e!!.message!!, e.message!!.endsWith("You can ask again.")); assertEquals(1, line.bodies.size)
    }

    /** To begin to read before a question comes costs nothing at home. On the internet it would. */
    @Test fun onlyAComputerAndAServiceAtHomeBeginToReadEarly() {
        val by = ComputerDoer.Service(ComputerDoerServiceInner("4"))
        fun known(runs: ComputerRuns?, shown: Boolean) = KnownComputer("c-1", "p-1", state = state.copy(ai = state.ai.copy(answers = by), services = listOf(ComputerService("4", "Fernwood AI", ComputerWhose.Yours, signedIn = true, used = true, runs = runs, addedAtComputer = true))), services = if (shown) setOf("4") else emptySet())
        assertTrue(WhoAnswers.atHome(KnownComputer("c-1", "p-1", state = state))); assertTrue(WhoAnswers.atHome(known(ComputerRuns.ThisComputer, false))); assertTrue(WhoAnswers.atHome(known(ComputerRuns.HomeNetwork, true)))
        for (runs in listOf(ComputerRuns.Outside, null)) for (shown in listOf(true, false)) assertFalse("$runs $shown", WhoAnswers.atHome(known(runs, shown)))
        assertFalse(WhoAnswers.atHome(KnownComputer("c-1", "p-1"))); assertFalse(WhoAnswers.atHome(KnownComputer("c-1", "p-1", state = state.copy(can = listOf("folders")))))
    }

    @Test fun settingsNameWhoReallyAnswers() {
        val before = Settings(servers = listOf(ModelServer("first", "https://gateway.example", "Gateway", "key"))).choose(ModelJob.Chat, "coder"); val there = ComputerAsServer.chosen(before, "c-1", "Studio"); val lists = mapOf(sv.id to ComputerAsServer.list(state, "Studio"))
        for (job in listOf(ModelJob.Research, ModelJob.Second, ModelJob.Decisions)) assertEquals("$job", "", ServerLogic.where(there, job))
        assertEquals("it does draw", "Gateway", ServerLogic.where(there, ModelJob.Images))
        assertEquals("it does speak", "Gateway", ServerLogic.where(there, ModelJob.Tts)); assertEquals("Gateway", ServerLogic.where(there.choose(ModelJob.Research, "coder", "first"), ModelJob.Research))
        assertEquals("Studio", ServerLogic.shows(ModelJob.Chat, Jobs.use(there, ModelJob.Chat, lists), lists))
        val own = there.of(ModelJob.Chat); for (link in listOf(null, LinkNote(Link.Unknown))) assertEquals("Checking", ServerLogic.status(there, own, link, true, lists).second)
        assertEquals("Gateway", ComputerAsServer.after(there, "c-1")); assertEquals("", ComputerAsServer.after(ComputerAsServer.chosen(Settings(), "c-1", "Studio"), "c-1"))
        assertEquals("A question waits here while Studio cannot answer. When you stop, your chats go to Gateway, and so does a question that waits.", ComputerPageWords.chats(true, "Studio", "Gateway").rest)
        assertEquals("Your chats go to Gateway, and so does a question that waits.", ComputerPageWords.chatsGo("Gateway"))
    }

    /** It cannot be read now, or was damaged. That says nothing about who is connected, so the chats stay where they are. */
    @Test fun aFileThatDoesNotOpenMovesNoChats() {
        val file = File(tmp.newFolder(), "computer"); fun opened() = ComputerStore(file, PlainBox())
        assertEquals(emptySet<String>(), opened().connected())
        opened().run { connected("c-1", meets("c-1", "key-1", typed = false), hello, 1_798_051_320L) }; assertEquals(setOf("c-1"), opened().connected())
        val known = file.listFiles()!!.single { it.name.startsWith("known") }; val was = known.readText()
        known.delete(); known.mkdir(); assertNull("not readable", opened().connected()); known.deleteRecursively()
        known.writeText("[{"); assertNull("damaged", opened().connected()); known.writeText(was); assertEquals(setOf("c-1"), opened().connected())
    }
}
