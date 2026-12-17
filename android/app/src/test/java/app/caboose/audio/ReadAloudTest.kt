package app.caboose.audio

import app.caboose.net.RhException
import app.caboose.net.Unreachable
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ReadAloudTest {
    private fun words(s: String) = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
    private fun core(s: String) = s.filter { it.isLetterOrDigit() || it.isSurrogate() || Character.getType(it) in setOf(Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt()) }

    /** A stand-in for a speech model: it refuses a long run with no mark in it, and a long text. */
    private class Engine(val run: Int = 220, val size: Int = 5_000, val message: String = "Pocket sentence exceeds chunk capacity") {
        val took = mutableListOf<String>(); var refused = 0
        suspend fun say(t: String): String {
            yield()
            if (t.length > size || t.split(Regex("[,.;:!?]")).any { it.trim().length > run }) { refused++; throw RhException(message, 400) }
            took += t; return t
        }
    }

    private val answer = """
        ## 1. Before you leave the house
        - **Passport and tickets** go in the small pocket at the front of the bag where you can reach them without taking everything else out
        - **Charger and cable** belong next to them because the train has a socket under every seat and the station has none at all
        - **Water**
        ## 2. At the station
        1. **Find the platform** on the big board above the stairs and remember that it can change until ten minutes before the train leaves
        2. **Walk to the sector** that is printed on the ticket so that you do not have to push through six full carriages with your luggage
    """.trimIndent()

    @Test fun anAnswerWithHeadingsAndBulletsIsReadWithoutARefusal() = runBlocking {
        val e = Engine(); val heard = mutableListOf<String>()
        ReadAloud.read(answer, "alba", e::say) { heard += it }
        assertEquals(0, e.refused); assertTrue(heard.first().startsWith("1. Before you leave the house."))
        assertEquals(core(Speakable.of(answer)), core(heard.joinToString(" ")))
    }

    @Test fun theMarksForTheEyeAreLeftOut() {
        fun said(s: String) = Speakable.of(s)
        assertEquals("Plan.\nPack light.\n1. Go now!\n2. Rest:", said("# Plan\n* **Pack** light\n1. Go *now*!\n2. Rest:"))
        assertEquals("Read the guide at example.org today.", said("Read [the guide](https://a.example/x?y=1) at https://www.example.org/a/b?c=d today"))
        assertEquals("Day, Train.\nMonday, 7:40.\nTuesday.", said("| Day | Train |\n|---|---|\n| Monday | 7:40 |\n| Tuesday | |"))
        assertEquals("Run it.\nA code example is shown on the page.\nDone.", said("Run it\n```sh\nrm -r build\n```\n---\nDone 🎉"))
        assertEquals("Set in a file of yours.\nA code example is shown on the page.", said("Set `snake_case` in a _file_ of yours"))
        assertEquals("A wrapped line goes on.", said("A wrapped line\ngoes on"))
        assertEquals("He said \"go.\"", said("> He said \"go.\""))
        assertEquals("It is true.", said("It is true [1].\n\n## Sources\n1. [A page](https://a.example/b), a.example"))
        assertEquals("Try these.\nSites.\n1. A page.", said("Try these\n\n## Sites\n1. [A page](https://a.example/b)"))
        assertEquals("A code example is shown on the page.", said("```\ncode\n```")); assertEquals("", said("***"))
    }

    @Test fun nothingIsLostAndNoStretchIsTooLong() {
        val rnd = Random(7)
        val pool = listOf("train", "Geschwindigkeitsbegrenzung", "48213", "café", "കേരളത്തിലെ", "今天天气很好", "。", "القطار",
            "🚆", "(so", "far)", "-", "—", "end.", "well,", "7:40", "https://a.example/b", "x".repeat(300), "9".repeat(90), "é".repeat(80), "\n")
        repeat(300) {
            val text = (1..rnd.nextInt(1, 160)).joinToString(" ") { pool[rnd.nextInt(pool.size)] }
            val parts = ReadAloud.parts(text)
            assertEquals(core(text), core(parts.joinToString("")))
            parts.forEach { p ->
                assertTrue(ReadAloud.cost(p) <= ReadAloud.PART); assertTrue(p.isNotBlank()); assertFalse(p.last().isHighSurrogate())
                val b = ReadAloud.breaths(p)
                assertEquals(core(p), core(b))
                b.split(Regex("(?<=[,.;:!?])[\"')\\]]*\\s")).forEach { assertTrue(it, ReadAloud.cost(it.trim()) <= ReadAloud.STRETCH + 1) }
            }
        }
    }
    @Test fun aLongStretchBreaksAtAClauseBeforeAWordAndNeverInsideALetter() {
        val left = "the quiet train rolls along the river while people read their papers and drink tea"
        val right = "nobody looks up when the conductor walks through the long carriage and checks them"
        assertEquals("$left, $right.", ReadAloud.breaths("$left — $right.")); assertEquals("$left, $right.", ReadAloud.breaths("$left - $right."))
        assertEquals(left, ReadAloud.breaths(left))
        val marks = ReadAloud.breaths("é".repeat(200)); assertFalse(marks.contains("e, ")); assertTrue(marks.contains(", "))
    }

    @Test fun aLongAnswerIsReadToItsEnd() {
        val text = (1..900).joinToString(" ") { if (it % 12 == 0) "word$it." else "word$it" }
        val p = ReadAloud.parts(text)
        assertTrue(p.size > 3); assertTrue(p.all { it.length <= ReadAloud.PART })
        assertEquals(words(text), p.flatMap { words(it) })
        assertTrue(p.dropLast(1).all { it.endsWith(".") })
    }
    @Test fun theFirstPartIsShortAndTheNextOnesGrow() {
        val p = ReadAloud.parts("The train is late today. ".repeat(300)).map { it.length }
        assertTrue(p[0] <= ReadAloud.FIRST); assertTrue(p[1] in p[0] + 1..p[0] * 3); assertTrue(p[4] > 900)
    }
    @Test fun textWithNoSpacesIsStillRead() {
        val t = "🚂".repeat(1_000)
        assertEquals(t, ReadAloud.parts(t).joinToString("")); assertTrue(ReadAloud.parts(t).none { it.last().isHighSurrogate() })
    }
    @Test fun aShortTextIsOnePartAndAnEmptyOneNone() {
        assertEquals(listOf("Hi."), ReadAloud.parts(" Hi. ")); assertEquals(emptyList<String>(), ReadAloud.parts("  "))
    }

    private val plain = "the quiet train rolls along the river while people read their papers and drink tea. ".repeat(60)

    @Test fun aStricterServerIsLearnedOnce() = runBlocking {
        val e = Engine(run = 45); val heard = mutableListOf<String>()
        ReadAloud.read(plain, "alba", e::say) { heard += it }
        assertEquals(core(plain), core(heard.joinToString(" "))); assertTrue("${e.refused}", e.refused in 1..2)
        val small = Engine(size = 300); heard.clear()
        ReadAloud.read(plain, "alba", small::say) { heard += it }
        assertEquals(core(plain), core(heard.joinToString(" "))); assertTrue("${small.refused}", small.refused in 1..8)
    }
    @Test fun aPartNobodyCanSayIsSkippedAndTheRestIsRead() = runBlocking {
        var asked = 0; val heard = mutableListOf<String>(); val parts = ReadAloud.parts(plain)
        ReadAloud.read(plain, "alba", { asked++; if (asked in 2..9) throw RhException("no", 400); it }) { heard += it }
        assertTrue(asked <= parts.size + 9); assertEquals(parts.size - 1, heard.size); assertEquals(words(parts.last()).last(), words(heard.last()).last())
    }
    @Test fun aFirstLineInAScriptTheModelDoesNotKnowDoesNotEndTheReading() = runBlocking {
        val heard = mutableListOf<String>(); val title = "\u0D15\u0D47\u0D30\u0D33\u0D02 ".repeat(20).trim()
        ReadAloud.read("# $title\n\n$plain", "alba", { if (it.any { c -> c in '\u0D00'..'\u0D7F' }) throw RhException("no", 400); it }) { heard += it }
        assertEquals(words(plain).last(), words(heard.last()).last())
    }
    @Test fun aLetterWithVeryManyMarksDoesNotHang() = runBlocking {
        val small = Engine(size = 100); val zalgo = "a" + "\u0301".repeat(200)
        runCatching { ReadAloud.read("$plain $zalgo end.", "alba", small::say) { } }
        assertTrue(small.took.size > 10)
    }
    @Test fun whatSplittingCannotHelpIsNotTriedAgain() = runBlocking {
        for (e in listOf(RhException("Your server refused this key. Check it in Settings.", 401), RhException("voice alba is not registered", 400), RhException("x", 500), Unreachable(IOException()))) {
            var asked = 0
            val got = runCatching { ReadAloud.read(plain, "alba", { asked++; throw e }) { } }.exceptionOrNull()
            assertEquals(1, asked); assertSame(e, got)
        }
    }
    @Test fun aServerThatTakesNothingIsGivenUpAndSaidPlainly() = runBlocking {
        val e = Engine(run = 0)
        val got = runCatching { ReadAloud.read(plain, "alba", e::say) { fail() } }.exceptionOrNull()!!
        assertTrue("${e.refused}", e.refused <= 24)
        assertEquals("The server could not read this aloud.", ReadAloud.why(got, "alba"))
        assertEquals("The server does not have the voice alba. Pick another one in Settings.", ReadAloud.why(RhException("voice alba is not registered", 400), "alba"))
        assertEquals("You are out of credit on this server.", ReadAloud.why(RhException("You are out of credit on this server. It said: ledger row 7", 402), "alba"))
        assertEquals("Cannot reach the server.", ReadAloud.why(Unreachable(IOException()), "alba"))
        assertEquals("There is nothing to read aloud here.", ReadAloud.why(runCatching { ReadAloud.read("***", "alba", e::say) { } }.exceptionOrNull()!!, "alba"))
    }

    @Test fun aClipHoldsEveryPartAndSaysWhenOneIsMissing() = runBlocking {
        val e = Engine(size = 300)
        val c = ReadAloud.clip(plain, "alba") { e.say(it).toByteArray() to 24_000 }
        assertTrue(c.whole); assertEquals(core(plain), core(String(c.sound.first))); assertEquals(24_000, c.sound.second)
        var asked = 0
        assertFalse(ReadAloud.clip(plain, "alba") { if (++asked in 2..9) throw RhException("no", 413); ByteArray(2) to 24_000 }.whole)
    }
    @Test fun anAnswerInPiecesLeavesItsCodeOut() = runBlocking {
        val s = Speakable.Stream()
        assertEquals(listOf("Steps.", "Run this:", "", "A code example is shown on the page.", "", "Mon, 7:40.", "", "Done."), listOf("## Steps\n", "Run **this**:\n", "```sh\n", "rm x\n", "```\n", "| Mon | 7:40 |\n", "|---|---|\n", "Done.").map { s.of(it) })
    }

    @Test fun partsPlayInOrderAndTheNextIsMadeMeanwhile() = runBlocking {
        val log = mutableListOf<String>()
        ReadAloud.run(listOf("a", "b", "c"), { log += "make $it"; it }) { log += "play $it"; yield() }
        assertEquals(listOf("play a", "play b", "play c"), log.filter { it.startsWith("play") })
        assertTrue(log.indexOf("make c") < log.indexOf("play c"))
    }
    @Test fun aStopWhileTheSpeechIsBeingMadePlaysNothing() = runBlocking {
        val making = CompletableDeferred<Unit>(); var played = false
        val j = launch { ReadAloud.run(listOf("a", "b"), { making.complete(Unit); awaitCancellation() }) { played = true } }
        making.await(); j.cancelAndJoin(); assertFalse(played)
    }
}
