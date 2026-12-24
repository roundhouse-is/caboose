package app.caboose.mail

import androidx.test.core.app.ApplicationProvider
import app.caboose.connections.ConnRules
import app.caboose.connections.ConnState
import app.caboose.data.Opened
import app.caboose.data.SecretBox
import app.caboose.ui.LampTone
import app.caboose.ui.MailLogic
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What may mark a mailbox as refused: a refused sign-in, twice with time between, and nothing else. From the answer of the server to what is stored. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MailRefusedTest {
    private val acct = MailAccount(address = "me@example.test", imapHost = "imap.example.test", smtpHost = "smtp.example.test", secret = "app-password", provider = "Gmail")

    private class Box : SecretBox {
        var answer: Opened? = null
        override fun seal(plain: String) = plain
        override fun open(sealed: String) = sealed
        override fun read(sealed: String) = answer ?: Opened.Text(sealed)
    }

    private val server = StrictImap(mapOf(1L to "a", 2L to "b", 3L to "c")); private val box = Box(); private val kv = MapKv(); private val state = MapKv()
    private var now = 1_000_000_000_000L
    private fun open(connect: (MailAccount) -> ImapClient = server::client) = MailCore(MailAuthStore(kv, box), MailStore(state), MailSecrets(), clock = { now }, connect = connect)
    private fun core() = open().also { it.connect(acct) }
    private val minute = 60_000L
    private val refused = "NO [AUTHENTICATIONFAILED] Invalid credentials"

    private fun fault(f: () -> Unit) = (runCatching { f() }.exceptionOrNull() as? MailException)?.fault
    /** One look, as the folder job does it, with what it stores. */
    private fun look(c: MailCore): Fault? = try { MailHub.backend(c).list("inbox", "ALL", 5); null } catch (e: Exception) { Faults.classify(e).let { MailWatch.fail(c, it, now); it.fault } }

    @Test fun aNoToACommandIsNotAboutThePassword() {
        for (code in listOf("NO [SERVERBUG] Internal error", "NO [LIMIT] slow down", "NO [AUTHENTICATIONFAILED] odd, but not here", "BAD what", "NO Postfach gesperrt")) for (cmd in listOf("EXAMINE", "SEARCH", "FETCH")) {
            val c = core(); server.no.clear(); server.no[cmd] = code
            look(c)
            assertTrue("$cmd $code", c.ready()); assertEquals(0, c.store.value.refusals)
            server.no.clear(); assertNull(look(c))
        }
        fun c() = ImapClient(ScriptedWire("A1 NO [SERVERBUG] Internal error\r\n"))
        for ((name, f) in listOf("IDLE" to { c().idle(1000) }, "LIST" to { c().folders() }, "APPEND" to { c().append("Drafts", ByteArray(1)) }, "CAPABILITY" to { c().capabilities() }))
            assertEquals(name, Fault.Other, fault { f() })
        assertEquals(Fault.Other, fault { ImapClient(ScriptedWire("+ idling\r\n* 1 EXISTS\r\nA1 NO gone\r\n")).idle(1000) })
    }

    @Test fun aMailThatComesJustAsTheWaitBeginsIsNews() {
        assertEquals(ImapClient.IdleEnd.Pushed, ImapClient(ScriptedWire("* 23 EXISTS\r\n+ idling\r\nA1 OK done\r\n")).idle(1000))
        assertEquals(ImapClient.IdleEnd.Pushed, ImapClient(ScriptedWire("* OK still here\r\n+ idling\r\n* 2 EXISTS\r\nA1 OK done\r\n")).idle(1000))
        assertEquals(Fault.Slow, fault { ImapClient(ScriptedWire("* BYE [LIMIT] x\r\nA1 NO [LIMIT] x\r\n")).idle(1000) })
    }

    @Test fun onlyASecondNoAtALaterTimeMarksAMailbox() {
        val c = core(); server.no["LOGIN"] = refused
        assertEquals(Fault.RefusedOnce, look(c)); assertTrue("once is not enough", c.ready()); assertEquals("nobody is told", "", c.store.value.faultNotified)
        repeat(20) { now += minute; assertEquals(Fault.RefusedOnce, look(c)) }
        assertEquals("no job asks again in between", 1, server.logins)
        assertEquals(Fault.RefusedOnce, look(open()))
        assertEquals("nor after a new start of the app", 1, server.logins)
        now += 15 * minute
        assertEquals(Fault.PasswordRefused, look(c)); assertFalse(c.ready()); assertEquals("PasswordRefused", c.store.value.faultNotified)
        assertEquals("wrong password, all jobs: two sign-ins", 2, server.logins)
        assertEquals(Fault.NotConnected, look(c)); assertEquals(MailState.Failed(Fault.PasswordRefused), c.state()); assertEquals(2, server.logins)
        assertFalse(c.doubtful())
    }

    @Test fun onceRefusedAndThenLetInLeavesNoTrace() {
        val c = core(); server.no["LOGIN"] = refused; look(c)
        server.no.clear(); now += 31 * minute
        assertNull(look(c)); assertEquals(MailState.Connected, c.state()); assertEquals(0, c.store.value.refusals)
        server.no["LOGIN"] = refused
        assertEquals("the count begins again", Fault.RefusedOnce, look(c))
    }

    @Test fun aServerThatIsBusyOrHangsUpHasNotRefused() {
        for ((where, answer) in listOf("LOGIN" to "NO [LIMIT] Too many connections", "LOGIN" to "NO [UNAVAILABLE] Versuche es nachher", "LOGIN" to "NO [INUSE] x", "LOGIN" to "NO [CONTACTADMIN] locked", "LOGIN" to null, "GREETING" to "* BYE [LIMIT] go", "GREETING" to "* BYE nein", "GREETING" to null)) {
            val c = core(); server.no.clear(); server.no[where] = answer; server.logins = 0
            repeat(3) { look(c); now += 31 * minute }
            assertTrue("$where $answer", c.ready()); assertEquals(0, c.store.value.refusals)
            server.no.clear(); assertNull("$where $answer", look(c))
        }
    }

    /** A line that is cut at the sign-in used to count as no network, and the job then tried 60 times in two minutes. */
    @Test fun aServerThatHangsUpAtTheSignInIsNotAskedAgainAtOnce() {
        val c = core(); server.no["LOGIN"] = null
        repeat(60) { assertEquals(Fault.Other, look(c)); now += 2_000 }
        assertEquals(2, server.logins)
    }

    @Test fun jobsThatStartTogetherMakeOneSignIn() {
        val inside = CountDownLatch(1); val go = CountDownLatch(1); server.no["LOGIN"] = refused
        val c = open { inside.countDown(); go.await(10, TimeUnit.SECONDS); server.client(it) }.also { it.connect(acct) }
        val got = java.util.Collections.synchronizedList(ArrayList<Fault?>())
        val first = thread { got += fault { c.door.open() } }
        assertTrue(inside.await(10, TimeUnit.SECONDS))
        val rest = List(4) { thread { got += fault { c.door.open() } } }
        val end = System.nanoTime() + 10_000_000_000L
        while (rest.any { it.state != Thread.State.BLOCKED } && System.nanoTime() < end) Thread.onSpinWait()
        go.countDown(); (rest + first).forEach { it.join(10_000) }
        assertEquals(List(5) { Fault.RefusedOnce }, got.toList()); assertEquals(1, server.logins)
    }

    @Test fun aRecordThatDoesNotOpenJustNowIsTriedAgain() {
        core(); val c = open(); box.answer = Opened.NotNow
        assertTrue("the first look after a start", c.ready()); assertEquals(Fault.Locked, look(c)); assertEquals(0, server.logins)
        assertEquals("Connected", c.store.value.state); assertTrue(c.ready())
        assertEquals("WAITING", MailLogic.rowView(c, now).tag)
        box.answer = null
        assertNull(look(c)); assertEquals(0L, c.store.value.shutSince); assertEquals("CONNECTED", MailLogic.rowView(c, now).tag)
        // One that stays shut for a day is asked for, and still comes back by itself.
        box.answer = Opened.NotNow; look(c); now += 25 * 60 * minute
        assertFalse(c.ready()); assertTrue(MailLogic.rowView(c, now).let { it.action == "Sign in" && "no longer open" in it.line })
        box.answer = null
        assertTrue(c.ready())
    }

    @Test fun aKeyThatIsGoneAsksAtOnceInPlainWords() {
        core(); val c = open(); box.answer = Opened.Gone
        assertFalse(c.ready()); assertEquals(MailState.NeedsSignIn, c.state()); assertTrue(c.lost())
        assertEquals("This phone can no longer open the saved password or sign-in. Add it again.", MailLogic.rowView(c, now).line)
        assertEquals(Fault.NotConnected, look(c)); assertEquals("nothing is stored as refused", "Connected", c.store.value.state)
    }

    private fun marked(id: String, fault: Fault = Fault.PasswordRefused, connect: (MailAccount) -> ImapClient = server::client) =
        MailCore(MailAuthStore(MapKv(), box), MailStore(MapKv()), MailSecrets(), id, { now }, connect).also { c -> c.connect(acct); c.store.update { MailPrefs(state = "Failed:$fault", rules = listOf(WatchRule("r", "x", from = "a")), faultNotified = "$fault") } }

    @Test fun aMailboxMarkedByTheOldVersionWorksAgainWithoutATap(): Unit = runBlocking {
        var open = 0; var most = 0
        fun one(a: MailAccount): ImapClient { open++; most = maxOf(most, open); return server.client(a).also { open-- } }
        val l = listOf(marked("1", connect = ::one), marked("2", Fault.AppPasswordsOff, ::one), marked("3", connect = ::one))
        assertTrue(l.none { it.ready() })
        assertTrue(MailHub.recheck(l))
        assertTrue(l.all { it.state() == MailState.Connected && it.ready() && it.store.value.rules.size == 1 }); assertEquals(3, server.logins); assertEquals(1, most)
        assertFalse("once", MailHub.recheck(l)); assertEquals(3, server.logins)
    }

    @Test fun anOldMarkOfAWrongPasswordStaysAfterOneTry(): Unit = runBlocking {
        val c = marked("1"); server.no["LOGIN"] = refused
        MailHub.recheck(listOf(c)); assertEquals(MailState.Failed(Fault.PasswordRefused), c.state()); assertEquals(1, server.logins)
        assertFalse(MailHub.recheck(listOf(c))); assertEquals(1, server.logins)
    }

    @Test fun anOldMarkStaysInDoubtUntilThereIsAnAnswer(): Unit = runBlocking {
        val c = marked("1"); server.no["GREETING"] = null
        MailHub.recheck(listOf(c)); assertTrue("without a server it goes on as any mailbox", c.ready())
        server.no.clear(); assertNull(look(c)); assertEquals(MailState.Connected, c.state())
        val d = marked("2"); d.store.update { it.copy(refusals = 1) }
        assertTrue("stopped before the answer", d.doubtful())
    }

    /** What the owner did by hand, opening the page, happens at the start of the app for all that Caboose may try by itself. */
    @Test fun theStartOfTheAppTriesEveryMailboxThatIsNotConnected(): Unit = runBlocking {
        val l = listOf("Failed:PasswordRefused", "Failed:Other", "Failed:Cert", "Failed:RefusedOnce", "Offline", "Slow", "NeedsSignIn", "Checking").mapIndexed { i, s ->
            marked("$i").also { c -> c.store.update { it.copy(state = s, checkedAt = now - 40 * minute) } } }
        val off = marked("off").also { c -> c.store.update { it.copy(state = "Disabled") } }
        assertFalse("not before each job", MailHub.recheck(l.slice(1..5)))
        assertTrue(MailHub.recheck(l + off, start = true))
        for (c in l) assertEquals(MailState.Connected, c.state()); assertEquals(MailState.Disabled, off.state()); assertEquals(l.size, server.logins)
        assertFalse(MailHub.recheck(l + off, start = true))
    }

    @Test fun aWrongPasswordIsNotTriedAtAnyLaterStart(): Unit = runBlocking {
        val old = marked("1"); val c = core(); server.no["LOGIN"] = refused
        repeat(12) { MailHub.recheck(listOf(old), start = true); now += 40 * minute }
        assertEquals("the mark of an old version gets one try", 1, server.logins); assertEquals(MailState.Failed(Fault.PasswordRefused), old.state())
        look(c); now += 31 * minute; look(c); assertEquals(3, server.logins)
        repeat(12) { MailHub.recheck(listOf(c), start = true); now += 40 * minute }
        assertEquals("one that was refused twice waits for the person", 3, server.logins); assertEquals(MailState.Failed(Fault.PasswordRefused), c.state())
    }

    // From the real list of accounts to the notices that stand on the phone.
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun accounts() = MailAccounts(ctx, PlainBox(), { now }, server::client)
    private fun notices() = shadowOf(ctx.getSystemService(android.app.NotificationManager::class.java)).allNotifications.count { it.extras.getCharSequence("android.title").toString() == "Mail needs you" }

    /** The job skips a mailbox that is marked, so whoever marks it has to say so. */
    @Test fun whoeverIsRefusedTheSecondTimeTellsThePersonOnce(): Unit = runBlocking {
        shadowOf(ctx).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val tries: List<Pair<String, suspend (MailCore) -> Unit>> = listOf(
            "a search in a chat" to { c -> runCatching { MailHub.backend(c).list("inbox", "ALL", 5) } },
            "the start of the app" to { c -> MailHub.recheck(listOf(c), start = true) },
            "the page" to { c -> runCatching { MailHub.check(c, tap = false) } })
        for ((name, one) in tries) {
            val c = accounts().save(acct, "", now); server.no["LOGIN"] = refused
            look(c); assertEquals(name, 0, notices())
            now += 31 * minute; one(c); assertEquals(name, 1, notices()); assertFalse(name, c.ready())
            look(c); runCatching { MailHub.check(c) }; assertEquals("$name, one for each cause", 1, notices())
            server.no.clear(); MailHub.check(c); server.no["LOGIN"] = refused; look(c); now += 31 * minute; one(c); assertFalse(c.ready())
            assertTrue("$name, and again after it had worked", c.store.value.faultNotified == "PasswordRefused")
            MailNotif.forget(ctx, c.id); server.no.clear(); accounts().remove(c.id)
        }
    }

    @Test fun nobodyIsToldOfWhatIsTriedAgain() {
        shadowOf(ctx).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        for ((where, answer) in listOf("LOGIN" to null, "LOGIN" to "NO [UNAVAILABLE] x", "LOGIN" to "NO [LIMIT] x", "GREETING" to null, "EXAMINE" to "NO [SERVERBUG] x")) {
            val c = accounts().save(acct, "", now); server.no.clear(); server.no[where] = answer
            repeat(4) { look(c); now += 31 * minute }
            assertEquals("$where $answer", 0, notices()); assertEquals("", c.store.value.faultNotified)
        }
    }

    /** What the person does while a try is on its way stands, whatever comes of the try. */
    @Test fun aTryWritesNothingOverWhatThePersonDidMeanwhile(): Unit = runBlocking {
        for (answer in listOf(null, refused)) {
            var during: (MailCore) -> Unit = {}; lateinit var c: MailCore
            fun new(id: String) = marked(id, connect = { a -> during(c); server.client(a) })
            server.no.clear(); if (answer != null) server.no["LOGIN"] = answer
            c = new("1"); during = { it.setState(MailState.Disabled, now) }
            MailHub.recheck(listOf(c), start = true); assertEquals("switched off, $answer", MailState.Disabled, c.state())
            c = new("2"); c.store.update { it.copy(refusals = 1) }; during = { it.reauth(acct.copy(secret = "new"), now) }
            MailHub.recheck(listOf(c), start = true); assertEquals("a new password, $answer", MailState.Connected, c.state()); assertEquals(0, c.store.value.refusals)
            c = new("3"); during = { it.remove() }
            MailHub.recheck(listOf(c), start = true); assertNull("removed, $answer", c.state())
        }
        // The list of the start is minutes old when the last one has its turn.
        server.no.clear(); server.logins = 0; lateinit var second: MailCore
        val first = marked("4", connect = { a -> second.setState(MailState.Disabled, now); server.client(a) }); second = marked("5")
        MailHub.recheck(listOf(first, second), start = true)
        assertEquals(MailState.Connected, first.state()); assertEquals(MailState.Disabled, second.state()); assertEquals(1, server.logins)
        assertTrue(runCatching { MailHub.check(second) }.isFailure); assertEquals(MailState.Disabled, second.state())
    }

    /** Some servers never say that a password is wrong. */
    @Test fun aServerThatNeverAnswersOffersBothWaysAfterSomeHours() {
        for (answer in listOf(null, "NO [UNAVAILABLE] x", "NO [CONTACTADMIN] x")) {
            val c = core(); server.no.clear(); server.no["LOGIN"] = answer; val began = now
            while (now - began < 180 * minute) { look(c); MailLogic.rowView(c, now).let { assertNull(it.action); assertTrue(it.again) }; now += 31 * minute }
            now += 60 * minute; look(c)
            MailLogic.rowView(c, now).let { v ->
                assertEquals("$answer", "Replace password", v.action); assertTrue(v.again); assertEquals(LampTone.Amber, v.tone); assertEquals("WAITING", v.tag)
                assertTrue(v.line, v.line.startsWith("Gmail has not answered since ") && "refused" !in v.line)
            }
            assertTrue("it is still tried", c.ready())
            server.no["EXAMINE"] = "NO [SERVERBUG] x"; server.no.remove("LOGIN"); now += 31 * minute; look(c)
            assertNull("it let Caboose in", MailLogic.rowView(c, now).action)
        }
    }

    @Test fun tryAgainAsksAtOnceAndSaysWhatCame(): Unit = runBlocking {
        val c = core(); server.no["LOGIN"] = refused; look(c); now += 31 * minute; look(c); assertFalse(c.ready())
        MailLogic.rowView(c, now).let { assertTrue(it.again); assertEquals("Replace password", it.action); assertEquals(LampTone.Red, it.tone) }
        assertEquals(Fault.PasswordRefused, runCatching { MailHub.check(c) }.exceptionOrNull().let { (it as MailException).fault }); assertEquals(3, server.logins); assertFalse(c.ready())
        server.no.clear(); var works = false
        assertEquals(3, MailHub.check(c) { works = true }); assertTrue(works && c.ready()); assertEquals(0, c.store.value.refusals)
    }

    @Test fun aRefusedOAuthSignInGetsASecondTryToo() {
        val no = "+ e30=\r\nA1 NO [AUTHENTICATIONFAILED] Invalid credentials\r\n"; var tries = 0
        val c = open { tries++; ImapClient(ScriptedWire(no)).also { w -> w.authenticateXoauth2(it.username, it.secret) } }
        c.connect(acct.copy(kind = AccountKind.imap_oauth, oauth = "google", refresh = "R", expiresAt = Long.MAX_VALUE))
        look(c); assertTrue(c.ready()); now += 31 * minute
        look(c); assertEquals(MailState.NeedsSignIn, c.state()); assertEquals(2, tries)
    }

    @Test fun aNewPasswordForgetsWhatTheOldOneMet() {
        val c = core(); server.no["LOGIN"] = refused; look(c); now += 31 * minute; look(c)
        server.no.clear(); c.reauth(acct.copy(secret = "new"), now)
        assertNull(look(c)); assertEquals(0, c.store.value.refusals)
    }

    /** What was just typed is said to be wrong at once: it goes to the server without the door, see MailHub.verify. */
    @Test fun aTypedPasswordIsWrongAtOnce() {
        server.no["LOGIN"] = refused
        assertEquals(Fault.PasswordRefused, fault { server.client(acct) })
        server.no["LOGIN"] = "NO nein"
        assertEquals(Fault.PasswordRefused, fault { server.client(acct) })
    }

    @Test fun nothingThatIsTriedAgainIsRed() {
        for (s in listOf(MailState.Offline, MailState.Slow, MailState.Failed(Fault.Other), MailState.Failed(Fault.RefusedOnce))) assertEquals("$s", LampTone.Amber, MailLogic.rowView(s, "Gmail", now, now).tone)
        assertEquals(ConnState.On, ConnRules.mailRow("mail:1", "me@example.test", MailState.Failed(Fault.RefusedOnce)).state)
        assertEquals(MailState.Failed(Fault.RefusedOnce), MailState.parse(MailState.write(MailState.Failed(Fault.RefusedOnce))))
    }
}
