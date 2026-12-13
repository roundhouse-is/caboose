package app.caboose.calls

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Numbers in names are the test vectors of docs/design/calls.md. Vectors 10 and 20 to 29 belong to slices that are not built. */
class CallsTest {
    private val dialer = "com.example.dialer"
    private val rec = MissedCalls(dialer)
    private val sam = CallPerson("p1", "Sam", "+15550100")
    private val people = listOf(sam)
    private fun sig(category: String? = null, channel: String? = null, pkg: String = dialer) = CallSignals(pkg, category, channel)

    // Recognition
    @Test fun v1_category() {
        assertEquals(CallKind.Missed, rec.classify(sig("missed_call")))
        assertEquals(sam, rec.match(CallWho("Missed call", "Sam"), people))
    }
    @Test fun v2_channelOnly() = assertEquals(CallKind.Missed, rec.classify(sig(channel = "TelecomMissedCalls")))
    @Test fun v3_otherLanguage() {
        assertEquals(CallKind.Missed, rec.classify(sig("missed_call")))
        assertEquals(sam, rec.match(CallWho("Verpasster Anruf", "sam "), people))
    }
    @Test fun v4_titleWordsDoNotCount() = assertEquals(CallKind.Unrecognised, rec.classify(sig(channel = "general")))
    @Test fun v5_otherAppIsIgnored() {
        assertEquals(CallKind.Ignore, rec.classify(sig("missed_call", pkg = "com.example.game")))
        assertNull(rec.source("com.example.game"))
    }
    @Test fun v6_notPicked() = assertNull(rec.match(CallWho("Missed call", "Alex"), people))
    @Test fun v7_partOfAName() {
        assertNull(rec.match(CallWho("Missed call", "Sam Smith"), people))
        assertEquals("part", rec.place(CallWho("Missed call", "Sam Smith"), people))
    }
    @Test fun v8_numberDiffers() {
        assertNull(rec.match(CallWho("Missed call", "Sam", tel = "tel:+15550199"), people))
        assertEquals(sam, rec.match(CallWho("Missed call", "Sam", tel = "tel:%2B15550100"), people))
        assertEquals(sam, rec.match(CallWho("Missed call", "Sam", tel = "tel:5550100"), people))
    }
    @Test fun v9_ongoingAndSummaryAreIgnored() {
        assertEquals(CallKind.Ignore, rec.classify(sig("call").copy(callType = 2, ongoing = true)))
        assertEquals(CallKind.Ignore, rec.classify(sig("missed_call").copy(ongoing = true)))
        assertEquals(CallKind.Ignore, rec.classify(sig("missed_call").copy(groupSummary = true)))
    }
    /** Slice 2 is not built, so a ringing call is nothing to act on and not a sign that the phone app is unreadable. */
    @Test fun ringingIsIgnored() = assertEquals(CallKind.Ignore, rec.classify(sig("call").copy(callType = 1)))
    @Test fun telecomAndWhatsAppAreSources() {
        assertEquals(CallApp.Phone, rec.source(MissedCalls.TELECOM))
        assertEquals(CallKind.Missed, rec.classify(sig(channel = "TelecomMissedCalls", pkg = MissedCalls.TELECOM)))
        assertEquals(CallApp.WhatsApp, rec.source("com.whatsapp"))
        assertEquals(CallKind.Missed, rec.classify(sig("missed_call", pkg = "com.whatsapp")))
        assertEquals(CallKind.Ignore, rec.classify(sig("msg", pkg = "com.whatsapp")))
    }
    @Test fun noDialerMeansNoPhoneSource() = assertNull(MissedCalls(null).source(dialer))
    @Test fun nameMayBeInTheTitleOrThePeopleListAndHoldDirectionMarks() {
        assertEquals(sam, rec.match(CallWho("Sam", "Mobile"), people))
        assertEquals(sam, rec.match(CallWho("Missed call", "", listOf("Sam")), people))
        assertEquals(sam, rec.match(CallWho("Missed call", "⁨Sam⁩"), people))
    }
    @Test fun switchedOffPersonNeverMatches() = assertNull(rec.match(CallWho(text = "Sam"), listOf(sam.copy(followUp = false))))
    @Test fun aPersonWithoutANumberMatchesByName() {
        val p = sam.copy(number = "")
        assertEquals(p, rec.match(CallWho(text = "Sam", tel = "tel:+15550199"), listOf(p)))
    }

    // Debug line
    @Test fun debugLineHoldsNoNumber() {
        val l = MissedCalls.line(sig("msg", "chat_15550100@s.example", "com.whatsapp"), CallKind.Ignore, "none")
        assertFalse(l.contains("15550100")); assertTrue(l.contains("cat=msg")); assertTrue(l.contains("chat_#@"))
        assertTrue(MissedCalls.line(sig("missed_call", "phone_missed_call"), CallKind.Missed, rec.place(CallWho(text = "Sam"), people)).endsWith("-> Missed picked=text"))
    }

    // New call or the same notice again
    @Test fun rePostedNoticeIsNotANewCall() {
        val s = CallSightings(); val t = 1_800_000_000_000L
        assertTrue(s.isNew("k", t, t + 5_000))
        assertFalse(s.isNew("k", t, t + 60_000))
        assertFalse(s.isNew("k", t + 4_000, t + 61_000))
        assertTrue(s.isNew("k", t + 200_000, t + 200_000))
        assertTrue(s.isNew("k2", t + 200_000, t + 200_000))
    }
    @Test fun oldNoticePostedAfterARestartIsNotANewCall() = assertFalse(CallSightings().isNew("k", 1_800_000_000_000L, 1_800_000_000_000L + 3_600_000))

