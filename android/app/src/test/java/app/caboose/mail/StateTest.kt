package app.caboose.mail

import app.caboose.net.Scored
import app.caboose.net.Word
import app.caboose.net.scored
import app.caboose.ui.AddressRoute
import app.caboose.ui.LampTone
import app.caboose.ui.MailLogic
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SyncTest {
    @Test fun changedUidValidityResetsToNowWithoutReplay() {
        val p = Sync.plan(Watermark(5, 100), Mailbox(50, 6, 900))
        assertTrue(p.reset); assertEquals(899, p.afterUid)
    }

    @Test fun firstRunStartsFromNow() {
        val p = Sync.plan(null, Mailbox(50, 6, 900))
        assertTrue(p.reset); assertEquals(899, p.afterUid)
    }

    @Test fun sameValidityContinuesFromTheWatermark() {
        val p = Sync.plan(Watermark(6, 100), Mailbox(50, 6, 900))
        assertFalse(p.reset); assertEquals(100, p.afterUid)
    }

    @Test fun catchUpReadsThreeDaysAndFiftyNewest() {
        val now = 1_800_000_000_000L
        val hour = 3_600_000L
        val five = (1..120).map { header(it.toLong(), dateMs = now - (120 - it) * hour) }   // 5 days, one an hour
        val got = Sync.catchUp(five, now)
        assertEquals(50, got.size)
        assertTrue(got.all { it.dateMs >= now - 3 * 86_400_000L })
        assertEquals(71L, got.first().uid); assertEquals(120L, got.last().uid)
        val few = Sync.catchUp(five.takeLast(10), now)
        assertEquals(10, few.size)
    }

    @Test fun watermarkOnlyMovesForward() {
        assertEquals(10, Sync.advance(10, emptyList())); assertEquals(30, Sync.advance(10, listOf(20, 30, 25)))
    }

    @Test fun backoffDoublesFromFifteenMinutesToFourHours() {
        var m = 0; val seen = ArrayList<Int>()
        repeat(7) { m = Sync.backoff(m); seen += m }
        assertEquals(listOf(30, 60, 120, 240, 240, 240, 240), seen)
        assertTrue(Sync.due(100, 100)); assertFalse(Sync.due(101, 100))
    }

    @Test fun oneNotificationPerFaultCause() {
        assertTrue(Sync.shouldNotifyFault("", "Cert")); assertFalse(Sync.shouldNotifyFault("Cert", "Cert")); assertTrue(Sync.shouldNotifyFault("Cert", "Slow"))
    }
}

class RulesTest {
    private class J(override val hasDecision: Boolean, override val hasSmall: Boolean, val score: Double? = null, val yes: Boolean? = null, val none: Scored = Scored.Silent) : Judge {
        var decisions = 0; var smalls = 0
        override suspend fun decide(condition: String, wrapped: String): Scored { decisions++; return score?.let { scored(it) } ?: none }
        override suspend fun small(condition: String, wrapped: String): Word? { smalls++; return yes?.let { if (it) Word.Yes else Word.No } }
    }
    private fun eval(r: WatchRule, h: Header, j: Judge) = runBlocking { Rules.evaluate(r, h, { "wrapped" }, j) }

    @Test fun codeOnlyRuleDoesNotCallAModel() {
        val j = J(true, true, 0.9)
        assertEquals(RuleOutcome.NoMatch, eval(WatchRule("r", "r", from = "alice"), header(1, from = "bob@x.example"), j))
        assertEquals(0, j.decisions + j.smalls)
        assertEquals(RuleOutcome.Match, eval(WatchRule("r", "r", from = "alice"), header(1, from = "alice@x.example"), j))
        assertEquals(0, j.decisions + j.smalls)
    }

    @Test fun textConditionWithoutAnyModelNeedsAModel() {
        assertEquals(RuleOutcome.NeedsModel, eval(WatchRule("r", "r", from = "visa", textCondition = "asks me for a document"), header(1, from = "visa@visa.example"), J(false, false)))
    }

    @Test fun lateDecisionModelIsNoMatchAndRetried() {
        assertEquals(RuleOutcome.Late, eval(WatchRule("r", "r", textCondition = "asks me for a document"), header(1), J(true, true, null)))
    }

