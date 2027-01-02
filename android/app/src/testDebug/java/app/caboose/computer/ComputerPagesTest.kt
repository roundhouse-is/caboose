package app.caboose.computer

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onChildren
import androidx.test.core.app.ApplicationProvider
import app.caboose.data.SecretBox
import app.caboose.mail.PlainBox
import app.caboose.ui.CabooseTheme
import app.caboose.ui.ComputerPages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** From the scanned code to the folders, over the real store, with the pretend computers of a debug build. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ComputerPagesTest {
    @get:Rule val dir = TemporaryFolder()
    @get:Rule val page = createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val store by lazy { ComputerStore(dir.root, PlainBox()) }
    private val told = mutableListOf<ComputerCall>()
    @After fun off() { ComputerBuild.given(ctx, "") }

    private fun line(pretend: PretendComputers) = { id: ComputerId, _: String ->
        val real = pretend.line(id)
        object : ComputerLine by real, ComputerChanges by (real as ComputerChanges) {
            override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? { told += call; return real.call(contract, call, id) }
        }
    }
    private fun pairing(pretend: PretendComputers) = ComputerPairing(store, pretend, line(pretend), { NOW }) { f -> runBlocking { f() } }
    private fun desk(pretend: PretendComputers, id: ComputerId = PretendComputers.FIRST) = ComputerDesk(store, id, line(pretend)) { NOW }

    /** Scans, waits for the words, and lets somebody at the computer say yes. */
    private suspend fun scan(pretend: PretendComputers, p: ComputerPairing = pairing(pretend)): Pair<ComputerPairing.Step.Words?, ComputerPairing.Step> = withTimeout(10_000) {
        val run = async(Dispatchers.Default) { p.run(pretend.code) }
        val words = p.step.first { it !is ComputerPairing.Step.Hold && it != ComputerPairing.Step.Asking } as? ComputerPairing.Step.Words
        if (words != null) pretend.yes()
        run.await()
        words to p.step.value
    }

    @Test fun aScannedCodeConnectsOnlyAfterTheYesThere() = runBlocking {
        val pretend = PretendComputers(""); val p = pairing(pretend)
        val run = launch(Dispatchers.Default) { p.run(pretend.code) }
        val words = withTimeout(10_000) { p.step.first { it is ComputerPairing.Step.Words } } as ComputerPairing.Step.Words
        assertEquals(listOf("maple", "river", "lantern"), words.words); assertNull(words.replaces)
        assertTrue("connected before the yes", store.book.computers.isEmpty())
        pretend.yes(); run.join()
        assertEquals(ComputerPairing.Step.Connected(PretendComputers.FIRST, null), p.step.value)
        assertEquals(listOf(PretendComputers.FIRST), ComputerStore(dir.root, PlainBox()).book.computers.map { it.id })
    }

    @Test fun eachReasonIsSaidAndNothingIsKept() = runBlocking {
        for ((word, why) in mapOf("used" to NotConnected.UsedByAnother, "over" to NotConnected.CodeOver, "nobody" to NotConnected.NoSuchComputer, "clock" to NotConnected.NotChecked,
            "tries" to NotConnected.TooManyTries, "failed" to NotConnected.Other, "notin" to NotConnected.NotLetIn, "stranger" to NotConnected.Other, "no" to NotConnected.SaidNo, "lost" to NotConnected.BrokeOff, "early" to NotConnected.Lost, "old" to NotConnected.UpdateComputer, "new" to NotConnected.UpdatePhone)) {
            val pretend = PretendComputers(word); val p = pairing(pretend)
            assertEquals(word, why, (scan(pretend, p).second as ComputerPairing.Step.Not).why)
            assertTrue(word, store.book.computers.isEmpty() && store.book.met.isEmpty())
            p.again(); assertEquals(ComputerPairing.Step.Hold(), p.step.value)
        }
    }

    /** Somebody else may have been faster, so whatever is no clear answer after the words sends the person to the computer. */
    @Test fun whatBreaksOffAfterTheWordsSendsThePersonToTheComputer() = runBlocking {
        val ends = listOf<suspend () -> ComputerHello?>({ null }, { throw java.io.IOException("cut") }, { throw ComputerTooMuch() }, { throw ComputerNotVerified() })
        for (end in ends) {
            val real = PretendComputers("")
            val odd = object : ComputerMeeting { override suspend fun meet(code: String) = (real.meet(code) as ComputerMeeting.Answer.Met).let { m -> ComputerMeeting.Answer.Met(m.id, m.key, m.name, m.words) { m.said(); end() } } }
            val p = ComputerPairing(store, odd, line(real), { NOW }) { f -> runBlocking { f() } }
            assertEquals(NotConnected.BrokeOff, (scan(real, p).second as ComputerPairing.Step.Not).why)
            assertTrue(store.book.met.isEmpty() && store.book.computers.isEmpty()); assertEquals(ComputerCall.Disconnect, told.last())
        }
    }

    /** The square of before may still be in view of the camera, such as after Disconnect. Asking with it again tells the computer that somebody else has it. */
    @Test fun aSquareThatLedToAComputerIsNotReadTwice() = runBlocking {
        val cases = Json.parseToJsonElement(javaClass.getResource("/computer/pages.json")!!.readText()).jsonObject.getValue("sameSquare").jsonArray.map { it.jsonObject }
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val real = PretendComputers(c.getValue("computer").jsonPrimitive.content); val square = real.code; var asked = 0; val most = c.getValue("asked").jsonPrimitive.int
            val counted = object : ComputerMeeting { override suspend fun meet(code: String): ComputerMeeting.Answer { asked++; return real.meet(code) } }
            fun page() = ComputerPairing(store, counted, line(real), { NOW }) { f -> runBlocking { f() } }
            val first = page(); scan(real, first); first.again()
            for (p in listOf(first, page())) if (p.step.value is ComputerPairing.Step.Hold && asked < 2) {
                withTimeout(10_000) { p.run(square) }
                assertEquals("$c", most, asked); assertEquals("$c", most == 1, p.step.value == ComputerPairing.Step.Hold())
            }
            if (most == 1) { assertNotEquals(square, real.code); scan(real, page()); assertEquals("a new square", 2, asked) }
        }
    }

    @Test fun anotherCodeKeepsTheCameraOpen() = runBlocking {
        val p = pairing(PretendComputers(""))
        p.run("https://example.org/menu"); assertEquals(ComputerPairing.Step.Hold(other = true), p.step.value)
        p.run("https://caboose.example/connect#v=2"); assertEquals(ComputerPairing.Step.Not(NotConnected.UpdatePhone), p.step.value)
    }

    @Test fun leavingThePageEndsItHereAndThere() = runBlocking {
        val pretend = PretendComputers(""); val p = pairing(pretend)
        val run = CoroutineScope(Dispatchers.Default).launch { p.run(pretend.code) }
        withTimeout(10_000) { p.step.first { it is ComputerPairing.Step.Words } }
        run.cancel(); run.join()
        assertTrue(store.book.met.isEmpty() && store.book.computers.isEmpty())
        assertEquals(listOf<ComputerCall>(ComputerCall.Disconnect), told)
    }

    /** The answer to the code comes at the very moment in which the page is left. The computer would go on asking whether the words fit. */
    @Test fun leavingJustAsTheComputerAnswersEndsItThereToo() = runBlocking {
        val real = PretendComputers(""); val run = CompletableDeferred<Job>()
        val odd = object : ComputerMeeting { override suspend fun meet(code: String) = real.meet(code).also { run.await().cancel() } }
        val p = ComputerPairing(store, odd, line(real), { NOW }) { f -> runBlocking { f() } }
        val job = CoroutineScope(Dispatchers.Default).launch { p.run(real.code) }; run.complete(job); job.join()
        assertEquals(ComputerPairing.Step.Asking, p.step.value); assertEquals(listOf<ComputerCall>(ComputerCall.Disconnect), told)
        assertTrue(store.book.met.isEmpty() && store.book.computers.isEmpty())
    }

    /** A computer that takes the code and then says nothing, and one that does not hear the goodbye. */
    @Test fun aPairingWaitsForNobodyForever() = runBlocking {
        withTimeout(10_000) {
            val silent = object : ComputerMeeting { override suspend fun meet(code: String): ComputerMeeting.Answer = CompletableDeferred<ComputerMeeting.Answer>().await() }
            val one = ComputerPairing(store, silent, { _, _ -> null }, { NOW }, bound = 50.milliseconds) { }
            one.run(PretendComputers("").code); assertEquals(NotConnected.Lost, (one.step.value as ComputerPairing.Step.Not).why)
            val pretend = PretendComputers("lost"); val asked = CompletableDeferred<Unit>()
            val deaf = object : ComputerLine by pretend.line(PretendComputers.FIRST) { override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? { asked.complete(Unit); return CompletableDeferred<ComputerCallResult>().await() } }
            val two = ComputerPairing(store, pretend, { _, _ -> deaf }, { NOW }, bound = 50.milliseconds) { f -> runBlocking { f() } }
            assertEquals(NotConnected.BrokeOff, (scan(pretend, two).second as ComputerPairing.Step.Not).why); assertTrue(asked.isCompleted)
        }
    }

    @Test fun wordsAreAStrangersText() = runBlocking {
        val odd = object : ComputerMeeting {
            override suspend fun meet(code: String) = ComputerMeeting.Answer.Met("pretend-1", "key", "Stu‮dio\n" + "x".repeat(200), listOf("ma\u0000ple", "river\nriver", "l".repeat(90))) { CompletableDeferred<ComputerHello?>().await() }
        }
        val p = ComputerPairing(store, odd, { _, _ -> null }, { NOW }) {}
        val run = launch(Dispatchers.Default) { p.run(PretendComputers("").code) }
        val words = withTimeout(10_000) { p.step.first { it is ComputerPairing.Step.Words } } as ComputerPairing.Step.Words
        run.cancel()
        assertEquals("maple", words.words[0]); assertEquals("river river", words.words[1]); assertEquals(24, words.words[2].length)
        assertTrue(words.name!!.startsWith("Studio x")); assertEquals(80, words.name!!.length)
    }

    @Test fun theSameComputerAgainIsReplacedAndAnotherIsAdded() = runBlocking {
        val pretend = PretendComputers("")
        scan(pretend); assertEquals("Home computer", scan(pretend).first!!.replaces); assertEquals(1, store.book.computers.size)
        val second = PretendComputers("second+named")
        assertNull(scan(second).first!!.replaces)
        assertEquals(listOf("Home computer", "Studio"), ComputerPageWords.names(store.book.computers))
    }

    @Test fun itsFoldersAreSeenAndOneThatIsAwayKeepsItsPlace() = runBlocking {
        val pretend = PretendComputers("folderaway"); scan(pretend)
        val desk = desk(pretend); assertNull("not asked is not empty", desk.view.value.folders)
        desk.refresh()
        val folders = desk.view.value.folders!!
        assertEquals(listOf("Photos 2026", "Holiday slides", "Tax and insurance papers of the whole family"), folders.map { it.name })
        assertEquals(listOf(null, folders[1].away, null), folders.map { it.away }); assertNotNull(folders[1].away)
        assertTrue(desk.list("f-2", "") is ComputerDesk.Said.FolderAway)
        assertEquals(ComputerDesk.Said.Done, desk.remove("f-2"))
        assertEquals(listOf("f-1", "f-3"), desk.view.value.folders!!.map { it.id })
    }

    @Test fun aServiceThatThisPhoneRefusedCanBeTakenBack() = runBlocking {
        val pretend = PretendComputers("refused"); scan(pretend); val desk = desk(pretend); desk.refresh()
        assertEquals(listOf("This phone does not use Fernwood AI."), desk.view.value.refused.map(ComputerWords::refused))
        assertEquals(ComputerDesk.Said.Done, desk.use("4", yes = true)); assertEquals(emptyList<ComputerService>(), desk.view.value.refused)
    }

    /** Pulled out since the last look: the computer says it to the call, and nothing else that fails is taken for it. */
    @Test fun aFolderThatWentAwayIsSaidByTheCall() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); var why = ComputerWhy.FolderAway
        val odd = { id: ComputerId, _: String -> object : ComputerLine by pretend.line(id) { override suspend fun call(contract: Int, call: ComputerCall, id: String) = ComputerCallResult.Fault(ComputerFault(why)) } }
        val desk = ComputerDesk(store, PretendComputers.FIRST, odd) { NOW }
        desk.refresh(); assertEquals(listOf(null, null, null), desk.view.value.folders!!.map { it.away })
        assertEquals(ComputerDesk.Said.FolderAway(null), desk.list("f-2", ""))
        pretend.set("folderaway"); desk.refresh(); val since = desk.view.value.folders!![1].away!!.since; assertNotNull(since)
        assertEquals(ComputerDesk.Said.FolderAway(since), desk.list("f-2", ""))
        why = ComputerWhy.Failed; assertEquals(ComputerDesk.Said.Failed, desk.list("f-2", ""))
    }

    @Test fun whatWasSaidLastStaysWhenTheComputerIsAway() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend); desk.refresh()
        pretend.set("off"); desk.refresh()
        assertEquals(3, desk.view.value.folders!!.size)
        assertEquals(Standing.Away(NOW), desk.view.value.standing(true, NOW))
        assertEquals(ComputerDesk.Said.NotReached, desk.remove("f-1")); assertEquals(3, desk.view.value.folders!!.size)
        assertEquals(ComputerDesk.Said.NotReached, desk.list("f-1", ""))
        pretend.set("later"); assertEquals(ComputerDesk.Said.Later(240), desk.list("f-1", "")); assertEquals(ComputerDesk.Said.Later(240), desk.remove("f-1"))
        assertEquals(3, desk.view.value.folders!!.size)
        pretend.set("removed"); desk.refresh(); assertTrue(desk.view.value.standing(true, NOW) is Standing.Removed)
    }

    /** A stranger or a wrong clock is never taken for a removal, and it is well again without a new pairing. */
    @Test fun oneThatIsNotCheckedIsNotRemoved() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend); desk.refresh()
        pretend.set("clock"); desk.refresh()
        assertEquals(ComputerDesk.Reach.NotChecked, desk.view.value.reach); assertEquals(3, desk.view.value.folders!!.size)
        assertNull(ComputerPageWords.gone(desk.view.value.standing(true, NOW)!!, "Studio", NOW))
        assertEquals(ComputerPageWords.Line("Studio could not be checked.", "A clock may be wrong, or another computer answered. Check that the time is right on both. This phone keeps trying."),
            ComputerPageWords.said(desk.list("f-1", ""), "Studio", NOW))
        pretend.set(""); desk.refresh(); assertEquals(Standing.Ready, desk.view.value.standing(true, NOW)!!.worker)
    }

    /** It may have a new key. Then only a new code helps, and that is offered when trying does not. */
    @Test fun aNewCodeIsOfferedAfterTheThirdTryByHand() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend); desk.refresh()
        pretend.set("clock"); repeat(5) { desk.refresh() }; repeat(2) { desk.refresh(byHand = true) }
        assertFalse("before the third try", desk.view.value.anew)
        desk.refresh(byHand = true); assertTrue(desk.view.value.anew)
        pretend.set("off"); desk.refresh(); assertFalse(desk.view.value.anew)
        pretend.set(""); desk.refresh(); pretend.set("clock"); desk.refresh(byHand = true); assertFalse("it was well in between", desk.view.value.anew)
    }

    @Test fun aNewCodeIsOfferedWhenItGoesOnForMoreThanADay() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); pretend.set("clock"); var now = NOW
        fun desk() = ComputerDesk(ComputerStore(dir.root, PlainBox()), PretendComputers.FIRST, line(pretend)) { now }
        desk().let { it.refresh(); assertFalse(it.view.value.anew) }
        now += Since.DAY; desk().let { it.refresh(); assertFalse(it.view.value.anew) }
        now += 1; desk().let { it.refresh(); assertTrue("also after the app was closed", it.view.value.anew) }
        pretend.set(""); desk().let { it.refresh(); assertFalse(it.view.value.anew) }
        pretend.set("clock"); desk().let { it.refresh(); assertFalse("it counts anew", it.view.value.anew) }
    }

    @Test fun theOldKeyGoesOnlyWhenTheNewConnectionStands() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val old = store.key(PretendComputers.FIRST)
        pretend.set("clock"); val desk = desk(pretend); repeat(3) { desk.refresh(byHand = true) }; assertEquals(old, store.key(PretendComputers.FIRST))
        for (word in listOf("no", "lost", "notin")) { pretend.set(word); scan(pretend); assertEquals(word, old, store.key(PretendComputers.FIRST)); assertEquals(1, store.book.computers.size) }
        pretend.set(""); scan(pretend); assertNotEquals(old, store.key(PretendComputers.FIRST)); assertEquals(1, store.book.computers.size)
        desk.refresh(); assertFalse(desk.view.value.anew); assertEquals(Standing.Ready, desk.view.value.standing(true, NOW)!!.worker)
    }

    /** The line opens again after a removal, and the greeting is looked at each time. */
    @Test fun aRemovalIsSaidAndEndsWhenSomebodyThereTakesItBack() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend)
        repeat(2) {
            pretend.set("removed"); desk.refresh()
            assertTrue(ComputerPageWords.gone(desk.view.value.standing(true, NOW)!!, "Studio", NOW)!!.title.startsWith("This phone was removed at Studio."))
            pretend.set(""); desk.refresh(); assertEquals(Standing.Ready, desk.view.value.standing(true, NOW)!!.worker)
        }
    }

    /** An AI that is on again is no news. A state from before the news cannot say that. */
    @Test fun whatIsOverIsNoNews() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); desk(pretend).refresh(); val book = store.book
        fun heard(n: Long) = book.hears(PretendComputers.FIRST, ComputerLive.News(ComputerNumbered(n = n, at = NOW, news = ComputerNews.SwitchedOff(ComputerNewsSwitchedOffInner()))), NOW).news?.n
        assertNull(heard(1)); assertEquals(2L, heard(2))
    }

    /** The computer cannot call a phone, so the phone looks when it comes to the front: put back there, it is connected without a code. */
    @Test fun aPhoneThatWasPutBackIsConnectedWhenTheAppComesToTheFront() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); pretend.set("second"); scan(pretend)
        val desks = store.book.computers.associate { it.id to desk(pretend, it.id) }; assertEquals(2, desks.size)
        pretend.set("removed"); ComputerDesk.wake(store, desks::getValue)
        for (d in desks.values) assertTrue(d.view.value.standing(true, NOW) is Standing.Removed)
        val key = store.key(PretendComputers.FIRST)
        pretend.set(""); ComputerDesk.wake(store, desks::getValue)
        for (d in desks.values) assertEquals(Standing.Ready, d.view.value.standing(true, NOW)!!.worker)
        assertEquals(key, store.key(PretendComputers.FIRST)); assertTrue(store.book.met.isEmpty())
    }

    /** One occasion asks once: not while an answer is awaited, also not from a page that opens meanwhile, and not when it is connected. */
    @Test fun comingToTheFrontAsksOnce() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val real = pretend.line(PretendComputers.FIRST)
        val asked = MutableStateFlow(0); val go = CompletableDeferred<Unit>()
        val slow = object : ComputerLine by real { override suspend fun hello(): ComputerHello? { asked.update { it + 1 }; go.await(); return real.hello() } }
        val desk = ComputerDesk(store, PretendComputers.FIRST, { _, _ -> slow }) { NOW }
        val first = launch { desk.wake() }
        withTimeout(10_000) { asked.first { it == 1 } }
        desk.wake(); val page = launch(start = CoroutineStart.UNDISPATCHED) { desk.watch() }
        go.complete(Unit); first.join(); page.join()
        assertEquals(1, asked.value); assertEquals(Standing.Ready, desk.view.value.standing(true, NOW)!!.worker)
        desk.wake(); assertEquals(1, asked.value)
    }

    /** The page sees that nobody asks, and before it asks itself, the app at the front has asked. */
    @Test fun aPageThatOpensAsTheAppComesToTheFrontDoesNotAskAgain() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val real = pretend.line(PretendComputers.FIRST)
        val asked = MutableStateFlow(0); val opens = CompletableDeferred<Unit>(); val go = CompletableDeferred<Unit>()
        val counted = object : ComputerLine by real { override suspend fun hello(): ComputerHello? { asked.update { it + 1 }; return real.hello() } }
        val desk = ComputerDesk(store, PretendComputers.FIRST, { _, _ -> if (opens.complete(Unit)) runBlocking { go.await() }; counted }) { NOW }
        val page = launch { desk.watch() }
        try { withTimeout(10_000) { opens.await() }; desk.wake() } finally { go.complete(Unit) }
        page.join()
        assertEquals(1, asked.value); assertEquals(Standing.Ready, desk.view.value.standing(true, NOW)!!.worker)
    }

    /** The clock of this phone can be wrong, so neither a date that is over nor an `unknown` takes the key. */
    @Test fun aRemovalNeverTakesTheKey() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); pretend.set("removed"); desk(pretend).refresh()
        val after = NOW + 7 * 24 * 3600; val later = ComputerDesk(store, PretendComputers.FIRST, line(pretend)) { after }
        for (word in listOf("off", "unknown")) {
            pretend.set(word); later.refresh(); ComputerStore(dir.root, PlainBox()).tidy(after)
            assertEquals(word, KeyIs.There, ComputerStore(dir.root, PlainBox()).keyIs(PretendComputers.FIRST))
            assertEquals(word, Standing.Removed(null), later.view.value.standing(true, after))
        }
        pretend.set(""); later.refresh(); assertEquals(Standing.Ready, later.view.value.standing(true, after)!!.worker)
    }

    /** One that answers under another name is not the computer, and the page says that it could not be checked. */
    @Test fun anAnswerUnderAnotherNameIsSaid() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); pretend.set("stranger"); val desk = desk(pretend); desk.refresh()
        assertEquals(ComputerDesk.Reach.NotChecked, desk.view.value.reach); assertEquals(KeyIs.There, desk.view.value.key)
    }

    @Test fun aRevokedKeyIsForgottenAndTooMuchIsNoRemoval() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend); desk.refresh()
        pretend.set("full"); desk.refresh()
        assertEquals(ComputerDesk.Reach.Later, desk.view.value.reach); assertEquals(KeyIs.There, desk.view.value.key)
        assertEquals(ComputerDesk.Said.Later(null), desk.list("f-1", ""))
        assertNull(ComputerPageWords.gone(desk.view.value.standing(true, NOW)!!, "Studio", NOW))
        pretend.set("revoked"); desk.refresh()
        assertEquals(Standing.Removed(null), desk.view.value.standing(true, NOW)); assertEquals(KeyIs.Gone, store.keyIs(PretendComputers.FIRST))
    }

    /** Only the computer can say no. When this phone does not take its answer, that is a fault of its own. */
    @Test fun whatThisPhoneRefusesIsNobodysNo() = runBlocking {
        for (answer in listOf<(ComputerHello) -> ComputerHello>({ it.copy(computer = "somebody-else") }, { it.copy(standing = ComputerStanding.Waiting) })) {
            val real = PretendComputers("")
            val odd = object : ComputerMeeting { override suspend fun meet(code: String) = (real.meet(code) as ComputerMeeting.Answer.Met).let { m -> ComputerMeeting.Answer.Met(m.id, m.key, m.name, m.words) { m.said()?.let(answer) } } }
            val p = ComputerPairing(store, odd, line(real), { NOW }) { f -> runBlocking { f() } }
            assertEquals(NotConnected.Other, (scan(real, p).second as ComputerPairing.Step.Not).why)
            assertTrue(store.book.met.isEmpty() && store.book.computers.isEmpty()); assertEquals(ComputerCall.Disconnect, told.last())
        }
    }

    @Test fun aLookIntoAFolderGoesOnPageByPage() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend)
        val top = desk.list("f-1", "") as ComputerDesk.Said.Page
        val into = top.items.first { it.files != null }
        val one = desk.list("f-1", into.path) as ComputerDesk.Said.Page; assertEquals(50, one.items.size)
        val two = desk.list("f-1", into.path, after = one.more) as ComputerDesk.Said.Page; assertEquals(10, two.items.size); assertNull(two.more)
        assertEquals(1, (desk.list("f-1", into.path, find = "Picture 42") as ComputerDesk.Said.Page).items.size)
        pretend.set("notallowed"); assertEquals(ComputerDesk.Said.NotAllowed, desk.list("f-1", "")); assertEquals(ComputerDesk.Said.NotThere, desk.list("f-1", into.path))
    }

    @Test fun disconnectTakesAllAwayAndSaysWhetherTheComputerKnows() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); assertTrue(desk(pretend).disconnect())
        assertTrue(ComputerStore(dir.root, PlainBox()).book.computers.isEmpty())
        scan(pretend); pretend.set("off"); val desk = desk(pretend)
        assertFalse(desk.disconnect()); assertNull(desk.view.value.computer); assertTrue(store.book.computers.isEmpty())
    }

    /** The lines of [pretend], but for what [change] makes of each. */
    private fun odd(pretend: PretendComputers, bound: Duration = 30.seconds, now: () -> Long = { NOW }, change: (ComputerLine) -> ComputerLine) =
        ComputerDesk(store, PretendComputers.FIRST, { id, _ -> change(pretend.line(id)) }, bound, now = now)
    private fun fullDisk() = File(dir.root, "known.json.new").mkdirs()

    /** The page says which of the two, and the row that it does not go on like this. */
    @Test fun theRowSaysThatOneOfThemNeedsAnUpdate() = runBlocking {
        val said = Json.parseToJsonElement(javaClass.getResource("/computer/pages.json")!!.readText()).jsonObject.getValue("needsUpdate").jsonPrimitive.content
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend)
        fun row(network: Boolean = true) = ComputerPageWords.setting(desk.view.value, network, NOW)
        for (word in listOf("old", "new")) { pretend.set(word); desk.refresh(); assertEquals(word, ComputerWords.Setting(said, amber = true), row()) }
        assertEquals("Cannot be reached", row(network = false).value)
        pretend.set(""); desk.refresh(); assertEquals("Ready", row().value)
    }

    /** A full disk is said, and the computer is still there after it. */
    @Test fun aFullDiskIsNoCrashAndTakesNothingAway() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend); desk.refresh(); fullDisk()
        assertTrue(runCatching { desk.disconnect() }.exceptionOrNull() is IOException)
        assertNotNull(desk.view.value.computer); assertEquals(KeyIs.There, store.keyIs(PretendComputers.FIRST))
        pretend.set("revoked"); desk.refresh()
        assertEquals(ComputerDesk.Reach.Failed, desk.view.value.reach); assertEquals("Something went wrong", ComputerPageWords.setting(desk.view.value, true, NOW).value)
    }

    /** What is written down is connected, so the computer is not told that nothing came of it. */
    @Test fun leavingWhileTheYesIsWrittenKeepsBothSidesTheSame() = runBlocking {
        val pretend = PretendComputers(""); val run = CompletableDeferred<Job>()
        val box = object : SecretBox by PlainBox() { override fun seal(plain: String): String { runBlocking { run.await() }.cancel(); return PlainBox().seal(plain) } }
        val own = ComputerStore(dir.root, box); val p = ComputerPairing(own, pretend, line(pretend), { NOW }) { f -> runBlocking { f() } }
        val job = CoroutineScope(Dispatchers.Default).launch { p.run(pretend.code) }
        withTimeout(10_000) { p.step.first { it is ComputerPairing.Step.Words } }
        run.complete(job); pretend.yes(); job.join()
        assertTrue("it was not left", job.isCancelled)
        assertEquals(1, own.book.computers.size); assertEquals(emptyList<ComputerCall>(), told)
    }

    @Test fun leavingWhileItDisconnectsFinishesIt() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val asked = CompletableDeferred<Unit>(); val go = CompletableDeferred<Unit>()
        val desk = odd(pretend) { real -> object : ComputerLine by real { override suspend fun call(contract: Int, call: ComputerCall, id: String): ComputerCallResult? { asked.complete(Unit); go.await(); return real.call(contract, call, id) } } }
        val job = CoroutineScope(Dispatchers.Default).launch { desk.disconnect() }
        asked.await(); job.cancel(); go.complete(Unit); job.join()
        assertTrue(store.book.computers.isEmpty()); assertNull(desk.view.value.computer)
    }

    /** The page moved on before the answer came. */
    @Test fun anAnswerToAnEarlierLookIsDropped() = runBlocking {
        val answers = mutableMapOf<String, CompletableDeferred<ComputerDesk.Said>>()
        val listing = ComputerListing { path, find, after -> answers.getOrPut("$path|$find|$after") { CompletableDeferred() }.await() }
        fun page(name: String, more: String? = null) = ComputerDesk.Said.Page(listOf(ComputerItem(name, name, null, 1, NOW)), more)
        fun shows() = listing.shown.value.items?.map { it.name }
        fun answer(at: String, said: ComputerDesk.Said) { answers.getOrPut(at) { CompletableDeferred() }.complete(said) }
        answer("||null", page("a", "50")); listing.look("", ""); assertEquals(listOf("a"), shows())
        val more = launch(start = CoroutineStart.UNDISPATCHED) { listing.more() }; assertTrue(listing.shown.value.going)
        answer("sub||null", page("s")); listing.look("sub", ""); answer("||50", page("b")); more.join()
        assertEquals(listOf("s"), shows()); assertFalse(listing.shown.value.going)
        // The same words again are a new look too.
        val find = launch(start = CoroutineStart.UNDISPATCHED) { listing.look("", "x") }
        answer("|xy|null", page("xy")); listing.look("", "xy"); answer("|x|null", page("x")); find.join()
        assertEquals(listOf("xy"), shows())
        // A page more that fails takes nothing away, and it can be asked for again.
        listing.look("", ""); answers.remove("||50"); answer("||50", ComputerDesk.Said.NotReached); listing.more()
        assertEquals(listOf("a"), shows()); assertEquals("50", listing.shown.value.more); answers.remove("||50"); answer("||50", page("b")); listing.more(); assertEquals(listOf("a", "b"), shows())
    }

    @Test fun onlyAFolderOfThisPhoneCanBeStopped() {
        assertFalse(ComputerListing.Shown(said = ComputerDesk.Said.NotAllowed).mayStop); assertTrue(ComputerListing.Shown(said = ComputerDesk.Said.NotReached).mayStop)
    }

    /** A greeting is no look at the folders. */
    @Test fun howItWasHasTheTimeOfThatLook() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); var now = NOW; var cut = false
        val desk = odd(pretend, now = { now }) { real -> object : ComputerLine by real { override suspend fun state(contract: Int) = if (cut) throw IOException("cut") else real.state(contract) } }
        desk.refresh(); now += 700; cut = true; desk.refresh()
        desk.view.value.computer!!.let { assertEquals(NOW + 700, it.contact); assertEquals(NOW, it.stateAt) }
    }

    /** From the computer to the page: also a question that this version has never heard of. It answers none, in nobody's name. */
    @Test fun aQuestionOfTheComputerIsSaidAndNotAnswered() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend); desk.refresh(); assertNull(desk.view.value.question(NOW))
        for (word in listOf("asks", "asksfolder")) {
            told.clear(); pretend.set(word); desk.refresh()
            assertEquals(word, word == "asksfolder", desk.view.value.question(NOW) is ComputerAskAbout.AddFolder); assertEquals(word, ComputerDesk.Reach.Here, desk.view.value.reach)
            assertEquals(word, 3, desk.view.value.folders!!.size); assertEquals(word, emptyList<ComputerCall>(), told)
        }
    }

    @Test fun anAnswerThatCannotBeReadIsNoComputerThatIsAway() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val desk = desk(pretend); desk.refresh(); pretend.set("garbled"); desk.refresh()
        assertEquals(ComputerDesk.Reach.Failed, desk.view.value.reach); assertEquals(3, desk.view.value.folders!!.size)
        val half = odd(pretend) { real -> object : ComputerLine by real { override suspend fun state(contract: Int): ComputerState? = null } }
        pretend.set(""); half.refresh(); assertEquals(ComputerDesk.Reach.Failed, half.view.value.reach)
    }

    @Test fun aFolderThatTheComputerDoesNotLetGoStays() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); var why = ComputerWhy.NotAllowed
        val desk = odd(pretend) { real -> object : ComputerLine by real { override suspend fun call(contract: Int, call: ComputerCall, id: String) = ComputerCallResult.Fault(ComputerFault(why)) } }
        desk.refresh(); assertEquals(ComputerDesk.Said.NotAllowed, desk.remove("f-1")); assertEquals(3, desk.view.value.folders!!.size)
        why = ComputerWhy.NotFound; assertEquals(ComputerDesk.Said.Done, desk.remove("f-1")); assertEquals(2, desk.view.value.folders!!.size)
    }

    @Test fun threeQuickTapsAreOneTry() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val asked = MutableStateFlow(0); val go = CompletableDeferred<Unit>()
        val desk = odd(pretend) { real -> object : ComputerLine by real { override suspend fun hello(): ComputerHello? { asked.update { it + 1 }; go.await(); throw ComputerNotVerified() } } }
        val taps = List(3) { launch(start = CoroutineStart.UNDISPATCHED) { desk.refresh(byHand = true) } }
        withTimeout(10_000) { asked.first { it == 1 } }; assertTrue(desk.trying.value)
        go.complete(Unit); taps.forEach { it.join() }
        assertEquals(1, asked.value); assertFalse(desk.trying.value); assertFalse("one try is not three", desk.view.value.anew)
    }

    /** An id is only a name. Nothing that this phone has goes for one that uses the same. */
    @Test fun theSameIdWithAnotherKeyIsRefusedAndChangesNothing() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); fun disk() = dir.root.walk().filter { it.isFile }.associate { it.name to it.readBytes().toList() }
        val before = disk(); val book = store.book; pretend.set("otherkey")
        val (words, end) = scan(pretend); assertNull("the words were shown", words)
        assertEquals(NotConnected.Other, (end as ComputerPairing.Step.Not).why); assertEquals(before, disk()); assertEquals(book, store.book)
        pretend.set(""); assertEquals("Home computer", scan(pretend).first!!.replaces); assertEquals(1, store.book.computers.size)
        assertEquals(1, ComputerStore(dir.root, PlainBox()).also { assertThrows(AnotherComputer::class.java) { it.meets(PretendComputers.FIRST, "k", typed = false, "key-of-a-stranger") } }.book.computers.size)
    }

    /** It came back with a new key, so it is another one. The old one stays until the person says otherwise. */
    @Test fun connectingAgainAsksAboutTheOldOneOnlyWhenItIsAnother() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); val key = store.key(PretendComputers.FIRST)
        fun again() = ComputerPairing(store, pretend, line(pretend), { NOW }, PretendComputers.FIRST) { f -> runBlocking { f() } }
        assertNull((scan(pretend, again()).second as ComputerPairing.Step.Connected).old)
        val now = store.key(PretendComputers.FIRST); assertNotEquals(key, now)
        pretend.set("second"); assertEquals(ComputerPairing.Step.Connected(PretendComputers.SECOND, null, PretendComputers.FIRST), scan(pretend, again()).second)
        assertEquals(now, store.key(PretendComputers.FIRST)); assertEquals(2, store.book.computers.size)
    }

    /** A greeting that never comes holds nothing up. */
    @Test fun aComputerThatNeverAnswersDoesNotKeepThePhoneFromDisconnecting() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); pretend.set("quiet"); val desk = odd(pretend, 50.milliseconds) { it }
        withTimeout(10_000) {
            desk.refresh(); assertEquals(ComputerDesk.Reach.NotHere, desk.view.value.reach)
            assertEquals(ComputerDesk.Said.NotReached, desk.list("f-1", "")); assertFalse(desk.disconnect())
        }
        assertTrue(store.book.computers.isEmpty())
    }

    @Test fun nothingIsAskedOfOneThatGoesByAnotherName() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); told.clear(); pretend.set("stranger")
        assertEquals(ComputerDesk.Said.NotChecked, desk(pretend).list("f-1", "")); assertEquals(emptyList<ComputerCall>(), told)
    }

    /** The live line begins with the whole state, so none is taken before it, and nothing falls in between. */
    @Test fun aPageThatIsOpenShowsWhatHappensThere() = runBlocking {
        val pretend = PretendComputers(""); scan(pretend); var looks = 0
        val desk = odd(pretend) { real -> object : ComputerLine by real, ComputerChanges by (real as ComputerChanges) { override suspend fun state(contract: Int): ComputerState? { looks++; return real.state(contract) } } }
        val page = launch { desk.watch() }
        suspend fun until(what: (ComputerDesk.View) -> Boolean) = withTimeout(10_000) { desk.view.first(what) }
        until { it.folders?.size == 3 }; pretend.set("empty"); until { it.folders?.size == 0 }
        pretend.set("off"); until { it.reach == ComputerDesk.Reach.NotHere }; pretend.set("folderaway"); until { v -> v.folders?.any { it.away != null } == true }
        pretend.set("removed"); until { it.computer?.access is ComputerStanding.Removed }; pretend.set(""); until { it.standing(true, NOW)?.worker == Standing.Ready }
        pretend.set("revoked"); until { it.key == KeyIs.Gone }
        page.cancel(); assertEquals(0, looks)
    }

    /** When the switch is off nothing is drawn, and a release opens the pages for real scanned computers only. */
    @Test fun thePagesFollowTheSwitchAndReleaseUsesRealComputersOnly() {
        assertFalse(ComputerSwitch.on)
        page.setContent { CabooseTheme("light") { ComputerPages(onBack = {}) } }
        page.onRoot().onChildren().fetchSemanticsNodes().let { assertEquals("the page shows something", 0, it.size) }
        val release = File("src/release/java/app/caboose/computer/ComputerBuild.kt").readText()
        for (line in listOf("const val TYPED_CODES = false", "val door: String? get() = \"line\"", "val meeting: ComputerMeeting? get() = lines", "val standIn: ComputerStandIn? get() = null")) assertTrue(line, line in release)
        val shipped = listOf("main", "release", "full", "play", "fullRelease").flatMap { set -> File("src/$set").walk().filter { it.extension == "kt" }.toList() }
        for (f in shipped) assertFalse("${f.path} names the pretend computers", "PretendComputers" in f.readText())
        val ways = shipped.flatMap { f -> f.readLines().filter { "ComputerPages(" in it || "computerSetting(" in it }.filter { "fun " !in it } }
        assertEquals(2, ways.size); ways.forEach { assertTrue(it, "ComputerSwitch.on" in it) }
    }

    /** Codes are only scanned. The rules for typed ones are there for the talks with the pretend program, and no page asks for them. */
    @Test fun noPageTakesATypedCode() {
        val shipped = File("src/main").walk().filter { it.extension == "kt" }.toList()
        for (word in listOf("typedCode(", ".theyMatch(", "typed = true")) assertEquals(word, emptyList<String>(), shipped.filter { word in it.readText() }.map { it.name } - listOf("ContractRules.kt", "ComputerStore.kt"))
    }

    private companion object { const val NOW = 1_798_100_000L }
}
