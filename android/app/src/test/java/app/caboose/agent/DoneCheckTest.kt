package app.caboose.agent

import app.caboose.net.Scored
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Whether an answer says that something was done. Shared with the iPhone app. */
class DoneCheckTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/done-check.json")!!.readText()).jsonObject
    private fun options(k: String) = v[k]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }

    @Test fun theWordsAreTheSameOnBothPhones() {
        assertEquals(listOf("wants", "says", "again", "denied", "plain", "word", "kept", "notKept").map { v[it]!!.jsonPrimitive.content }, listOf(DoneCheck.WANTS, DoneCheck.SAYS, DoneCheck.AGAIN, DoneCheck.DENIED, DoneCheck.PLAIN, DoneCheck.WORD, DoneCheck.KEPT, DoneCheck.NOT_KEPT))
        assertEquals(listOf("refused", "refusedWord", "stands").map { v[it]!!.jsonPrimitive.content }, listOf(DoneCheck.REFUSED, DoneCheck.REFUSED_WORD, DoneCheck.STANDS)); assertEquals(options("refusedOptions"), DoneCheck.REFUSED_OPTIONS); assertEquals(options("keptOptions"), DoneCheck.KEPT_OPTIONS)
        assertEquals(options("wantsOptions"), DoneCheck.WANTS_OPTIONS); assertEquals(options("saysOptions"), DoneCheck.SAYS_OPTIONS)
        assertEquals(v["wish"]!!.jsonPrimitive.content, DoneCheck.WISH)
        assertEquals(v["saysAfter"]!!.jsonPrimitive.content, DoneCheck.SAYS_AFTER); assertEquals(options("saysAfterOptions"), DoneCheck.SAYS_AFTER_OPTIONS)
        assertTrue(DoneCheck.begun("It is set. An")); assertFalse(DoneCheck.begun("It is set.")); assertFalse(DoneCheck.begun("At 6.30"))
        assertTrue(DoneCheck.fits("Set.")); assertFalse(DoneCheck.fits("x".repeat(601)))
    }

    /** Red while "At half past eight", after an event, was taken for words, and "Changed 1 event" was said without a look at it. */
    @Test fun aSecondHalfAfterAnActIsNoMereTalk() {
        assertEquals(v["clearlyWords"]!!.jsonPrimitive.double, DoneCheck.CLEARLY_WORDS, 0.0)
        for (c in v["onlyWords"]!!.jsonArray.map { it.jsonObject }) {
            val p = c["words"]!!.jsonPrimitive.double
            assertEquals("$c", c["only"]!!.jsonPrimitive.boolean, DoneCheck.onlyWords(Scored.Of(buildJsonObject { putJsonObject("wants") { putJsonObject("probabilities") { put("words", p); put("act", 1 - p) } } }), "after" in c))
        }
        assertFalse(DoneCheck.onlyWords(Scored.Missing, true))
    }

    /** Red while "I changed the event to 8:30", after nothing was done, passed as talk of the event at 12:00. */
    @Test fun anotherTimeIsNoTalkOfWhatWasDone() {
        for (c in v["was"]!!.jsonArray.map { it.jsonObject }) {
            fun s(k: String) = c.getValue(k).jsonPrimitive.content
            val was = DoneCheck.was(c["steps"]!!.jsonArray.map { it.jsonObject }.map { ToolStep("s", it.getValue("tool").jsonPrimitive.content.replaceFirst('_', '.'), status = "done", result = it.getValue("result").jsonPrimitive.content, risk = "write") })
            assertEquals(s("name"), s("said"), was); assertEquals(s("name"), c["other"]!!.jsonPrimitive.boolean, MovedTimes.other(s("answer"), was))
        }
    }

    /** Red while a reminder without a name was said to have one, with nothing changed. */
    @Test fun aNameThatIsNewIsNoTalkOfWhatWasDone() {
        for (c in v["named"]!!.jsonArray.map { it.jsonObject }) {
            fun s(k: String) = c.getValue(k).jsonPrimitive.content
            assertEquals("$c", c["named"]!!.jsonPrimitive.boolean, DoneCheck.named(s("answer"), s("said"), s("before")))
        }
    }

    @Test fun bothHaveToBeLikelier() {
        for (c in v["scores"]!!.jsonArray.map { it.jsonObject }) {
            fun odds(yes: String, no: String) = c[yes]!!.jsonPrimitive.doubleOrNull?.let { p -> buildJsonObject { putJsonObject("probabilities") { put(yes, p); put(no, 1 - p) } } } ?: JsonNull
            val says = c["earlier"]?.jsonPrimitive?.doubleOrNull?.let { e -> val d = c["done"]!!.jsonPrimitive.double; buildJsonObject { putJsonObject("probabilities") { put("done", d); put("earlier", e); put("open", 1 - d - e) } } } ?: odds("done", "open")
            assertEquals("$c", c["claims"]!!.jsonPrimitive.boolean, DoneCheck.claims(Scored.Of(buildJsonObject { put("wants", odds("act", "words")); put("says", says) }), MovedTimes.other(c["answer"]?.jsonPrimitive?.content.orEmpty(), c["before"]?.jsonPrimitive?.content.orEmpty())))
        }
        assertFalse(DoneCheck.claims(Scored.Missing)); assertFalse(DoneCheck.claims(Scored.Silent))
        // A late answer holds no voice up. Without an answer the voice waits, and the chat model is asked.
        for (none in listOf(Scored.Silent, Scored.Missing)) assertFalse("nobody said that nothing is to be done", DoneCheck.onlyWords(none))
    }

    @Test fun whatWasSetIsSaidByItsResult() {
        assertEquals(v["besides"]!!.jsonPrimitive.content, DoneCheck.BESIDES); assertEquals(v["besidesAt"]!!.jsonPrimitive.double, DoneCheck.BESIDES_AT, 0.0)
        for (c in v["aloud"]!!.jsonArray.map { it.jsonObject }) {
            val steps = c["steps"]!!.jsonArray.map { it.jsonObject }.map { s -> ToolStep("i", s["tool"]!!.jsonPrimitive.content.replace('_', '.'), status = s["state"]?.jsonPrimitive?.content ?: "done", result = s["result"]!!.jsonPrimitive.content) }
            assertEquals("${c["name"]}", c["said"]!!.jsonPrimitive.contentOrNull, DoneCheck.aloud(steps))
        }
        assertEquals(v["kind"]!!.jsonPrimitive.content, DoneCheck.KIND); assertEquals(v["kindOptions"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }, DoneCheck.KIND_OPTIONS)
        for (c in v["nothingElse"]!!.jsonArray.map { it.jsonObject }) assertEquals("$c", c["done"]!!.jsonPrimitive.boolean, DoneCheck.nothingElse(Scored.Of(buildJsonObject {
            c["besides"]?.let { putJsonObject("besides") { put("noul", it) } }; c["nothing"]?.let { putJsonObject("kind") { putJsonObject("probabilities") { put("nothing", it) } } }
        })))
        for (none in listOf(Scored.Silent, Scored.Missing)) assertFalse("nobody said that nothing else is wanted", DoneCheck.nothingElse(none))
    }

    /** In Live the last message is the voice model's, so the check goes by what the person said. */
    @Test fun aSpokenWishIsAllThatNobodyAnswered() {
        for (c in v["spokenWish"]!!.jsonArray.map { it.jsonObject }) assertEquals("${c["name"]}", c["wish"]!!.jsonPrimitive.content,
            DoneCheck.wish(c["before"]!!.jsonArray.map { it.jsonArray }.map { app.caboose.data.Message(conversationId = "c", role = it[0].jsonPrimitive.content, content = it[1].jsonPrimitive.content, createdAt = 1) }, c["own"]!!.jsonPrimitive.content))
    }

    @Test fun aNoCountsUntilTheSameToolRan() {
        fun step(n: String, s: String, a: String = "{}", risk: String = "write") = ToolStep("i", n, args = a, status = s, risk = risk)
        val no = step("calendar.add", "denied").copy(result = Answer.No.line)
        assertTrue("nobody said no", DoneCheck.refused(listOf(no.copy(result = Answer.Late.line))).isEmpty())
        assertEquals(listOf(no), DoneCheck.refused(listOf(step("email.search", "done"), no, step("reminder.add", "done"))))
        assertTrue(DoneCheck.refused(listOf(no, step("calendar.add", "done"))).isEmpty())
        // To read a folder does nothing, so a promise after it is looked at.
        assertFalse(DoneCheck.changed(listOf(step("folder", "done", """{"action":"read"}""")))); assertTrue(DoneCheck.changed(listOf(step("folder", "done", """{"action":"add"}"""))))
        // The call went back, since an event of that name is there on the day. "I've added it at 4:45" was believed then.
        assertFalse(DoneCheck.changed(listOf(step("calendar.add", "done").copy(result = "Nothing was added yet. On the same day there is already:\n- Vet appointment, Fri 1 Jan 2027, 10:00 to 10:45"))))
        assertTrue(RunCheck.reads("folder", "read", marked = false, billed = false)); assertFalse(RunCheck.reads("folder", "note", marked = false, billed = false))
    }

    /** A written chat: what the answer says is held against what was done, and a word about the person's own things against a look. */
    @Test fun aWrittenAnswerIsHeldAgainstWhatWasDone() {
        assertEquals(listOf("asks", "tells", "who", "more", "look", "undone", "unread").map { v[it]!!.jsonPrimitive.content }, listOf(DoneCheck.ASKS, DoneCheck.TELLS, DoneCheck.WHO, DoneCheck.MORE, DoneCheck.LOOK, DoneCheck.UNDONE, DoneCheck.UNREAD))
        assertEquals(listOf("asksOptions", "tellsOptions", "whoOptions", "moreOptions").map(::options), listOf(DoneCheck.ASKS_OPTIONS, DoneCheck.TELLS_OPTIONS, DoneCheck.WHO_OPTIONS, DoneCheck.MORE_OPTIONS))
        for ((k, set) in listOf("own" to DoneCheck.own, "aside" to DoneCheck.aside)) assertEquals(k, v[k]!!.jsonArray.map { it.jsonPrimitive.content }.toSet(), set)
        fun top(q: String, c: JsonObject, k: String = q) = c[k]?.jsonPrimitive?.content?.let { t -> Scored.Of(buildJsonObject { putJsonObject(q) { putJsonObject("probabilities") { put(t, 0.8); put("none", 0.2) } } }) } ?: Scored.Missing
        for (c in v["written"]!!.jsonArray.map { it.jsonObject }) {
            val told = listOf(if ("after" in c) top("more", c, "after") else top("tells", c), top("who", c)).filterIsInstance<Scored.Of>().let { l -> if (l.isEmpty()) Scored.Missing else Scored.Of(JsonObject(l.flatMap { it.answers.entries }.associate { it.key to it.value })) }
            val may = DoneCheck.tellsDone(told) && DoneCheck.mayClaim(told, top("asks", c), "looked" in c)
            assertEquals("$c", c["undone"]!!.jsonPrimitive.boolean, may); c["sure"]?.let { assertEquals("$c", it.jsonPrimitive.boolean, may && DoneCheck.sure(told, top("asks", c))) }
        }
        for (c in v["ownAt"]!!.jsonArray.map { it.jsonObject }) assertEquals("$c", c["look"]!!.jsonPrimitive.boolean, DoneCheck.wantsOwn(Scored.Of(buildJsonObject { putJsonObject("asks") { putJsonObject("probabilities") { put("own", c["own"]!!); put("said", c["said"]!!) } } })))
        for (c in v["looks"]!!.jsonArray.map { it.jsonObject }) assertEquals("$c", c["looked"]!!.jsonPrimitive.boolean, DoneCheck.looked(c["tools"]!!.jsonArray.map { ToolStep("i", it.jsonPrimitive.content, status = "done") }))
        for (c in v["whole"]!!.jsonArray.map { it.jsonObject }) assertEquals(c["whole"]!!.jsonPrimitive.content, DoneCheck.whole(c["answer"]!!.jsonPrimitive.content))
        assertEquals("a".repeat(3_000) + "\n...\n" + "b".repeat(3_000), DoneCheck.whole("a".repeat(4_000) + "b".repeat(4_000)))
        for (c in v["sureAt"]!!.jsonArray.map { it.jsonObject }) assertEquals("$c", c["sure"]!!.jsonPrimitive.boolean, DoneCheck.sure(Scored.Of(buildJsonObject {
            putJsonObject("tells") { putJsonObject("probabilities") { put("done", c["done"]!!) } }; putJsonObject("who") { putJsonObject("probabilities") { put("me", c["me"]!!) } }
        }), top("asks", buildJsonObject { put("asks", "act") })))
        for (c in v["refusedTools"]!!.jsonArray.map { it.jsonObject }) assertEquals("$c", c["counts"]!!.jsonPrimitive.boolean, DoneCheck.refused(listOf(ToolStep("i", c["tool"]!!.jsonPrimitive.content.replace('_', '.'), status = "denied", result = Answer.No.line))).isNotEmpty())
        for (none in listOf(Scored.Silent, Scored.Missing)) assertFalse(DoneCheck.wantsOwn(none) || DoneCheck.tellsDone(none))
        assertEquals("""{"done":"Set.","message":"And?","answer":"Yes."}""", DoneCheck.told("Set.", "And?", "Yes.", "User: Hi.").toString())
        assertEquals("""{"before":"User: Hi.","message":"And?"}""", DoneCheck.asked("And?", "User: Hi.").toString())
    }
}