    @Test fun aServerWithoutTheApiAsksTheSmallModelAtOnce() {
        val r = WatchRule("r", "r", textCondition = "c")
        assertEquals(RuleOutcome.Match, eval(r, header(1), J(true, true, null, yes = true, none = Scored.Missing)))
        assertEquals(RuleOutcome.NeedsModel, eval(r, header(1), J(true, false, null, none = Scored.Missing)))
    }

    @Test fun decisionThresholds() {
        val r = WatchRule("r", "r", textCondition = "c")
        assertEquals(RuleOutcome.Match, eval(r, header(1), J(true, false, 0.8)))
        assertEquals(RuleOutcome.NoMatch, eval(r, header(1), J(true, true, 0.1)))
        assertEquals(RuleOutcome.Match, eval(r, header(1), J(true, true, 0.5, yes = true)))
        assertEquals(RuleOutcome.NoMatch, eval(r, header(1), J(true, true, 0.5, yes = false)))
        assertEquals(RuleOutcome.NoMatch, eval(r, header(1), J(true, false, 0.5)))
    }

    @Test fun smallModelWhenThereIsNoDecisionModel() {
        val r = WatchRule("r", "r", textCondition = "c"); val j = J(false, true, yes = true)
        assertEquals(RuleOutcome.Match, eval(r, header(1), j)); assertEquals(1, j.smalls); assertEquals(0, j.decisions)
    }

    @Test fun replyFromTheUserDoesNotCountAsAReply() {
        assertFalse(Rules.replied(listOf(header(1, from = "ME@example.test")), "me@example.test"))
        assertTrue(Rules.replied(listOf(header(1, from = "me@example.test"), header(2, from = "dana@work.example")), "me@example.test"))
    }
}

class StoreTest {
    private val acct = MailAccount(address = "me@example.test", imapHost = "imap.example.test", smtpHost = "smtp.example.test", secret = "hunter2-app-password", provider = "Other")

    @Test fun credentialsNeverPrint() {
        assertFalse(acct.toString().contains("hunter2")); assertFalse(acct.toString().contains("me@example.test"))
        assertFalse(MailPrefs().toString().contains("hunter2"))
    }

    @Test fun theSecretIsSealedAtRest() {
        val kv = MapKv(); val s = MailAuthStore(kv, PlainBox()); s.put(acct)
        assertTrue(kv.m.values.all { it.startsWith("sealed:") && !it.contains("hunter2") })
        assertEquals(acct, s.get())
    }

    @Test fun removalDeletesCredentialsRulesAndReminders() {
        val authKv = MapKv(); val stateKv = MapKv()
        val secrets = MailSecrets { 0L }
        val all = MailAccounts(authKv, stateKv, PlainBox(), secrets)
        val core = all.save(acct, "", 1)
        core.store.update { it.copy(rules = listOf(WatchRule("r", "x", from = "a")), reminders = listOf(Reminder("m", "r", "a@b.example", 1)), lastUid = 7) }
        val ref = secrets.put("123456", "code", core.id)
        MailTaint.note("x@y.example")
        all.remove(core.id)
        assertTrue(authKv.m.isEmpty()); assertEquals("only the number of the next account is left", setOf("next"), stateKv.m.keys)
        assertNull(core.state()); assertNull(core.account()); assertTrue(all.all.isEmpty())
        assertTrue(core.store.value.rules.isEmpty() && core.store.value.reminders.isEmpty())
        assertThrows(MailSecretException::class.java) { secrets.take(ref) }
        assertFalse(MailTaint.tainted("x@y.example"))
    }

    @Test fun aRestoredRecordThatCannotBeOpenedReadsAsSignedOut() {
        val kv = MapKv(); MailAuthStore(kv, PlainBox()).put(acct)
        val restored = MailCore(MailAuthStore(kv, LostBox()), MailStore(MapKv()))
        assertEquals(MailState.NeedsSignIn, restored.state()); assertNull(restored.account())
    }

