package app.caboose.mail

import app.caboose.mail.IdleMachine.Action
import app.caboose.mail.IdleMachine.Event
import app.caboose.mail.IdleMachine.FailKind
import app.caboose.mail.IdleMachine.Model
import app.caboose.mail.IdleMachine.Phase
import org.junit.Assert.*
import org.junit.Test

class IdleTest {
    private fun run(vararg e: Event): Pair<Model, List<Action>> {
        var m = Model(); val acts = ArrayList<Action>()
        for (x in e) { val (n, a) = IdleMachine.step(m, x); m = n; acts += a }
        return m to acts
    }

    @Test fun startConnectsThenSyncsOnceAndIdles() {
        val (m, a) = run(Event.Start, Event.Connected)
        assertEquals(Phase.Idling, m.phase); assertEquals(listOf(Action.Connect, Action.Sync), a)
    }

    @Test fun pushSyncsAndRenewDoesNot() {
        val (m, a) = run(Event.Start, Event.Connected, Event.Pushed, Event.Renewed)
        assertEquals(Phase.Idling, m.phase); assertEquals(listOf(Action.Connect, Action.Sync, Action.Sync, Action.None), a)
    }

    @Test fun transientFailureBacksOffAndDoubles() {
        val (m, a) = run(Event.Start, Event.Failed(FailKind.Transient), Event.WaitElapsed, Event.Failed(FailKind.Transient), Event.WaitElapsed, Event.Failed(FailKind.Transient))
        assertEquals(listOf(Action.Connect, Action.Wait(5_000), Action.Connect, Action.Wait(10_000), Action.Connect, Action.Wait(20_000)), a)
        assertEquals(Phase.Waiting, m.phase)
    }

    @Test fun backoffIsCapped() {
        assertEquals(5_000, IdleMachine.backoffMs(0)); assertEquals(40_000, IdleMachine.backoffMs(3))
        assertEquals(300_000, IdleMachine.backoffMs(20)); assertEquals(300_000, IdleMachine.backoffMs(7))
    }

    @Test fun aGoodConnectionResetsTheBackoff() {
        val (m, _) = run(Event.Start, Event.Failed(FailKind.Transient), Event.WaitElapsed, Event.Connected)
        assertEquals(Model(Phase.Idling, 0), m)
    }

    @Test fun networkLossWaitsForTheNetworkThenReconnects() {
        val (m, a) = run(Event.Start, Event.Connected, Event.NetworkLost, Event.Failed(FailKind.Transient), Event.NetworkBack)
        assertEquals(listOf(Action.Connect, Action.Sync, Action.AwaitNetwork, Action.None, Action.Connect), a)
        assertEquals(Phase.Connecting, m.phase)
    }

    @Test fun signInAndCertificateFaultsStopForGood() {
        for (k in listOf(FailKind.Auth, FailKind.Cert, FailKind.NoIdle)) {
            val (m, a) = run(Event.Start, Event.Connected, Event.Failed(k))
            assertEquals(Phase.Stopped, m.phase); assertTrue(a.last() is Action.Stop)
        }
    }

    @Test fun toggleOffAndSignOutStopFromAnyPhase() {
        for (e in listOf(Event.ToggleOff, Event.SignedOut)) {
            assertTrue(run(Event.Start, e).second.last() is Action.Stop)
            assertTrue(run(Event.Start, Event.Connected, e).second.last() is Action.Stop)
            assertTrue(run(Event.Start, Event.NetworkLost, e).second.last() is Action.Stop)
            assertEquals(Phase.Stopped, run(Event.Start, Event.Connected, e).first.phase)
        }
    }

    @Test fun nothingWakesAStoppedMachine() {
        val (m, a) = run(Event.Pushed, Event.Connected, Event.NetworkBack, Event.WaitElapsed)
        assertEquals(Phase.Stopped, m.phase); assertTrue(a.all { it == Action.None })
    }

    @Test fun startWhileRunningDoesNothing() {
        assertEquals(Action.None, run(Event.Start, Event.Connected, Event.Start).second.last())
    }

    @Test fun serviceStartsOnlyWithEverythingInPlace() {
        assertEquals(IdleMachine.Plan.Stop, IdleMachine.decide(false, true, true, true))
        assertEquals(IdleMachine.Plan.Stop, IdleMachine.decide(true, false, true, true))
        assertEquals(IdleMachine.Plan.NoAccount, IdleMachine.decide(true, true, false, true))
        assertEquals(IdleMachine.Plan.NeedsPermission, IdleMachine.decide(true, true, true, false))
        assertEquals(IdleMachine.Plan.Run, IdleMachine.decide(true, true, true, true))
    }

    // ---- the IDLE exchange on the wire ----

    @Test fun idleReturnsPushedOnExists() {
        val w = ScriptedWire("A1 OK\r\n+ idling\r\n* 4 EXISTS\r\nA2 OK IDLE terminated\r\n")
        val c = ImapClient(w)
        c.command("NOOP")
        assertEquals(ImapClient.IdleEnd.Pushed, c.idle(1000))
        assertTrue(w.text.contains("A2 IDLE\r\n")); assertTrue(w.text.contains("DONE\r\n"))
    }

    @Test fun idleRenewsWhenTheWaitRunsOut() {
        val w = object : Wire {
            val inner = ScriptedWire("+ idling\r\nA1 OK IDLE terminated\r\n"); var first = true
            override fun readLine(): String { if (first) { first = false; return inner.readLine() }; if (!inner.text.contains("DONE")) throw java.net.SocketTimeoutException(); return inner.readLine() }
            override fun readBytes(n: Int) = inner.readBytes(n)
            override fun write(b: ByteArray) = inner.write(b)
            override fun close() {}
        }
        assertEquals(ImapClient.IdleEnd.Renewed, ImapClient(w).idle(1000))
    }

    @Test fun idleRefusedIsAFault() {
        val e = runCatching { ImapClient(ScriptedWire("A1 BAD no idle\r\n")).idle(1000) }.exceptionOrNull()
        assertTrue(e is MailException)
    }

    @Test fun capabilitiesAreRead() {
        val c = ImapClient(ScriptedWire("* CAPABILITY IMAP4rev1 IDLE AUTH=XOAUTH2\r\nA1 OK done\r\n"))
        assertTrue("IDLE" in c.capabilities())
    }

    @Test fun xoauth2RefusalAnswersTheContinuationAndSaysSignInAgain() {
        val w = ScriptedWire("+ eyJzdGF0dXMiOiI0MDEifQ==\r\nA1 NO [AUTHENTICATIONFAILED] Invalid credentials\r\n")
        val e = runCatching { ImapClient(w).authenticateXoauth2("me@example.test", "tok") }.exceptionOrNull() as MailException
        assertEquals(Fault.SignInAgain, e.fault)
        assertTrue(w.text.endsWith("\r\n\r\n"))
    }

    @Test fun xoauth2StringShape() {
        val s = String(java.util.Base64.getDecoder().decode(ImapClient.xoauth2("u@x.example", "T")))
        assertEquals("user=u@x.example\u0001auth=Bearer T\u0001\u0001", s)
    }
}
