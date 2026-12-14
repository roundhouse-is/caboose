package app.caboose.browser

import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BrowserStateTest {
    private val card = Approval("OPEN A SITE", "a.org", emptyList(), "", null, true)
    private val running = BrowserUi().begin().copy(url = "https://a.org/x", trace = listOf(TraceStep("Click", "Next", "running")))

    // ---- a reply owns the browser and gives it back ----

    @Test fun theBrowserIsFreeAgainWhenTheReplyEnds() {
        val reply = Job()
        Browser.begin(reply); assertEquals(Mode.Running, Browser.ui.value.mode)
        reply.complete()
        assertEquals(Mode.Idle, Browser.ui.value.mode)
    }
    @Test fun aStopHoldsForItsReplyOnly() {
        val first = Job(); Browser.begin(first); Browser.stop()
        Browser.begin(first)
        assertTrue("the same reply may not go on", Browser.stopped())
        first.complete()
        assertTrue(Browser.stopped())
        val next = Job(); Browser.begin(next)
        assertEquals(Mode.Running, Browser.ui.value.mode)
        next.complete()
    }
    @Test fun aCancelledReplyLeavesNoCardWithDeadButtons() {
        val ui = running.ask(card)
        assertEquals(card, ui.approval)
        assertNull(ui.finish().approval); assertEquals(Mode.Idle, ui.finish().mode)
        assertEquals("stopped", ui.finish().trace.last().state)
    }

    // ---- stop and the closed panel ----

    @Test fun stopWorksFromEveryModeWithThePanelClosed() {
        listOf(running, running.ask(card), running.need(YourTurn.SignIn), running.touched()).forEach {
            val u = it.closed().stop()
            assertEquals(Mode.Stopped, u.mode); assertNull(u.approval); assertNull(u.turn); assertFalse(u.visible)
        }
    }
    @Test fun afterAStopNothingTheAgentDoesBringsItBack() {
        val s = running.stop()
        listOf(s.need(YourTurn.Code), s.ask(card), s.answered(), s.handedBack(), s.touched(), s.finish()).forEach { assertEquals(Mode.Stopped, it.mode) }
    }
    @Test fun nothingIsDrawnUntilAPageIsThere() {
        val asked = BrowserUi().begin().ask(card)
        assertTrue(asked.visible); assertFalse("behind the first question is no page", asked.drawn)
        assertFalse("a no leaves nothing to see", asked.answered().finish().drawn)
        val there = asked.answered().paged().drew()
        assertTrue(there.drawn); assertTrue("it stays for the next question and the next reply", there.finish().begin().ask(card).drawn)
    }
    @Test fun aClosedPanelStaysClosedUntilTheUserIsNeeded() {
        val shut = running.opened().closed()
        assertTrue(shut.mode.active); assertFalse(shut.paged().visible)
        assertTrue(shut.need(YourTurn.Captcha).visible); assertTrue(shut.ask(card).visible)
        assertTrue("the next reply shows it again", shut.finish().begin().paged().visible)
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
