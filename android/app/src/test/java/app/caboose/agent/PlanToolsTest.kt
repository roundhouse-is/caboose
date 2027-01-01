package app.caboose.agent

import org.junit.Assert.*
import org.junit.Test

class PlanToolsTest {
    private val all = Builtins.all
    private val full = Budget.forCtx(131_072)
    /** A window where the base set is small, so that what a message adds can be seen. */
    private val mid = Budget.forCtx(32_768)
    private val minimal = Budget.forCtx(4_096)
    private fun plan(b: Budget, vararg texts: String) = Fixtures.byWords(all, texts.toList(), b).map { it.name }

    @Test fun newToolsAreRegisteredLastAndBuiltIn() {
        assertEquals(listOf("delegate", "research", "ui_show"), all.dropLast(19).takeLast(3).map { it.name })
        assertTrue(all.dropLast(19).takeLast(3).all { it.group == "Built in" })
        assertEquals(listOf("shop", "browser_open", "browser_read", "browser_click", "browser_type", "document_write", "clip_make", "bill_read", "letter_read", "read_out", "app_status", "app_change", "messages_read", "messages_draft", "contacts_read", "weather", "set_up_from_link", "calendar_change", "watch"), all.takeLast(19).map { it.name })
        assertEquals("auto", all.first { it.name == "web_fetch" }.defaultPerm)
        assertEquals("read", all.first { it.name == "web_fetch" }.risk)
    }

    @Test fun plainChatDoesNotCarryThem() {
        val p = plan(mid, "what is the capital of France")
        assertFalse("research" in p); assertFalse("delegate" in p)
    }

    @Test fun researchIntentAddsResearch() {
        assertTrue("research" in plan(mid, "please research heat pumps"))
        assertTrue("research" in plan(mid, "compare these two phones"))
        assertTrue("research" in plan(mid, "give me sources and citations"))
    }

    @Test fun delegateIntentAddsDelegate() {
        assertTrue("delegate" in plan(mid, "check these three things in parallel"))
        assertTrue("delegate" in plan(mid, "please delegate this"))
        assertTrue("delegate" in plan(mid, "use sub-agents"))
        assertTrue("delegate" in plan(mid, "ask two helpers"))
    }

    @Test fun urlIntentAddsFetchEvenOnSmallTier() {
        assertTrue("web_fetch" in plan(mid, "summarise https://example.com/post"))
        assertTrue("web_fetch" in plan(Budget.forCtx(8_192), "open library.example and tell me the hours"))
        assertFalse("web_fetch" in plan(minimal, "hello"))
        assertTrue("web_fetch" in plan(Budget.forCtx(16_384).copy(maxTools = 8), "read https://example.com"))
    }

    @Test fun orderIsStableAndOnlyGrows() {
        val first = plan(mid, "hi")
        val later = plan(mid, "hi", "now research this", "and draw a logo")
        assertTrue(later.containsAll(first))
        assertEquals(later, later.sortedBy { n -> all.indexOfFirst { it.name == n } })
        assertEquals(later, plan(mid, "hi", "now research this", "and draw a logo"))
        // Bytes of the existing tools do not move when the new ones join.
        assertEquals(first, later.filter { it in first })
    }

    @Test fun capStillHoldsAndCoreWins() {
        val b = Budget.forCtx(8_192)
        val p = plan(b, "research in parallel https://x.org draw an alarm timer", "browse to my calendar, text mom about the battery")
        assertTrue(p.size in 5..b.maxTools)
        assertTrue(p.containsAll(listOf("web_search", "code_run", "memory_save", "ui_show")))
    }

    @Test fun browseWordsAddTheBrowserTools() {
        val p = plan(mid, "browse to my bank and log in to it")
        assertTrue(listOf("browser_open", "browser_read", "browser_click", "browser_type").all { it in p })
        assertFalse("browser_open" in plan(mid, "what is the capital of France"))
    }

    @Test fun aRequestAfterABrowserTaskStillFindsItsTool() {
        // 128k window: both messages of the report, and the same wish in German, with no help from words.
        val have = planTools(all, full).map { it.name }
        assertTrue(listOf("alarm_set", "timer_set", "calendar_add", "browser_open", "image_generate").all { it in have })
        // 16k window: the browser tools are in, and there is still room for the alarm.
        val browser = listOf("browser_open", "browser_read", "browser_click", "browser_type")
        val small = planTools(all, Budget.forCtx(16_384), browser + "alarm_set").map { it.name }
        assertTrue(small.toString(), small.containsAll(browser + "alarm_set"))
    }

    @Test fun aQuestionAboutTheDayFindsTheCalendar() {
        for (q in listOf("am I free on Thursday", "find my dentist appointment", "what is on my calendar tomorrow")) assertTrue(q, "calendar_read" in plan(mid, q))
        assertFalse("calendar_read" in plan(mid, "what is the capital of France"))
        // A run that reads the calendar only reads.
        val t = all.first { it.name == "calendar_read" }
        assertEquals("Read only. No sending.", app.caboose.surfaces.RunTools.access(listOf(t), { "auto" }, false))
        // The text goes to the model on every turn, so it names no day of today.
        assertEquals("Read the user's calendar: what is on, whether they are free at a time, when an event is", t.description.substringBefore(". "))
    }

    @Test fun wordsFindThePhoneTools() {
        // With the groups the app gives them, not those of a fixture.
        assertTrue("alarm_set" in ruleHits(all, "wake me at 7")); assertTrue("open_url" in ruleHits(all, "launch example.com"))
    }
}