    // Hold
    private fun step(at: Long, count: Int = 1, gone: Boolean = false, wrote: Boolean = false, exact: Boolean = true) =
        FollowUp.step(0, count, at, gone, wrote, exact)
    @Test fun v11_hold() { assertEquals(Step.Wait(120_000), step(60_000)); assertEquals(Step.Card(1), step(120_000)) }
    @Test fun v12_clearedInTheHold() = assertEquals(Step.Drop(DropReason.Cleared), step(60_000, gone = true))
    @Test fun v13_wroteInTheHold() = assertEquals(Step.Drop(DropReason.Folded), step(90_000, wrote = true))
    @Test fun v14_noExactAlarms() = assertEquals(Step.Card(1), step(0, exact = false))
    @Test fun v15_twice() {
        assertEquals(Step.Card(2), step(200_000, count = 2))
        assertEquals("You missed Sam, 2 calls", FollowUp.title("Sam", 2)); assertEquals("You missed Sam", FollowUp.title("Sam", 1))
    }

    // Links
    @Test fun v16_smsLinkHoldsTheNumberOnly() = assertEquals("smsto:+15550100", CallLinks.sms("+1 555-0100"))
    @Test fun v17_whatsAppLink() = assertEquals("https://wa.me/15550100?text=Yes%20%26%20no%3F", CallLinks.whatsApp("+1 555-0100", "Yes & no?"))
    @Test fun v18_noCountryCode() = assertNull(CallLinks.whatsApp("0555 0100", "x"))

    // Reminder
    private fun labels(h: Int, m: Int) = RemindAt.choices(ZonedDateTime.of(2026, 1, 5, h, m, 0, 0, ZoneId.of("UTC"))).map { it.first }
    @Test fun v19_reminderChoices() {
        assertEquals(listOf("30 min", "1 hour", "Tomorrow 09:00"), labels(19, 30))
        assertEquals("Tonight 19:00", labels(12, 0).last()); assertEquals("Tomorrow 09:00", labels(19, 0).last())
    }

    // States
    private fun label(s: CallsState, granted: Boolean = true) = s.label(granted, dialer, 1_000)
    private val set = CallsState(on = true, consented = true, people = people)
    @Test fun nothingClaimsToWorkBeforeAMissedCallWasRecognised() {
        assertEquals(CallsLabel.Off, label(CallsState())); assertEquals(CallsLabel.NeedsAccess, label(set, granted = false))
        assertEquals(CallsLabel.PickPeople, label(set.copy(people = listOf(sam.copy(followUp = false)))))
        assertEquals(CallsLabel.Paused, label(set.copy(pausedUntil = 2_000)))
        assertEquals(CallsLabel.NotConfirmed, label(set))
        assertTrue(CallsCopy.state(CallsLabel.NotConfirmed, 1, "").contains("No missed call has been seen"))
        assertEquals(CallsLabel.NotConfirmed, label(set.copy(recognised = mapOf("com.whatsapp" to 1L, "com.example.old" to 1L))))
        assertEquals(CallsLabel.Watching, label(set.copy(recognised = mapOf(dialer to 1L))))
    }
    @Test fun hiddenCallsAreCountedByTheDayAndReplaceTheBlame() {
        val st = CallsState().hide("d1").hide("d1")
        assertEquals(2, st.hiddenToday("d1")); assertEquals(0, st.hiddenToday("d2")); assertEquals(1, st.hide("d2").hiddenToday("d2"))
        assertNotNull(CallsCopy.proof(seen = true, matched = false, hiddenToday = 0)); assertNull(CallsCopy.proof(seen = true, matched = false, hiddenToday = 1))
        assertNull(CallsCopy.proof(seen = false, matched = false, hiddenToday = 0)); assertNull(CallsCopy.proof(seen = true, matched = true, hiddenToday = 0))
    }
    @Test fun threeUnreadNoticesAreAFaultUntilOneIsRecognised() {
        val odd = OddNotice(dialer, "none", "general")
        assertEquals(CallsLabel.NotConfirmed, label(set.copy(odd = listOf(odd, odd))))
        assertEquals(CallsLabel.Fault, label(set.copy(odd = listOf(odd, odd, odd))))
        assertEquals(CallsLabel.Watching, label(set.copy(odd = listOf(odd, odd, odd), recognised = mapOf(dialer to 1L))))
    }

    // Wording
    @Test fun promptHoldsNoNumberAndAConstantSystemText() {
        val a = CallPrompt.messages(sam.name, "12:41").toString()
        assertFalse(a.contains("5550100")); assertTrue(a.contains("Sam")); assertFalse(CallPrompt.SYSTEM.contains("Sam"))
        assertEquals(a.substringBefore("},{"), CallPrompt.messages("Kim", "09:00").toString().substringBefore("},{"))
    }
    @Test fun noCopyClaimsThatATextWasSentOrACallPlaced() {
        assertTrue(CallEvent.entries.none { it.word.contains("sent", true) || it.word.contains("dialled", true) })
    }
    @Test fun logIsBoundedAndRetained() {
        val day = 86_400_000L; val now = 100 * day
        val l = listOf(CallLog(now - 40 * day, "Old", CallEvent.Missed)) + List(400) { CallLog(now, "Sam", CallEvent.Missed) }
        assertEquals(300, CallStore.bound(l, now, 30).size); assertTrue(CallStore.bound(l, now, 30).none { it.name == "Old" })
    }
}
