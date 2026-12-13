package app.caboose.messages

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class PeopleTest {
    private fun w(name: String, app: MsgApp = MsgApp.WhatsApp, conv: String = "c-$name", at: Long = 1, group: Boolean = false) = Writer(name, app, group, conv, "key", at)
    private val sam = Contact("c1", "Sam").bind(MsgApp.WhatsApp, "c-Sam")

    @Test fun thePickerOffersNewPeopleNewestFirstAndOnce() {
        val out = Writers.offer(listOf(w("Kim", at = 5), w("Sam", at = 9), w("Ada", at = 8), w("Kim", at = 7), w(" ")), listOf(sam))
        assertEquals(listOf("Ada" to 8L, "Kim" to 7L), out.map { it.name to it.at })
    }
    @Test fun oneNameInTwoAppsIsTwoLines() = assertEquals(2, Writers.offer(listOf(w("Kim"), w("Kim", MsgApp.Sms)), emptyList()).size)
    @Test fun choosingFillsInAppKindAndConversation() {
        val c = w("Kim", MsgApp.Sms, "7", group = true).contact()
        assertEquals(setOf(MsgApp.Sms), c.apps); assertTrue(c.group); assertEquals("7", c.conv(MsgApp.Sms)); assertFalse(c.auto.on)
    }
    @Test fun aSecondAppJoinsThePersonAndKeepsWhatWasSet() {
        val set = sam.copy(style = "short")
        val out = Writers.add(listOf(set), w("sam", MsgApp.Sms, "7").contact())
        assertEquals(1, out.size); assertEquals("short", out[0].style)
        assertSame(out[0], Matcher.find(out, MsgApp.WhatsApp, "Sam", "c-Sam")); assertSame(out[0], Matcher.find(out, MsgApp.Sms, "Sam", "7"))
        assertNull(Matcher.find(out, MsgApp.Sms, "Sam", "c-Sam"))
    }
    @Test fun twoConversationsInOneAppAreTwoPeople() = assertEquals(2, Writers.add(listOf(sam), w("Sam", conv = "other").contact()).size)
    @Test fun addingTwiceChangesNothing() = assertEquals(listOf(sam), Writers.add(listOf(sam), w("Sam").contact()))
    @Test fun aContactStoredWithTheOldSingleIdStillMatches() {
        val old = Contact("c2", "Kim", convId = "k")
        assertNotNull(Matcher.find(listOf(old), MsgApp.WhatsApp, "Kim", "k")); assertNull(Matcher.find(listOf(old), MsgApp.WhatsApp, "Kim", "x"))
        assertEquals("k", old.with(MsgApp.Sms, "7").conv(MsgApp.WhatsApp))
    }
    @Test fun aHiddenMessageIsTracedByItsConversationOnly() {
        assertEquals(sam, Matcher.byConversation(listOf(sam), MsgApp.WhatsApp, "c-Sam"))
        assertNull(Matcher.byConversation(listOf(sam), MsgApp.Sms, "c-Sam"))
        assertNull(Matcher.byConversation(listOf(Contact("c3", "Kim")), MsgApp.WhatsApp, ""))
    }

    // names
    @Test fun invisibleMarksAndSpacesDoNotPartAName() {
        assertTrue(Names.same("⁨Nora  Vik⁩", "nora vik")); assertFalse(Names.same("Nora", "Nora Vik"))
    }
    @Test fun oneNumberWrittenInTwoWaysIsOneSender() {
        assertTrue(Names.same("(555) 123-4567", "5551234567")); assertTrue(Names.same("+1 555 123 4567", "(555) 123-4567"))
        assertFalse(Names.same("5551234567", "5551234568")); assertFalse(Names.same("1234567", "5551234567"))
    }
    @Test fun aNumberIsToldFromAName() {
        assertTrue(Names.isPhone("(555) 123-4567")); assertTrue(Names.isPhone("+1 555 123 4567")); assertFalse(Names.isPhone("Sam 2")); assertFalse(Names.isPhone("Sam 5551234567"))
    }
    @Test fun theUsersOwnLineIsNotAMessageToAnswer() {
        assertTrue(Names.own(null, null, "You", null)); assertTrue(Names.own("You", null, "You", null)); assertTrue(Names.own("Me", "k", "You", "k"))
        assertFalse(Names.own("Maria", null, "You", null)); assertFalse(Names.own("You", "maria", "You", "me")); assertFalse(Names.own("", null, "", null))
    }

    // hidden by the system
    @Test fun hiddenIsTheSystemsOwnLine() {
        assertTrue(Hidden.hides("Messages", "Sensitive content hidden", "Messages", "Sensitive content hidden"))
        assertFalse(Hidden.hides("Messages", "Hello", "Messages", "Sensitive content hidden"))
        assertTrue(Hidden.hides("Messages", "?", "Messages", "")); assertFalse(Hidden.hides("Nora", "?", "Messages", ""))
    }
    @Test fun onlyARecentNoticeCounts() {
        assertTrue(Hidden.fresh(1_000_000, 1_060_000)); assertTrue(Hidden.fresh(0, 1_060_000)); assertFalse(Hidden.fresh(1_000_000, 1_200_000))
    }
    @Test fun theCountIsSaidInWords() {
        assertNull(Hidden.today(0, "message")); assertTrue(Hidden.today(1, "message")!!.contains("1 message today")); assertTrue(Hidden.today(2, "missed call")!!.contains("2 missed calls today"))
    }

    // what the screens say
    @Test fun aPersonIsDescribedByWhatReallyHappens() {
        val now = 10 * Limits.COOLING_MS
        fun say(c: Contact, rules: List<Rule> = emptyList(), exact: Boolean = true) = Say.person(c, rules, now, exact)
        val auto = sam.copy(auto = AutoSend(true, "x", enabledAt = 1))
        assertEquals("Drafts every reply", say(sam)); assertEquals("No drafts", say(sam.copy(draft = false))); assertEquals("No drafts for groups", say(sam.copy(group = true)))
        assertEquals("Drafts by your rules", say(sam, listOf(Rule("r", "c1")))); assertEquals("Sends without asking", say(auto))
        assertEquals("Drafts now, sends from tomorrow", say(auto.copy(auto = auto.auto.copy(enabledAt = now - 1000))))
        assertFalse(say(auto, exact = false).contains("Sends")); assertEquals("Drafts every reply", say(auto.copy(apps = setOf(MsgApp.Sms))))
    }
    @Test fun autoSendIsSaidWithItsLimits() {
        assertEquals("At most 3 replies a day. You have 30 seconds to stop each one. None from 22:00 to 07:00.", Say.limits(AutoSend()))
        assertEquals("At most 1 reply a day. You have 2 minutes to stop each one.", Say.limits(AutoSend(dailyCap = 1, undoSecs = 120, quiet = null)))
    }
    @Test fun historySaysOneLineForAMessageThatWasReadAndDrafted() {
        fun e(at: Long, who: String, ev: Event, note: String = "", undo: Int = 0) = LogEntry(at, who, MsgApp.Sms, ev, note = note, undoSecs = undo)
        val log = listOf(e(0, "Sam", Event.Read), e(1_000, "Kim", Event.Read), e(2_000, "Sam", Event.Drafted, "auto"), e(500_000, "Kim", Event.Drafted))
        assertEquals(listOf("Kim" to Event.Drafted, "Sam" to Event.Drafted, "Kim" to Event.Read), Say.history(log).map { it.contact to it.event })
        assertEquals("Drafted", Say.event(log[2])); assertEquals("Drafted, to be sent after 30 seconds", Say.event(e(1, "Sam", Event.Drafted, "x", 30)))
        assertEquals("Not sent. Cancelled by you", Say.event(e(1, "Sam", Event.Cancelled, "Cancelled by you")))
    }
    @Test fun untilTomorrowIsSevenInTheMorning() {
        val z = ZoneId.of("Europe/Vienna")
        fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 3, d, h, m, 0, 0, z).toInstant().toEpochMilli()
        assertEquals(at(11, 7), Pause.tomorrow(at(10, 23, 50), z)); assertEquals(at(11, 7), Pause.tomorrow(at(10, 1), z))
        assertEquals("over the change to summer time", at(29, 7), Pause.tomorrow(at(28, 20), z))
    }

    // the request
    @Test fun styleGoesInTheUserTurnOnlyWhenSet() {
        assertFalse(Prompt.user("Sam", MsgApp.Sms, "", "hi").contains("Style"))
        val m = Prompt.messages("Sam", MsgApp.Sms, "", "hi", "very formal")
        assertTrue(m[1].toString().contains("Style: very formal")); assertFalse(m[0].toString().contains("very formal"))
    }
}
