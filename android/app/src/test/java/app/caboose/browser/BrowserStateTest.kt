package app.caboose.browser

import app.caboose.agent.Part
import app.caboose.agent.PartLane
import app.caboose.agent.PartTurns
import app.caboose.agent.PartWords
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BrowserStateTest {
    private val card = Approval("OPEN A SITE", "a.org", emptyList(), "", null, true)
    private val running = BrowserUi().begin().copy(url = "https://a.org/x", trace = listOf(TraceStep("Click", "Next", "running")))

    // ---- a reply owns the browser and gives it back ----

    @Test fun aTaskGoesWithItsReply() {
        val reply = Job(); val t = Browser.begin(reply)
        assertEquals(Mode.Running, t.ui.value.mode); assertSame("one for the whole reply", t, Browser.begin(reply))
        reply.complete()
        assertEquals(Mode.Idle, t.ui.value.mode); assertFalse(t in Browser.tasks.value); assertNull(Browser.find(t.id))
    }
    @Test fun aStopHoldsForItsReplyOnly() {
        val first = Job(); val t = Browser.begin(first, "c"); val other = Job(); val o = Browser.begin(other, "d"); t.stop()
        assertTrue("the same reply may not go on", Browser.begin(first, "c").stopped())
        assertEquals("the task of another chat goes on", Mode.Running, o.ui.value.mode)
        first.complete()
        val next = Job(); assertEquals(Mode.Running, Browser.begin(next, "c").ui.value.mode)
        next.complete(); other.complete()
    }
    @Test fun aPageTheUserKeptOpenGoesOnWithTheNextReplyOfItsChat() {
        val first = Job(); val t = Browser.begin(first, "c"); Browser.show(t); first.complete()
        assertTrue(t in Browser.tasks.value)
        val other = Job(); assertNotSame(t, Browser.begin(other, "d"))
        val next = Job(); assertSame(t, Browser.begin(next, "c"))
        next.complete(); other.complete(); Browser.hide(); assertFalse(t in Browser.tasks.value)
    }
    @Test fun closingAPageTheUserOnlyTouchedLetsTheAgentGoOn() {
        val reply = Job(); val t = Browser.begin(reply, "c"); Browser.show(t); t.takeOver()
        assertEquals(Mode.Yours, t.ui.value.mode); Browser.hide(); assertEquals(Mode.Running, t.ui.value.mode)
        reply.complete()
    }
    @Test fun aCancelledReplyLeavesNoCardWithDeadButtons() {
        val ui = running.ask(card)
        assertEquals(card, ui.approval)
        assertNull(ui.finish().approval); assertEquals(Mode.Idle, ui.finish().mode)
        assertEquals("stopped", ui.finish().trace.last().state)
    }

    // ---- the parts of a job ----

    private fun lane(key: String) = PartLane(key, key, PartTurns(3)) {}
    @Test fun eachPartHasAPageOfItsOwnAndEndsWithItself() {
        val chat = Job(); val own = Browser.begin(chat, "c"); Browser.rest(chat)
        assertEquals("the page of the chat waits for its parts", Mode.Idle, own.ui.value.mode)
        val a = Job(); val b = Job(); val ta = Browser.begin(a, "c", lane = lane("j-0")); val tb = Browser.begin(b, "c", lane = lane("j-1"))
        assertNotSame(own, ta); assertNotSame(ta, tb); assertSame(ta, Browser.part("j-0"))
        ta.stop(); assertEquals(Mode.Running, tb.ui.value.mode)
        a.complete(); assertNull(Browser.part("j-0")); assertSame(tb, Browser.part("j-1")); b.complete()
        assertSame(own, Browser.begin(chat, "c")); assertEquals(Mode.Running, own.ui.value.mode); chat.complete()
    }
    @Test fun aPageOfAPartThatIsStillOpenIsNotTakenByTheNextReply() {
        val a = Job(); val t = Browser.begin(a, "c", lane = lane("k-0")); Browser.show(t); a.complete()
        val next = Job(); assertNotSame(t, Browser.begin(next, "c")); next.complete(); Browser.hide(); assertFalse(t in Browser.tasks.value)
    }
    @Test fun aQuestionKeepsItsPlaceOnTheCard() {
        val l = listOf("a", "b", "c").map { Part(it, Part.WORKING, key = it) }
        assertNull(asksFirst(l, mapOf("a" to Mode.Running), null)); assertEquals("b", asksFirst(l, mapOf("b" to Mode.Waiting), null))
        val two = mapOf("a" to Mode.Waiting, "b" to Mode.Waiting)
        assertEquals("a tap must not meet another question", "b", asksFirst(l, two, "b")); assertEquals("a", asksFirst(l, two - "b", "b"))
    }
    @Test fun theRowOfAPartSaysWhatItDoes() {
        val p = Part("a", Part.WORKING, "Using the page")
        assertEquals("Using the page", rowLine(p, null)); assertEquals("Click: Next", rowLine(p, running)); assertEquals("Needs your OK too", rowLine(p, running.ask(card)))
        assertEquals(PartWords.TURN, rowLine(p.copy(line = PartWords.TURN), running)); assertEquals("Stopped by you", rowLine(p.copy(state = Part.STOPPED), running))
    }

    // ---- stop, questions and the line ----

    @Test fun stopWorksFromEveryMode() {
        listOf(running, running.ask(card), running.need(YourTurn.SignIn), running.touched(), running.queued(Wait.Room)).forEach {
            val u = it.stop()
            assertEquals(Mode.Stopped, u.mode); assertNull(u.approval); assertNull(u.turn); assertNull(u.wait)
        }
    }
    @Test fun afterAStopNothingTheAgentDoesBringsItBack() {
        val s = running.stop()
        listOf(s.need(YourTurn.Code), s.ask(card), s.answered(), s.handedBack(), s.touched(), s.queued(Wait.Room), s.admitted(), s.finish()).forEach { assertEquals(Mode.Stopped, it.mode) }
    }
    @Test fun nothingIsDrawnUntilAPageIsThere() {
        val asked = BrowserUi().begin().ask(card)
        assertFalse("behind the first question is no page", asked.drawn)
        val there = asked.answered().drew()
        assertTrue("it stays for the next question", there.ask(card).drawn); assertFalse(there.emptied().drawn)
    }
    @Test fun aTaskInLineSaysWhy() {
        val w = running.queued(Wait.Site("b.org")); assertEquals("b.org", w.site); assertTrue(w.doing(), "this site" in w.doing())
        assertTrue("Other browser tasks" in running.queued(Wait.Room).doing())
        assertEquals(Mode.Running, w.admitted().mode); assertNull(w.admitted().wait)
    }
    @Test fun severalTasksAreCounted() {
        val l = listOf(Mode.Running, Mode.Waiting, Mode.Queued)
        assertEquals("2 browser tasks", BrowserNotice.title(l - Mode.Waiting)); assertEquals("1 at work, 1 waits", BrowserNotice.text(l - Mode.Waiting))
        assertEquals("3 more browser tasks, 1 needs you", othersLine(l, true)); assertEquals("1 browser task needs you", othersLine(listOf(Mode.Yours), false)); assertEquals("2 browser tasks need you", othersLine(listOf(Mode.Yours, Mode.Waiting), false)); assertEquals("1 browser task", othersLine(listOf(Mode.Running), false))
    }
    @Test fun aPhoneWithLittleMemoryHasFewerPages() { assertEquals(2, Browser.room(3_000_000_000)); assertEquals(3, Browser.room(8_000_000_000)) }
    @Test fun theNotificationSaysWhatWouldHappenFirst() {
        val a = Approval("BUY - NEEDS YOUR OK", "a.org", listOf("Button: Place order", "Form: Tea"), "This will place the order.", Act.Buy, true, "Buy on a.org: Place order")
        assertEquals("Buy on a.org: Place order\nForm: Tea\nThis will place the order.", a.summary())
    }

    @Test fun theUsersTurnSaysWhyAndEndsWithContinue() {
        val u = running.need(YourTurn.SignIn)
        assertEquals(Mode.Yours, u.mode); assertEquals(YourTurn.SignIn.copy("page", "tap Continue"), u.doing())
        assertEquals(Mode.Running, u.handedBack().mode); assertNull(u.handedBack().turn)
    }
    @Test fun theChatCardSaysTheSiteAndTheStep() { assertEquals("a.org", running.host); assertEquals("Click: Next", running.doing()) }

    // ---- the cookie folder ----

    @Test fun theCookieFolderIsNamedBeforeAnythingElseAndNowhereElse() {
        val app = File("src/main/java/app/caboose/MainActivity.kt").readText().substringAfter("class CabooseApp").substringBefore("class LiveService")
        val calls = app.substringAfter("super.onCreate()").lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("//") }
            // The process of the speech model leaves before all of it and never opens a page.
            .filterNot { it == "if (app.caboose.speech.EarService.isHere()) return" }
        assertTrue(calls.first(), calls.first().endsWith("BrowserStore.prepareJar()"))
        val uses = File("src").walk().filter { it.extension == "kt" && "/test" !in it.path }.sumOf { Regex("prepareJar\\(\\)(?! =)").findAll(it.readText()).count() }
        assertEquals(1, uses)
    }
    @Test fun cookiesAndTheSiteListNeverLeaveThePhone() {
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        listOf(rules.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>"), rules.substringAfter("<device-transfer>").substringBefore("</device-transfer>"),
            File("src/main/res/xml/backup_rules.xml").readText()).forEach { r ->
            listOf("app_webview_browser", "app_webview", "browser_sites.xml").forEach { assertTrue(it, "path=\"$it\"" in r) }
        }
    }
}