    @Test fun reSignInKeepsRulesAndReminders() {
        val core = MailCore(MailAuthStore(MapKv(), PlainBox()), MailStore(MapKv()))
        core.connect(acct)
        core.store.update { it.copy(rules = listOf(WatchRule("r", "x", from = "a")), state = MailState.write(MailState.Failed(Fault.PasswordRefused))) }
        assertNull("no working credentials, no tools", core.account())
        core.reauth(acct.copy(secret = "new"), 5)
        assertEquals(1, core.store.value.rules.size); assertEquals("new", core.account()!!.secret)
        assertEquals(MailState.Connected, core.state())
    }

    @Test fun statesRoundTripAndOnlyDeadCredentialsDropTheTools() {
        listOf(MailState.Connected, MailState.Offline, MailState.Slow, MailState.Failed(Fault.Cert), MailState.Failed(Fault.PasswordRefused), MailState.NeedsSignIn, MailState.Disabled).forEach {
            assertEquals(it, MailState.parse(MailState.write(it)))
        }
        assertTrue(MailState.Offline.hasCredentials); assertTrue(MailState.Slow.hasCredentials); assertTrue(MailState.Connected.hasCredentials)
        assertFalse(MailState.NeedsSignIn.hasCredentials); assertFalse(MailState.Failed(Fault.PasswordRefused).hasCredentials); assertFalse(MailState.Disabled.hasCredentials)
    }

    @Test fun activityLogKeepsNoMailTextAndPrunes() {
        val s = MailStore(MapKv())
        s.update { it.copy(retentionDays = 7) }
        s.log(0, "Visa", "Matched"); s.log(10 * 86_400_000L, "Visa", "Matched")
        assertEquals(1, s.value.activity.size)
    }

    @Test fun backupRulesLeaveOutTheMailFiles() {
        for (f in listOf("backup_rules.xml", "data_extraction_rules.xml")) {
            val x = File("src/main/res/xml/$f").readText()
            assertTrue("$f mail_auth", x.contains("mail_auth.xml")); assertTrue("$f mail_state", x.contains("mail_state.xml"))
        }
    }

    @Test fun theAppsOwnBackupCarriesNoMailPreferences() {
        val src = File("src/main/java/app/caboose/data").listFiles()!!.filter { it.name.startsWith("Backup") }.joinToString { it.readText() }
        assertFalse(src.contains("mail_auth")); assertFalse(src.contains("mail_state")); assertFalse(src.contains("MailHub"))
    }

    @Test fun providerTableAndRoutes() {
        assertEquals("Gmail", (MailLogic.route("sam@gmail.com") as AddressRoute.Known).provider.name)
        assertEquals(AddressRoute.Microsoft, MailLogic.route("sam@outlook.com"))
        assertEquals(AddressRoute.Other, MailLogic.route("sam@own-domain.example"))
        assertEquals(AddressRoute.Invalid, MailLogic.route("not an address"))
        assertTrue(Providers.table.single { it.name == "iCloud" }.starttls)
    }

    @Test fun lampTable() {
        val now = 10 * 60_000L
        fun v(s: MailState, online: Boolean = false) = MailLogic.rowView(s, "Gmail", 6 * 60_000L, now, online)
        assertEquals(LampTone.Green, v(MailState.Connected).tone); assertEquals("Checked 4 min ago", v(MailState.Connected).line)
        assertEquals("Replace password", v(MailState.Failed(Fault.PasswordRefused)).action)
        assertEquals("Gmail refused the app password. It may have been revoked.", v(MailState.Failed(Fault.PasswordRefused)).line)
        assertNull("a certificate problem has no bypass", v(MailState.Failed(Fault.Cert)).action)
        assertEquals("Learn more", v(MailState.Failed(Fault.AppPasswordsOff)).action)
        assertEquals("OFFLINE", v(MailState.Offline).tag); assertEquals("SLOW", v(MailState.Slow).tag); assertEquals(LampTone.Grey, v(MailState.Disabled).tone)
        // "No connection" is for a phone that has none. With a network, the mailbox is the one that did not answer.
        assertEquals("No connection. Rules resume when it returns.", v(MailState.Offline).line)
        assertEquals("WAITING", v(MailState.Offline, online = true).tag); assertEquals("Gmail did not answer. Rules resume when it does.", v(MailState.Offline, online = true).line)
    }
}
