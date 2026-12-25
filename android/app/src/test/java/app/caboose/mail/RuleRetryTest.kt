package app.caboose.mail

import app.caboose.net.Scored
import app.caboose.net.Word
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** A mail whose rule got its answer too late: how the later looks end, and what the log of the rules says of it. */
class RuleRetryTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private val rule = WatchRule("r1", "Plumber", from = "plumber", textCondition = "says when he comes")
    private val core = MailCore(MailAuthStore(MapKv(), PlainBox()), MailStore(MapKv()))
    private val said = ArrayList<String>()

    private class Says(private val word: Word?, override val hasSmall: Boolean = true) : Judge {
        override val hasDecision = false
        override suspend fun decide(condition: String, wrapped: String): Scored = Scored.Missing
        override suspend fun small(condition: String, wrapped: String) = word
    }

    private fun waits(since: Long, rules: List<WatchRule> = listOf(rule)) = core.store.update { it.copy(rules = rules, retries = listOf(Retry(9, "r1", since))) }
    private suspend fun look(judge: Judge) {
        val head = "From: plumber@pipes.example\r\nSubject: Visit\r\n"
        val wire = ScriptedWire("* 1 FETCH (UID 9 FLAGS () INTERNALDATE \"11-Dec-2026 10:00:00 +0000\" BODY[] {${head.length + 2}}\r\n$head\r\n)\r\nA1 OK done\r\n")
        MailWatch.retries(core, ImapClient(wire), judge, now, modelsKnown = true) { said += it.header.subject }
    }
    private val log get() = core.store.value.activity.map { it.label to it.event }
    private val left get() = core.store.value.retries.map { it.uid }

    @Test fun aDayWithoutAnAnswerIsLogged() = runTest {
        waits(now - 24 * hour); look(Says(Word.Yes))
        assertEquals(listOf("Plumber" to "Could not check"), log); assertEquals(emptyList<Long>(), left)
    }

    @Test fun aLaterLookWithoutAModelIsLogged() = runTest {
        waits(now - hour); look(Says(null, hasSmall = false))
        assertEquals(listOf("Plumber" to "Needs a model"), log); assertEquals(emptyList<Long>(), left)
    }

    @Test fun theOldestOfTooManyIsLogged() {
        waits(now - hour)
        for (uid in 10L..58L) MailWatch.late(core, Retry(uid, "r1", now), now)
        assertEquals(emptyList<Pair<String, String>>(), log)
        MailWatch.late(core, Retry(59, "r1", now), now)
        assertEquals(listOf("Plumber" to "Could not check"), log); assertEquals((10L..59L).toList(), left)
    }

    @Test fun anAnswerInTimeAndARemovedRuleLeaveNoSuchLine() = runTest {
        waits(now - hour); look(Says(null)); assertEquals("still late", listOf(9L), left)
        look(Says(Word.No)); assertEquals(emptyList<Long>(), left)
        waits(now - 24 * hour, rules = emptyList()); look(Says(Word.Yes)); assertEquals(emptyList<Long>(), left)
        assertEquals(emptyList<Pair<String, String>>(), log); assertEquals(emptyList<String>(), said)
        waits(now - hour); look(Says(Word.Yes))
        assertEquals(listOf("Visit"), said); assertEquals(listOf("Plumber" to "Matched"), log)
    }
}
