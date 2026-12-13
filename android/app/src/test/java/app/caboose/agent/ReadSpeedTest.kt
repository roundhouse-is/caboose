package app.caboose.agent

import app.caboose.agent.ReadSpeed.Seen
import app.caboose.net.ChatEvent
import org.junit.Assert.*
import org.junit.Test

class ReadSpeedTest {
    private fun at(vararg s: Seen) = ReadSpeed.point(s.toList(), usual = 92_000, least = 66_000, most = 700_000)
    private val slow = Seen(6_000, 30_000, true)

    @Test fun nothingKnownChangesNothing() { assertEquals(92_000, at()); assertEquals("one can be chance", 92_000, at(slow)) }
    @Test fun aSlowReaderIsTidiedEarlyButNotBelowTheLeast() {
        assertEquals(66_000, at(slow, slow))
        assertEquals(80_000, at(Seen(40_000, 30_000, true), Seen(40_000, 31_000, true)))
    }
    @Test fun oneQuickAnswerShowsThatTheOthersOnlyWaited() = assertEquals(92_000, at(slow, slow, slow, Seen(6_000, 5_000, true)))
    @Test fun aShortWaitIsNotSlow() = assertEquals("thinking that is not sent", 92_000, at(Seen(4_000, 10_000, true), Seen(4_000, 12_000, true)))
    @Test fun aQuickReaderMayGoOnToWhatTheWindowAllows() {
        assertEquals(300_000, at(Seen(10_000, 2_000, true), Seen(10_000, 4_000, true)))
        assertEquals(700_000, at(Seen(50_000, 1_000, true), Seen(50_000, 1_000, true)))
    }
    @Test fun withoutAWordAboutTheCacheAnAnswerShowsSlownessOnly() {
        assertEquals(92_000, at(Seen(50_000, 1_000, false), Seen(50_000, 1_000, false)))
        assertEquals(66_000, at(slow.copy(told = false), slow.copy(told = false)))
        assertEquals(92_000, at(slow, slow, Seen(50_000, 1_000, false)))
    }
    @Test fun aSmallWindowIsNeverRaisedPastItself() =
        assertEquals(5_734, ReadSpeed.point(listOf(Seen(5_000, 100, true), Seen(5_000, 100, true)), 5_734, 4_200, 5_734))

    @Test fun onlyWhatWasReadAnewCounts() {
        assertEquals(Seen(5_000, 900, true), ReadSpeed.seen(ChatEvent.Usage(30_000, 25_000, 4), 900))
        assertNull(ReadSpeed.seen(ChatEvent.Usage(30_000, 29_000, 4), 900)); assertNull(ReadSpeed.seen(ChatEvent.Usage(30_000, 0, 4), 0))
    }
    @Test fun theClockStopsAtTheFirstWordAndNotAtTheUsage() {
        var t = 100L; val c = ReadSpeed.Clock { t }
        t = 2_100; c.on(ChatEvent.Reasoning("Hm")); t = 9_000; c.on(ChatEvent.Delta("Hi")); c.on(ChatEvent.Usage(8_000, 0, 2, told = false)); c.on(ChatEvent.Usage(8_000, 1_000, 2)); c.on(ChatEvent.Done("stop", "m"))
        assertEquals(Seen(7_000, 2_000, true), c.seen())
        assertNull("an answer without a word", ReadSpeed.Clock { t }.also { it.on(ChatEvent.Usage(8_000, 0, 0)); t += 5; it.on(ChatEvent.Done("stop", "m")) }.seen())
    }
    @Test fun theLastFewAreKeptForAWeek() {
        val all = (1..6).fold(emptyList<Seen>()) { l, i -> ReadSpeed.add(l, Seen(4_000 + i, i.toLong(), i % 2 == 0)) }
        assertEquals(listOf(4_003, 4_004, 4_005, 4_006), all.map { it.tokens })
        assertEquals(all, ReadSpeed.read(ReadSpeed.write(all, 10), 11)); assertEquals(emptyList<Seen>(), ReadSpeed.read(ReadSpeed.write(all, 10), 11 + ContextWindow.TTL_MS))
        assertEquals(emptyList<Seen>(), ReadSpeed.read("nonsense", 0)); assertEquals(emptyList<Seen>(), ReadSpeed.read(null, 0))
    }
}
