package app.caboose.computer

import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.ModelServer
import app.caboose.data.Opened
import app.caboose.net.ChatEvent
import app.caboose.net.Http
import app.caboose.net.Rh
import app.caboose.net.Unreachable
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * What the app does with computers over the real line: two pretend computers of the desktop project, started with `--line 0 --say 10.0.2.2`, which
 * CI does not have. `-e pretend_lines <window>,<window>`. Each talk needs two that nobody is
 * connected with, so it runs alone. The iPhone app has the same talks.
 */
class RealLineTalkTest {
    /** The window of a computer: what a person does there. */
    private class Window(val at: String) {
        private fun ask(path: String, body: String? = null) = Http.client.newCall(Request.Builder().url("$at/api/$path").apply { if (body != null) post(body.toRequestBody("application/json".toMediaType())) }.build()).execute()
            .use { r -> check(r.isSuccessful) { "$path $body gave ${r.code}" }; r.body.string() }
        fun intends(kind: String, more: String = "") { ask("intent", """{"kind":"$kind"$more}""") }
        fun happens(kind: String, more: String = "") { ask("happen", """{"kind":"$kind"$more}""") }
        /** What somebody does with the folders, without the way through the window. */
        fun files(kind: String, more: String) { ask("door/folders", """{"kind":"$kind"$more}""") }
        /** A file on its way stops after its first piece, or goes on. */
        fun holds(yes: Boolean) = ask("door/pace", if (yes) """{"holds":true}""" else "{}")
        suspend fun isAtAFile() { soon { Unit.takeIf { ask("door/folders") == "true" } } }
        val view get() = Json.parseToJsonElement(ask("view")).jsonObject
        private val step get() = view["flow"]?.let { it as? JsonObject }?.get("step")?.jsonObject
        suspend fun square(): String { intends("addPhone"); return soon { step?.get("link")?.jsonPrimitive?.contentOrNull?.ifEmpty { null } } }
        suspend fun words() = soon { step?.get("words")?.let { it as? JsonArray }?.map { it.jsonPrimitive.content } }
        suspend fun confirms() { soon { Unit.takeIf { step?.get("kind")?.jsonPrimitive?.content == "confirm" } }; intends("yes") }
        suspend fun addsAService() {
            intends("addService"); intends("moreBrands"); intends("pickBrand", ""","id":"fernwood""""); intends("tryKey", ""","key":"fw-example-key"""")
            happens("timePasses", ""","seconds":10"""); soon { Unit.takeIf { step?.get("kind")?.jsonPrimitive?.content == "works" } }; intends("yes")
        }
        fun isPriyas() = intends("join", ""","name":"Priya","firstName":null,"may":{"kind":"ownThings","fetch":false},"leaves":false""")
        val phones get() = view.getValue("phones").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.long }
    }

    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(ctx.cacheDir, "line-talk")
    private lateinit var one: Window
    private lateinit var two: Window
    private val lines = RealLines("Pixel 9")
    private val store by lazy { ComputerStore(folder) }
    private fun now() = System.currentTimeMillis() / 1000

    @Before fun starts() {
        val given = InstrumentationRegistry.getArguments().getString("pretend_lines")?.split(',')
        assumeTrue("Skipped: no pretend computers. Give pretend_lines.", given?.size == 2)
        one = Window(given!![0]); two = Window(given[1])
        folder.deleteRecursively(); lines.front()
    }
    @After fun ends() { lines.away(); folder.deleteRecursively() }

    private fun pairing() = ComputerPairing(store, lines, lines::line, ::now) { Thread { runBlocking { it() } }.start() }
    private suspend fun ends(pairing: ComputerPairing, square: String, there: suspend () -> Unit): ComputerPairing.Step = kotlinx.coroutines.coroutineScope {
        val run = launch(Dispatchers.IO) { pairing.run(square) }
        pairing.step.first { it is ComputerPairing.Step.Words || it is ComputerPairing.Step.Not }; there(); run.join(); pairing.step.value
    }
    private suspend fun not(square: String, there: suspend () -> Unit = {}) = (ends(pairing(), square, there) as? ComputerPairing.Step.Not)?.why
    private suspend fun connects(w: Window, old: Boolean = false): ComputerId {
        val p = pairing()
        val end = ends(p, w.square()) { assertEquals(w.words(), (p.step.value as ComputerPairing.Step.Words).words); w.intends("yes"); if (old) w.isPriyas() }
        return (end as? ComputerPairing.Step.Connected)?.id ?: throw AssertionError("$end")
    }
    private fun says(what: String) = InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply { putString("talk", what) })
    private fun disconnect(shelf: ComputerStore, real: RealLines) = shelf.book.computers.forEach {
        (shelf.key(it.id) as? Opened.Text)?.plain?.let { key -> real.line(it.id, key)?.close() }
        shelf.disconnect(it.id)
    }

    /** The chat over the real line. It breaks before the first byte and in the middle, and each question is answered once. */
    @Test fun aChatOverTheLine() = runBlocking {
        val id = connects(one); val asked = java.util.concurrent.LinkedBlockingDeque<ComputerId>()
        class Known(val line: ComputerLine) : ComputerLine by line, ComputerChanges by (line as ComputerChanges) {
            override suspend fun question(contract: Int, id: ComputerId, body: String?, from: Long, use: AskFor, take: suspend (ByteArray) -> Unit): Boolean? { if (body != null) asked += id; return line.question(contract, id, body, from, use, take) }
        }
        val desk = ComputerDesk(store, id, { c, k -> lines.line(c, k)?.let(::Known) }, now = ::now); ComputerAsServer.desk = { desk }; val page = launch(Dispatchers.IO) { desk.watch() }
        val rh = Rh(ModelServer("computer-1", ComputerAsServer.url(id), "Studio")); val messages = buildJsonArray { addJsonObject { put("role", "user"); put("content", "Pack for three rainy days in March") } }
        suspend fun chat(first: () -> Unit = {}) = StringBuilder().also { s -> rh.chat("answers", messages, null, "chat-1") { if (it is ChatEvent.Delta) { if (s.isEmpty()) first(); s.append(it.text) } } }.toString()
        suspend fun until(what: String, fits: (ComputerDesk.View) -> Boolean) { withTimeoutOrNull(60_000) { desk.view.first(fits) } ?: throw AssertionError("$what: ${desk.view.value.reach} ${desk.view.value.computer?.state?.ai}") }
        try {
            until("it can answer now") { it.reach == ComputerDesk.Reach.Here && it.computer?.state?.can?.contains("chat") == true }
            (runCatching { chat() }.exceptionOrNull() as Unreachable).let { says("nobody answers there yet: ${it.message}") }

            // It gets ready, so the question waits there. The line breaks before the first byte.
            one.intends("setSharing", ""","source":{"kind":"computer"},"on":true"""); until("it gets ready") { it.computer?.state?.ai?.state is ComputerAiState.GettingReady }
            val waits = async(Dispatchers.IO) { chat() }; val other = lines.line(id, (store.key(id) as Opened.Text).plain)!!
            // Asked for its answer, the computer says at once that it has no such question, or it waits with it.
            withTimeout(60_000) { val q = kotlinx.coroutines.runInterruptible(Dispatchers.IO) { asked.takeLast() }; while (withTimeoutOrNull(1_000) { runCatching { other.question(3, q, null, 0) {} } } != null) delay(50) }
            one.happens("lineBreaks"); until("the line is lost") { it.reach == ComputerDesk.Reach.NotHere }
            (runCatching { chat() }.exceptionOrNull() as Unreachable).let { says("without a line: ${it.message}") }
            one.happens("lineIsBack"); one.happens("timePasses", ""","seconds":7200"""); val whole = withTimeout(120_000) { waits.await() }
            assertTrue(whole, whole.length > 20); says("broken before the first byte: ${whole.length} letters")

            // In the middle of the answer, and with the app away.
            repeat(3) { n ->
                one.holds(true); val begun = CompletableDeferred<Unit>(); val under = async(Dispatchers.IO) { chat { begun.complete(Unit) } }; withTimeout(60_000) { begun.await() }
                if (n == 1) lines.away(); one.happens("lineBreaks"); until("the line is lost") { it.reach == ComputerDesk.Reach.NotHere }; one.holds(false); one.happens("lineIsBack")
                assertEquals("time $n", whole, withTimeout(120_000) { under.await() }); if (n == 1) lines.front()
            }
            says("broken in the middle three times, once with the app away: the same answer")

            one.intends("pause", ""","length":"hour""""); until("a pause") { it.pause(now()) != null }
            (runCatching { chat() }.exceptionOrNull() as Unreachable).let { says("in a pause: ${it.message}") }
            one.intends("goOn"); until("the pause is over") { it.pause(now()) == null }; assertEquals(whole, chat())
            assertEquals("each question went out once", asked.size, asked.toSet().size); says("${asked.size} questions, each with an id of its own that went out once")
        } finally { page.cancel(); ComputerAsServer.desk = { null } }
    }

    /** New files of a job: seen, put back, and never sorted in the place of another folder. The tools of a chat do it, as a model would ask for it. */
    @Test fun theNewFilesOfAJob() = runBlocking {
        ComputerBuild.given(ctx, "line"); val shelf = ComputerStore.get(ctx); val real = ComputerBuild.real!!; real.front()
        // Its clock stands on a day of its own, and a card of that day would be over here.
        one.happens("timePasses", ""","seconds":${now() - 1_798_047_720}""")
        try {
            val p = ComputerPairing(shelf, real, real::line, ::now) { Thread { runBlocking { it() } }.start() }
            assertTrue(ends(p, one.square()) { one.words(); one.intends("yes") } is ComputerPairing.Step.Connected)
            val phone = one.phones.first()
            one.files("folderIsAdded", ""","phone":$phone,"name":"Holiday","photos":3""")
            one.files("fileIsAdded", ""","phone":$phone,"folder":"f-1","path":"Best/Lake.jpg"""")
            val asked = mutableListOf<String>(); var swaps = false; val chat = "line-new-files-${now()}"; val db = app.caboose.data.AppDb.get(ctx)
            db.dao().upsert(app.caboose.data.Conversation(chat, "New files", now(), now()))
            val env = app.caboose.agent.ToolEnv(ctx, db, app.caboose.data.Prefs.get(ctx), { e ->
                app.caboose.agent.MadeRows.row(e, chat, System.currentTimeMillis())?.let { db.dao().insert(it) }
                if (e is app.caboose.agent.AgentEvent.Gate) { asked += e.summary.lines().first(); says("asks: ${asked.last()} ${e.other?.label.orEmpty()}"); if (swaps && e.other != null) JobNotes.other(e.work) else e.decide.complete(true) }
            }, chat = chat, call = "call-1", userText = "Sort that folder by month.")
            suspend fun tool(name: String, args: String) = ComputerTools.all.first { it.name == name }.run(Json.parseToJsonElement(args).jsonObject, env).also { says("$name $args: ${it.replace('\n', ' ')}"); assertTrue(it, "own/" !in it && "\"own\"" !in it) }
            fun has(said: String, vararg words: String) = words.forEach { assertTrue("$it is not in: $said", it in said) }

            withTimeout(60_000) { while ("Holiday, 4 files" !in tool(ComputerTools.FILES, "{}")) delay(200) }
            has(tool(ComputerTools.FILES, "{}"), "Caboose's folder, the new files that Caboose made: nothing yet")
            val made = tool(ComputerTools.JOB, """{"do":"smaller","files":["Holiday"]}"""); has(made, "3 new files", "Caboose's folder/", "the one they spoke of, Holiday")
            val work = Regex("work=([a-z0-9-]+)").find(made)!!.groupValues[1]; val new = Regex("Caboose's folder/([^/\n]+)/").find(made)!!.groupValues[1]
            has(tool(ComputerTools.FILES, "{}"), "that Caboose made: $new/ (3 files)")
            has(tool(ComputerTools.FILES, """{"folder":"Caboose's folder/$new"}"""), "Caboose's folder/$new/")

            // The pages there know by now what this app can use. An older computer has no such list.
            fun lacks() = one.view.getValue("phones").jsonArray.first().jsonObject["cannotUse"]?.jsonArray?.map { it.jsonPrimitive.content }
            withTimeout(20_000) { while (lacks().orEmpty().any { it in ComputerCan.USES }) delay(200) }; says("cannot use: ${lacks()}")

            // A folder is found by its name wherever it is, and nothing else is taken for one that is not there.
            has(tool(ComputerTools.FILES, """{"find":"best"}"""), "Holiday/Best/ (folder, 1 file)")
            has(tool(ComputerTools.FILES, """{"find":"holi"}"""), "Holiday/ (folder)")
            has(tool(ComputerTools.FILES, """{"folder":"Caboose's folder","find":"best"}"""), "Not in Caboose's folder, but here:", "Holiday/Best/ (folder, 1 file)")
            has(tool(ComputerTools.FILES, """{"find":"Summer house"}"""), "Nothing there has \"Summer house\" in its name.")

            // This computer sorts only whole folders that were added, and says no by itself as well.
            if ("sortInside" !in ComputerDesk.of(ctx, shelf.book.computers.single().id).view.value.computer!!.state!!.can) {
                val before = tool(ComputerTools.FILES, """{"folder":"Holiday"}""")
                has(tool(ComputerTools.SORT, """{"folder":"Caboose's folder/$new","by":"month"}"""), "can't be sorted here. I can sort Holiday, where the old ones are, or put them into one of your folders.")
                has(tool(ComputerTools.SORT, """{"folder":"Holiday/Best","by":"month"}"""), "sorts only a whole folder that was added to it. Best is inside Holiday, so nothing was sorted.")
                has(tool(ComputerTools.SORT, """{"folder":"Best","by":"month"}"""), "Best is inside Holiday, so nothing was sorted.")
                assertEquals(before, tool(ComputerTools.FILES, """{"folder":"Holiday"}"""))
                val said = ComputerDesk.of(ctx, shelf.book.computers.single().id).hear(ComputerCall.Start(ComputerStart(RequestId.new(), ComputerWhat.Sort(ComputerWhatSortInner("own", by = ComputerSortBy.Month)))))
                says("the computer itself, asked to sort the own folder: ${said.result}"); assertEquals(ComputerWhy.NotFound, (said.result as ComputerCallResult.Fault).content.why)
            } else {
                // The card names the folder before anything is moved, and the files around it stay where they are. Undo brings each back.
                val desk = ComputerDesk.of(ctx, shelf.book.computers.single().id)
                suspend fun sorts(folder: String, at: String, says: String, question: String) {
                    val before = tool(ComputerTools.FILES, """{"folder":"$at"}"""); val around = tool(ComputerTools.FILES, """{"folder":"Holiday"}""")
                    val said = tool(ComputerTools.SORT, """{"folder":"$folder","by":"month"}"""); has(said, says); assertEquals(question, asked.last())
                    assertEquals(around, tool(ComputerTools.FILES, """{"folder":"Holiday"}""")); assertNotEquals(before, tool(ComputerTools.FILES, """{"folder":"$at"}"""))
                    val work = Regex("It is work ([a-z0-9-]+)").find(said)!!.groupValues[1]
                    val back = desk.hear(ComputerCall.Undo(ComputerCallUndoInner(WorkRules.undo(desk.work(work)!!)!!))).result; JobNotes.change(ctx, work) { it.copy(undone = 0) }
                    says("undo of $folder: $back"); assertEquals(before, tool(ComputerTools.FILES, """{"folder":"$at"}"""))
                }
                // Right after the job either folder may be meant. A tap on the other one leaves the first as it was.
                swaps = true
                val one = tool(ComputerTools.FILES, """{"folder":"Holiday"}"""); val two = tool(ComputerTools.FILES, """{"folder":"Caboose's folder/$new"}""")
                val other = tool(ComputerTools.SORT, """{"folder":"Caboose's folder/$new","by":"month"}"""); swaps = false
                has(other, "3 files went into", "this is about Holiday. Nothing was done in $new in Caboose's folder.")
                assertEquals(listOf("Move 3 files into 1 folder in $new, inside Caboose's folder?", "Move 3 files into 1 folder in Holiday?"), asked.takeLast(2))
                assertEquals(two, tool(ComputerTools.FILES, """{"folder":"Caboose's folder/$new"}""")); assertNotEquals(one, tool(ComputerTools.FILES, """{"folder":"Holiday"}"""))
                val took = Regex("It is work ([a-z0-9-]+)").find(other)!!.groupValues[1]
                desk.hear(ComputerCall.Undo(ComputerCallUndoInner(WorkRules.undo(desk.work(took)!!)!!))); JobNotes.change(ctx, took) { it.copy(undone = 0) }
                assertEquals(one, tool(ComputerTools.FILES, """{"folder":"Holiday"}"""))
                // No way round leads to the folder around it.
                val cards = asked.size
                for (trick in listOf("Holiday/Best/..", "Holiday/.", "Holiday/Best/../..", "Holiday/Gone", "Holiday/Best/Gone", "Bes", "Holiday Best")) has(tool(ComputerTools.SORT, """{"folder":"$trick","by":"month"}"""), "Error: ")
                assertEquals(one, tool(ComputerTools.FILES, """{"folder":"Holiday"}""")); assertEquals(cards, asked.size)
                sorts("best", "Holiday/Best", "1 file went into", "Move 1 file into 1 folder in Best, inside Holiday?")
                sorts("holiday/BEST", "Holiday/Best", "1 file went into", "Move 1 file into 1 folder in Best, inside Holiday?")
                sorts("Caboose's folder/$new", "Caboose's folder/$new", "3 files went into", "Move 3 files into 1 folder in $new, inside Caboose's folder?")
            }
            has(tool(ComputerTools.JOB, """{"do":"put","work":"$work","folder":"Holiday"}"""), "3 files")
            has(tool(ComputerTools.SORT, """{"folder":"Holiday","by":"month"}"""), "went into")
        } finally { disconnect(shelf, real); ComputerBuild.given(ctx, ""); real.away() }
    }

    /**
     * Where somebody signed in at the computer. A program where the phone finds no sign-in ends the test after the greeting and its empty list. One
     * without a page that asks for a password, at /login, ends it after the list.
     */
    @Test fun theWebsitesOfTheComputer() = runBlocking {
        ComputerBuild.given(ctx, "line"); val shelf = ComputerStore.get(ctx); val real = ComputerBuild.real!!; real.front()
        try {
            val p = ComputerPairing(shelf, real, real::line, ::now) { Thread { runBlocking { it() } }.start() }
            assertTrue(ends(p, one.square()) { one.words(); one.intends("yes") } is ComputerPairing.Step.Connected)
            val desk = ComputerDesk.of(ctx, shelf.book.computers.single().id); val page = launch(Dispatchers.IO) { desk.watch() }
            val first = withTimeout(20_000) { desk.view.first { it.sites != null }.sites!! }; says("sites: $first; ${ComputerWebsites.row(first)}")
            fun lacks() = one.view.getValue("phones").jsonArray.first().jsonObject["cannotUse"]?.jsonArray?.map { it.jsonPrimitive.content }
            withTimeout(20_000) { while (lacks()?.contains("signIns") != false) delay(200) }; says("cannot use: ${lacks()}")
            assumeTrue("nobody signed in there, and this program has no page for it", first.isNotEmpty())
            val heard = mutableListOf<app.caboose.agent.AgentEvent>()
            val env = app.caboose.agent.ToolEnv(ctx, app.caboose.data.AppDb.get(ctx), app.caboose.data.Prefs.get(ctx), { heard += it; if (it is app.caboose.agent.AgentEvent.Gate) { says("asks: ${it.summary}"); it.decide.complete(false) } }, chat = "line-sites", call = "call-1", model = "m")
            suspend fun tool(name: String, args: String, at: app.caboose.agent.ToolEnv = env) = ComputerTools.all.first { it.name == name }.run(Json.parseToJsonElement(args).jsonObject, at).also { says("$name $args: ${it.replace('\n', ' ')}") }
            fun gates() = heard.filterIsInstance<app.caboose.agent.AgentEvent.Gate>()
            // The library and the club come first: the program has a login page for them at least.
            val library = tool(ComputerTools.SITE, """{"do":"open","address":"https://library.example/login"}""")
            assertTrue(library, "do=secret" in library && "card under" !in library)
            assertTrue("no card for a password that the phone cannot take", tool(ComputerTools.ACT, """{"do":"secret","number":1}""").let { "can also sign in at" in it }); assertEquals(1, gates().size)
            assertTrue(gates().single().summary, "Now the page asks for a password." in gates().single().summary)
            // A run that nobody sits at is told where to sign in, and not to ask.
            val run = app.caboose.agent.ToolEnv(ctx, app.caboose.data.AppDb.get(ctx), app.caboose.data.Prefs.get(ctx), { heard += it }, chat = "line-sites-run", call = "call-2", model = "m", alone = true)
            val alone = tool(ComputerTools.SITE, """{"do":"open","address":"https://library.example/login"}""", run)
            assertTrue(alone, "sign in again at" in alone && "Do not ask for the password" in alone && "Ask for it with" !in alone)
            val club = tool(ComputerTools.SITE, """{"do":"open","address":"https://club.example/login"}""")
            assertTrue(club, "do=secret" in club)
            // The bank. Only when this program has its login page.
            val bank = first.singleOrNull { it.host == "fernwood-bank.example" }; assumeTrue("this program has no bank", bank != null && bank.onlyLooking == true)
            assertNull(bank!!.asksAgain); assertTrue("seconds: ${bank.signedIn}", bank.signedIn in 1_600_000_000..2_000_000_000)
            tool(ComputerTools.SITE, """{"do":"open","address":"https://fernwood-bank.example/"}"""); assertTrue(heard.filterIsInstance<app.caboose.agent.AgentEvent.SignIn>().none { it.note != null })
            val login = tool(ComputerTools.SITE, """{"do":"open","address":"https://fernwood-bank.example/login"}""")
            assumeTrue("this program has no bank page with a password", "password" in login)
            assertTrue(login, "A card under your answer" in login); assertEquals("fernwood-bank.example" to bank.signedIn, heard.filterIsInstance<app.caboose.agent.AgentEvent.SignIn>().last().note!!.let { it.website to it.signedIn })
            // The news of it moves the list on the page, without a look there.
            withTimeout(20_000) { desk.view.first { v -> v.sites!!.any { it.host == bank.host && it.asksAgain != null } } }; says("row: ${ComputerWebsites.row(desk.view.value.sites!!)}")
            val before = gates().size
            assertTrue("no card for a password that the phone cannot take", "only looks there" in tool(ComputerTools.ACT, """{"do":"secret","number":1}""")); assertEquals(before, gates().size)
            // Past the refusal of the phone, sent by the test alone: the computer has to refuse it itself.
            val look = (desk.hear(ComputerCall.LookAtPage, 30.seconds).result as ComputerCallResult.WebPage).content
            val field = look.things.first { it.kind == ComputerThingKind.Password }
            val sent = desk.hear(ComputerCall.ActOnPage(ComputerCallActOnPageInner(look.stamp, field.number, ComputerStep.Secret(ComputerStepSecretInner("Fern-4711")), ComputerSaidYes.Person)), 30.seconds)
            says("BANK past the phone: ${sent.result}"); assertTrue("the computer took a password at a bank: ${sent.result}", sent.result is ComputerCallResult.Fault)
            page.cancel()
        } finally { disconnect(shelf, real); ComputerBuild.given(ctx, ""); real.away() }
    }

    /** What the model hears right after the person typed the password: that it is filled in, and never to ask for it again. */
    @Test fun theAnswerAfterThePassword() = runBlocking {
        ComputerBuild.given(ctx, "line"); val shelf = ComputerStore.get(ctx); val real = ComputerBuild.real!!; real.front()
        try {
            val p = ComputerPairing(shelf, real, real::line, ::now) { Thread { runBlocking { it() } }.start() }
            assertTrue(ends(p, one.square()) { one.words(); one.intends("yes") } is ComputerPairing.Step.Connected)
            val desk = ComputerDesk.of(ctx, shelf.book.computers.single().id); val page = launch(Dispatchers.IO) { desk.watch() }
            withTimeout(20_000) { desk.view.first { it.sites != null } }
            var gates = 0
            val env = app.caboose.agent.ToolEnv(ctx, app.caboose.data.AppDb.get(ctx), app.caboose.data.Prefs.get(ctx), { if (it is app.caboose.agent.AgentEvent.Gate) { gates++; it.secret!!.type("Fern-4711"); it.decide.complete(true) } }, chat = "line-review", call = "call-1", model = "m")
            suspend fun tool(name: String, args: String) = ComputerTools.all.first { it.name == name }.run(Json.parseToJsonElement(args).jsonObject, env).also { says("TYPED $name $args: ${it.replace('\n', ' ')}") }
            tool(ComputerTools.SITE, """{"do":"open","address":"https://club.example/login"}""")
            val after = tool(ComputerTools.ACT, """{"do":"secret","number":1}"""); page.cancel()
            assertEquals(1, gates); assertTrue("asks again right after it was typed: $after", "Ask for it" !in after); assertTrue("does not say that it is filled in: $after", ComputerWebsites.FILLED in after)
        } finally { disconnect(shelf, real); ComputerBuild.given(ctx, ""); real.away() }
    }

    @Test fun aPhoneAndTwoComputers() = runBlocking {
        // No. The line says that the key is over, mostly before the answer of the computer arrives. The words are true for both.
        not(one.square()) { one.words(); one.intends("no") }.let { says("a no: $it"); assertTrue("$it", it == NotConnected.SaidNo || it == NotConnected.NotLetIn) }

        // Yes, with the same three words.
        val used = one.square(); val p = pairing()
        assertTrue(ends(p, used) { assertEquals(one.words(), (p.step.value as ComputerPairing.Step.Words).words); one.intends("yes") } is ComputerPairing.Step.Connected)
        val id = store.book.computers.single().id; says("three words and a yes")
        val before = File(folder, "known.json").readBytes(); val key = store.key(id)

        // A code works once, and not for ever.
        val still = pairing(); still.run(used); assertEquals("the page asks nobody again", ComputerPairing.Step.Hold(), still.step.value)
        assertEquals(NotConnected.UsedByAnother, (lines.meet(used) as? ComputerMeeting.Answer.Not)?.why); says("a code that was used")
        // Real codes run out by the real clock, so an old one is played by one that was taken back: the computer does not tell the two apart.
        val old = one.square(); one.intends("back"); not(old).let { says("a code that is over: $it"); assertEquals(NotConnected.CodeOver, it) }

        // Another key under the name of my computer, and the way to another computer.
        val mine = one.square(); val other = two.square()
        fun part(square: String, name: String) = Regex("(?<=[#&])$name=[^&]*").find(square)!!.value
        val forged = other.replace(part(other, "id"), part(mine, "id"))
        assertNotEquals(other, forged); assertEquals(NotConnected.Other, not(forged)); says("a stranger's key with my computer's id")
        one.intends("back"); two.intends("back")
        assertTrue(before.contentEquals(File(folder, "known.json").readBytes())); assertEquals(key, store.key(id))

        val desk = ComputerDesk(store, id, lines::line, now = ::now)
        val page = launch(Dispatchers.IO) { desk.watch() }
        suspend fun until(what: String, fits: (ComputerDesk.View) -> Boolean) { try { withTimeout(60_000) { desk.view.first(fits) } } catch (e: kotlinx.coroutines.TimeoutCancellationException) { throw AssertionError("$what: ${desk.view.value.reach} ${desk.view.value.computer?.access} ${desk.view.value.key}", e) }; says(what) }
        val here = { v: ComputerDesk.View -> v.reach == ComputerDesk.Reach.Here && v.computer?.access == ComputerStanding.In && v.folders != null }
        until("the page hears the computer", here)

        // Nothing of an AI, because nobody has chosen this computer for it.
        assertTrue("${desk.view.value.can}", ComputerCan.Folders in desk.view.value.can && desk.view.value.can.none { it == ComputerCan.Chat || it == ComputerCan.Services })
        val phone = one.phones.single()
        // A folder is added at the computer, and the phone is asked nothing about it.
        one.intends("addFolder", ""","phone":$phone"""); one.confirms()
        until("a folder that was chosen there") { v -> v.computer?.state?.let { assertTrue("${it.asks}", it.asks.isEmpty()) }; v.folders?.isNotEmpty() == true }
        val shared = desk.view.value.folders!!.last()
        val list = desk.list(shared.id, "") as ComputerDesk.Said.Page
        assertTrue("$list", list.items.isNotEmpty()); says("a look into a folder: ${list.items.size}")

        // A file of the folder, over the same line.
        val file = list.items.first { it.files == null && it.bytes in 1..5_000_000 }
        val parcel = (desk.open(shared.id, file.path) as ComputerDesk.Said.Ready).parcel; var bytes = 0L
        assertEquals(ComputerDesk.Said.Done, desk.bytes(parcel.parcel, 0) { bytes += it.size }); assertEquals(parcel.bytes, bytes); says("a file of $bytes bytes")

        // A pause of the computer, and then one for this phone, both with a file on its way. What is listed and what came of the file stay, and
        // what was refused comes once after it.
        one.files("fileIsAdded", ""","phone":$phone,"folder":"own","path":"Film.mp4","bytes":3000000""")
        val large = (desk.list("own", "") as ComputerDesk.Said.Page).items.first { it.name == "Film.mp4" }; assertEquals(3_000_000L, large.bytes)
        suspend fun pauses(what: String, begins: suspend () -> Unit, isOver: suspend () -> Unit) {
            val listing = ComputerListing { path, find, after -> desk.list("own", path, find, after) }
            listing.look("", ""); val shown = listing.shown.value.items
            val place = File(folder, "fetch"); var opened = 0
            val fetch = ComputerFetch(large, { opened++; desk.open("own", large.path) }, desk::bytes, desk::have, place, { Long.MAX_VALUE / 2 }, { false }, paused = desk::paused)
            one.holds(true); val going = async(Dispatchers.IO) { fetch.go() }; one.isAtAFile(); assertTrue("${fetch.step.value}", fetch.step.value is ComputerFetch.Step.Going)
            begins(); going.await(); one.holds(false)
            val why = ((fetch.step.value as? ComputerFetch.Step.Not)?.why as? ComputerFetch.Why.There)?.said
            assertTrue("$what: ${fetch.step.value}", why is ComputerDesk.Said.Paused); val part = File(place, "part").length(); assertTrue("$part of ${large.bytes} bytes stay", part in 1 until large.bytes)
            listing.look("", ""); assertTrue("${listing.shown.value.said}", listing.shown.value.said is ComputerDesk.Said.Paused); assertEquals(shown, listing.shown.value.items)
            assertTrue(desk.open("own", large.path) is ComputerDesk.Said.Paused)
            assertTrue("$what: the page says it", desk.view.value.standing(true, now()) is Standing.Paused); assertEquals(1, opened)
            isOver(); until("$what is over") { it.pause(now()) == null }
            fetch.back(); fetch.back(); listing.goesOn(); listing.goesOn()
            assertEquals("$what", large.bytes, (fetch.step.value as? ComputerFetch.Step.Here)?.bytes); assertEquals("it goes on from there", 1, opened)
            assertTrue(listing.shown.value.said is ComputerDesk.Said.Page); fetch.close(); says("$what, with a file of ${large.bytes} bytes on its way")
        }
        pauses("a pause of the computer", { one.intends("pause", ""","length":"hour"""") }) { one.intends("goOn") }
        val calls = lines.line(id, (key as Opened.Text).plain)!!
        suspend fun forMe(on: Boolean) { assertEquals(ComputerCallResult.Done, calls.call(3, ComputerCall.PauseForMe(ComputerCallPauseForMeInner(on)), java.util.UUID.randomUUID().toString())) }
        pauses("a pause for this phone", { forMe(true) }) { forMe(false) }

        // The line breaks in the middle, and comes back by itself.
        one.happens("lineBreaks"); until("the line is lost") { it.reach == ComputerDesk.Reach.NotHere }
        assertEquals(ComputerDesk.Said.NotReached, desk.list(shared.id, ""))
        one.happens("lineIsBack"); until("and is back", here)

        // Away and back.
        page.cancel(); page.join(); lines.away(); delay(500); lines.front()
        val again = launch(Dispatchers.IO) { desk.watch() }
        assertTrue(desk.list(shared.id, "") is ComputerDesk.Said.Page); until("the app was away", here)

        // So much at once as an app never asks. Each gets its answer, and nobody is removed.
        val line = lines.line(id, (key as Opened.Text).plain)!!
        val asked = withTimeout(120_000) { List(700) { async(Dispatchers.IO) { runCatching { line.state(3) }.exceptionOrNull() } }.awaitAll() }
        says("700 questions at once: ${asked.count { it == null }} answers")
        assertEquals(KeyIs.There, store.keyIs(id)); assertEquals(ComputerStanding.In, store.book[id]!!.access)
        until("and after them", here)

        one.happens("restart"); until("the restart") { it.reach == ComputerDesk.Reach.NotHere }
        until("after its restart", here)

        // A service answers there. Its name comes before the question, and nothing is sent without it.
        one.addsAService(); until("a service that answers") { v -> v.computer?.let(WhoAnswers::of) is WhoAnswers.NotSeen }
        val question = Json.parseToJsonElement("""{"stream":true,"messages":[{"role":"user","content":"Hello"}]}""").jsonObject
        suspend fun asks(request: String, by: ComputerDesk = desk, took: (Int) -> Unit = {}) = by.ask(request, question) { took(it.size) }
        val service = (asks("q-1") { throw AssertionError("an answer to nothing") } as Asked.NotSeen).by.also { assertTrue(it.mayRefuse) }.service
        says("before the question: ${ComputerWords.answers(service, desk.view.value.computer!!.name)}"); val (number, model) = service.service to "service/${service.service}"
        desk.sees(number); var got = 0; assertEquals(Asked.Whole, asks("q-1") { got += it }); assertTrue(got > 100); says("$model answered with $got bytes")
        assertEquals("a kept answer is not asked twice", ComputerWhy.Expired, (asks("q-1") as? Asked.Not)?.refusal?.why)

        // "Not this one", and back.
        assertEquals(ComputerDesk.Said.Done, desk.use(number, yes = false)); assertEquals(listOf(number), desk.view.value.refused.map { it.service })
        val instead = WhoAnswers.of(desk.view.value.computer!!); assertNotEquals(WhoAnswers.Known(model), instead); says("not this one: $instead")
        assertEquals(ComputerDesk.Said.Done, desk.use(number, yes = true)); assertEquals(WhoAnswers.Known(model), WhoAnswers.of(desk.view.value.computer!!)); says("and taken back")

        // It is removed there while it answers, and then this phone asks with what it knew before.
        val knew = ComputerDesk(store, id, lines::line, now = ::now); assertEquals(WhoAnswers.Known(model), WhoAnswers.of(knew.view.value.computer!!))
        one.holds(true); val first = CompletableDeferred<Unit>(); val under = async(Dispatchers.IO) { asks("q-2") { first.complete(Unit) } }
        // It says no word before the end, so there is nothing to begin with when its service goes.
        val wordless = async(Dispatchers.IO) { desk.ask("q-4", JsonObject(question + ("stream" to JsonPrimitive(false)))) {} }
        withTimeout(60_000) { first.await(); while (withTimeoutOrNull(1_000) { runCatching { calls.question(3, "q-4", null, 0) {} } } != null) delay(50) }; one.intends("removeService", ""","service":$number"""); one.intends("yes")
        val (begun, ended) = withTimeout(60_000) { under.await() to wordless.await() }; one.holds(false)
        assertEquals("$begun", ComputerWhy.Failed, (begun as? Asked.Not)?.refusal?.why)
        assertEquals("$ended", ComputerWhy.ServiceEnded, (ended as? Asked.Not)?.refusal?.why); says(ComputerPageWords.notAnswered(ended as Asked.Not, "Home computer", now()).title)
        assertEquals(WhoAnswers.Known(model), WhoAnswers.of(knew.view.value.computer!!)); val then = asks("q-3", knew)
        assertNotEquals("the state is a new one", WhoAnswers.Known(model), WhoAnswers.of(knew.view.value.computer!!)); says("a question for one that is gone: $then")

        // "All my files" is off until somebody there switches it on, and then works at once. Until then the computer looks only into the folders of
        // this phone, which hold no such file.
        val pair = java.security.KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair(); val code = java.util.Base64.getEncoder()
        val hand = object : PickKey {
            override suspend fun public(computer: ComputerId) = code.encodeToString(pair.public.encoded)
            override suspend fun kept(computer: ComputerId) = PickKey.Kept(public(computer))
            override suspend fun sign(text: String, computer: ComputerId, reads: ComputerPageWords.Line) = code.encodeToString(java.security.Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(text.toByteArray()); sign() })
        }
        assertEquals(false, desk.view.value.allFiles); assertEquals(emptyList<ComputerFoundFile>(), (desk.find("contract", hand.public(id)) as ComputerDesk.Said.Found).found.files)
        one.intends("setFetch", ""","phone":$phone,"on":true"""); one.intends("yes"); one.intends("no"); until("all my files is on") { it.allFiles == true }
        val found = (desk.find("contract", hand.public(id)) as ComputerDesk.Said.Found).found; says("found: ${found.files.map(ComputerPageWords::detail)}"); val one1 = found.files.first()
        // The app starts anew and says what it can use. That replaces the key there, so it brings the same one, and the pick goes on.
        val read = kotlinx.coroutines.CompletableDeferred<Unit>()
        val anew = ComputerDesk(store, id, lines::line, hasKey = { read.complete(Unit); hand.kept(id) }, now = ::now); anew.refresh()
        // One more round, which ends after that word has arrived.
        withTimeout(20_000) { read.await() }; anew.refresh()
        // Its words send the person back to search again, which also tells the computer the key of now.
        assertEquals("a proof for another one", ComputerDesk.Said.TooOld, desk.take(found.list, one1.file, hand.sign(ContractRules.pickText(id, found.list, found.files[1].file)!!, id, ComputerPageWords.Line(""))))
        val any = ComputerFetch.of(ctx, desk, id, "contract", found.list, one1, hand, "Home computer"); any.go()
        assertEquals("${any.step.value}", one1.bytes, (any.step.value as? ComputerFetch.Step.Here)?.bytes); any.close(); says("a file from anywhere: ${one1.bytes} bytes")
        one.intends("setFetch", ""","phone":$phone,"on":false"""); until("all my files is off") { it.allFiles == false }

        // A second computer.
        val second = connects(two); assertNotEquals(id, second); assertEquals(2, store.book.computers.size)
        val other2 = ComputerDesk(store, second, lines::line, now = ::now); other2.refresh()
        assertEquals(ComputerDesk.Reach.Here, other2.view.value.reach); assertEquals(ComputerDesk.Reach.Here, desk.view.value.reach); says("two computers")

        // Taken out, put back with the same key, and deleted for good.
        one.intends("removePhone", ""","phone":$phone"""); one.intends("yes")
        until("taken out") { it.computer?.access is ComputerStanding.Removed }; assertEquals(KeyIs.There, store.keyIs(id))
        one.intends("putBack", ""","phone":$phone"""); desk.wake(); until("put back", here)
        one.intends("removePhone", ""","phone":$phone"""); one.intends("yes"); until("taken out again") { it.computer?.access is ComputerStanding.Removed }
        one.intends("deleteNow", ""","phone":$phone"""); soon { runBlocking { desk.refresh() }; Unit.takeIf { store.keyIs(id) == KeyIs.Gone } }; again.join(); says("deleted there: the key is gone")
        assertEquals(KeyIs.There, store.keyIs(second))

        // Set up anew: the computer takes leave of its phones. The pretend one keeps its key, so it is the same one when it comes back.
        two.happens("lineStands", ""","trouble":"damaged""""); two.intends("setUpLineAnew"); two.intends("yes")
        withTimeout(60_000) { while (true) { other2.refresh(); if (store.keyIs(second) == KeyIs.Gone) break; delay(200) } }
        says("set up anew: ${other2.view.value.standing(true, now())}"); assertEquals(2, store.book.computers.size)
        // It knew a phone before, so somebody there also says whose this one is.
        assertEquals(second, connects(two, old = true)); assertEquals(KeyIs.There, store.keyIs(second)); assertEquals(2, store.book.computers.size); says("and connected again")
        for (c in store.book.computers.map { it.id }) ComputerDesk(store, c, lines::line, now = ::now).disconnect()
        assertTrue(store.book.computers.isEmpty())
    }

    private companion object {
        suspend fun <T : Any> soon(look: () -> T?): T = withTimeout(60_000) { var it = look(); while (it == null) { delay(100); it = look() }; it }
    }
}
