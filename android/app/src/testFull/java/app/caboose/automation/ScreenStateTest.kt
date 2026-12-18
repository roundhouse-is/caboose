package app.caboose.automation

import org.junit.Assert.*
import org.junit.Test

class ScreenStateTest {
    private val card = ScreenCard("SEND", "Chat", emptyList(), "", emptyList())
    private fun run(vararg e: ScreenEvent) = e.fold(ScreenUi()) { u, x -> u.on(x) }
    private val begin = ScreenEvent.Begin(5)

    @Test fun aTaskRunsAsksAndFinishes() {
        val u = run(begin, ScreenEvent.Using("Chat"), ScreenEvent.Step("Tap", "Send"), ScreenEvent.Ask(card))
        assertEquals(ScreenMode.Waiting, u.mode); assertEquals(card, u.card)
        val v = u.on(ScreenEvent.Answered).on(ScreenEvent.Acted("send in Chat")).on(ScreenEvent.StepEnd("done", 600)).on(ScreenEvent.Finish)
        assertEquals(ScreenMode.Done, v.mode); assertNull(v.card); assertEquals(ScreenStep("Tap", "Send", "done", 600), v.trace.single()); assertEquals("Done in 1 step.", v.endLine())
    }

    @Test fun aTouchPausesOnlyWhileTheAgentDrives() {
        assertEquals(ScreenMode.Yours, run(begin, ScreenEvent.Touched).mode)
        assertEquals("answering a card is not taking over", ScreenMode.Waiting, run(begin, ScreenEvent.Ask(card), ScreenEvent.Touched).mode)
        assertEquals(ScreenMode.Idle, run(ScreenEvent.Touched).mode)
        assertEquals(ScreenMode.Running, run(begin, ScreenEvent.Touched, ScreenEvent.HandBack).mode)
    }

    @Test fun aTouchReportedAfterAChoiceOnACardIsTheSameTap() {
        val asked = run(begin, ScreenEvent.Ask(card))
        val after = asked.on(ScreenEvent.Chose(100)).on(ScreenEvent.Answered)
        assertEquals("the tap on the card", ScreenMode.Running, after.on(ScreenEvent.Outside(90)).mode)
        assertEquals("the same instant", ScreenMode.Running, after.on(ScreenEvent.Outside(100)).mode)
        assertEquals("a later touch on the app", ScreenMode.Yours, after.on(ScreenEvent.Outside(101)).mode)
        assertEquals("no choice yet", ScreenMode.Yours, run(begin, ScreenEvent.Outside(1)).mode)
    }

    @Test fun nothingIsDoneWhilePaused() {
        val u = run(begin, ScreenEvent.Touched, ScreenEvent.Step("Tap", "x"), ScreenEvent.Ask(card))
        assertEquals(0, u.step); assertNull(u.card); assertEquals(ScreenMode.Yours, u.mode)
    }

    @Test fun takingOverClosesTheCardButStaysPaused() {
        val u = run(begin, ScreenEvent.Need(Attention.SignIn))
        assertEquals(Attention.SignIn, u.attention)
        val v = u.on(ScreenEvent.TakeOver)
        assertNull(v.attention); assertEquals(ScreenMode.Yours, v.mode)
    }

    @Test fun stopEndsItAndStaysStopped() {
        val u = run(begin, ScreenEvent.Step("Tap", "x"), ScreenEvent.Ask(card), ScreenEvent.Stop)
        assertEquals(ScreenMode.Stopped, u.mode); assertNull(u.card); assertEquals("stopped", u.trace.single().state)
        listOf(ScreenEvent.Answered, ScreenEvent.HandBack, ScreenEvent.Finish, ScreenEvent.Revoked, ScreenEvent.Ask(card), ScreenEvent.Step("Tap", "y"), ScreenEvent.Need(Attention.Code)).forEach { assertEquals(it.toString(), ScreenMode.Stopped, u.on(it).mode) }
        assertEquals("Stopped. 1 step done. Nothing was sent.", u.endLine())
    }

    @Test fun theEndLineSaysWhatWasDone() = assertEquals("Stopped. 0 steps done. Already done: buy in Shop.", run(begin, ScreenEvent.Acted("buy in Shop"), ScreenEvent.Stop).endLine())

    @Test fun revokedEndsATaskAndOnlyATask() {
        assertEquals(ScreenMode.Off, run(begin, ScreenEvent.Revoked).mode)
        assertEquals(ScreenMode.Idle, run(ScreenEvent.Revoked).mode)
    }

    @Test fun aNewTaskStartsClean() {
        val u = run(begin, ScreenEvent.Step("Tap", "x"), ScreenEvent.Stop, ScreenEvent.Begin(9))
        assertEquals(ScreenUi(ScreenMode.Running, startedAt = 9), u)
    }

    @Test fun routeAndStepEndTargetUpdateState() {
        val u = run(
            begin,
            ScreenEvent.Step("Direct route", "Maps at 12 Harbour Road"),
            ScreenEvent.Route(ScreenRoute(RouteKind.Direct, "Opened Maps at 12 Harbour Road")),
            ScreenEvent.StepEnd("done", 120, target = "Opened Maps at 12 Harbour Road"),
        )
        assertEquals(RouteKind.Direct, u.route?.kind)
        assertEquals("Opened Maps at 12 Harbour Road", u.route?.line)
        assertEquals(ScreenStep("Direct route", "Opened Maps at 12 Harbour Road", "done", 120), u.trace.single())
    }

    @Test fun finishedDirectRouteCardIsDoneWithNoStopAndScopedToChat() {
        val active = run(
            ScreenEvent.Begin(5, chat = "c1"),
            ScreenEvent.Step("Direct route", "Maps at 12 Harbour Road"),
            ScreenEvent.Route(ScreenRoute(RouteKind.Direct, "Opened Maps at 12 Harbour Road")),
            ScreenEvent.StepEnd("done", 120, target = "Opened Maps at 12 Harbour Road"),
        )
        assertTrue(active.cardDone)
        assertEquals("DONE", active.cardTag)
        assertFalse(active.showStop)

        val finished = active.on(ScreenEvent.Finish)
        assertEquals(ScreenMode.Done, finished.mode)
        assertTrue(finished.showCard("c1"))
        assertFalse(finished.showCard("other"))
        assertEquals("DONE", finished.cardTag)
        assertFalse(finished.showStop)

        val gated = run(
            ScreenEvent.Begin(5, chat = "c1"),
            ScreenEvent.Step("Direct route", "Dial +49305550199"),
            ScreenEvent.Ask(card),
        )
        assertFalse(gated.cardDone)
        assertEquals("NEEDS OK", gated.cardTag)
        assertTrue(gated.showStop)

        val screenDone = run(
            ScreenEvent.Begin(5, chat = "c1"),
            ScreenEvent.Step("Open", "Maps"),
            ScreenEvent.Route(ScreenRoute(RouteKind.Screen, "Used the screen.")),
            ScreenEvent.StepEnd("done", 200),
            ScreenEvent.Finish,
        )
        assertFalse(screenDone.showCard("c1"))
    }

    @Test fun stepEndCanReplaceVerbAndStepLabelOmitsBlankSide() {
        val u = run(
            begin,
            ScreenEvent.Step("Direct route", "Maps at 12 Harbour Road"),
            ScreenEvent.StepEnd("done", 90, target = "", verb = "No app opens this directly"),
        )
        assertEquals("No app opens this directly", u.trace.single().label())
        assertEquals("Used the screen: Open Maps", ScreenStep("Used the screen", "Open Maps").label())
    }
}
