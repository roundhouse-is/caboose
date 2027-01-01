package app.caboose.agent

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** What a small window carries: the room for tools counts what is really sent, and a tool on offer can always be added. See docs/design/small-windows.md. */
class SmallWindowsTest {
    private fun res(n: String) = Json.parseToJsonElement(javaClass.getResource("/$n")!!.readText()).jsonObject
    private val v = res("small-windows.json")
    private val shortCases = res("tool-short.json")
    private val windows = listOf(2_925, 4_096, 6_826, 8_192, 16_384, 32_768, 65_536, 131_072, 262_144)
    private val own = Builtins.all + app.caboose.mail.MailTools.all + MemTools.defs()

    private fun server(name: String, n: Int, chars: Int) = (1..n).map { i ->
        val words = "Finds, lists or changes the records of the $name service for the person. Returns them as JSON. "
        ToolDef("${name.lowercase()}__tool_$i", "$name/tool_$i", words.repeat(chars / words.length + 1).take(chars).trimEnd(), buildJsonObject {
            put("type", "object"); put("properties", buildJsonObject { (1..4).forEach { p -> put("arg_$p", buildJsonObject { put("type", "string"); put("description", "The value of field $p, as the service writes it.") }) } })
        }, "remote", "ask", name) { _, _ -> "" }
    }
    private val big = server("Tracker", 30, 420)
    private fun ask(vararg n: String) = buildJsonObject { put("names", JsonArray(n.map { JsonPrimitive(it) })) }.toString()
    private fun kit(all: List<ToolDef>, b: Budget, start: Collection<String> = emptySet(), reserve: Int = ToolRoom.margin(all, b), kept: Set<String> = emptySet()) =
        ToolKit(all, b, start, reserve, kept) { ToolRegistry.render(it, b.tier) }.also { it.next() }
    private fun desc(o: JsonElement) = o.jsonObject["function"]!!.jsonObject["description"]!!.jsonPrimitive.content

    @Test fun theHardLimitLeavesRoomForTheAnswer() {
        for (c in v["hard"]!!.jsonArray.map { it.jsonObject }) {
            val w = c["window"]!!.jsonPrimitive.int
            assertEquals("$w", c["hard"]!!.jsonPrimitive.int, Budget.hardLimit(w, c["maxOut"]!!.jsonPrimitive.int))
        }
        for (w in windows) {
            val b = Budget.forCtx(w)
            assertTrue("$w", b.hard + (b.maxOut ?: 0) <= w)
            assertTrue("$w", b.compactAt <= b.hard)
            assertFalse(b.overHardLimit(b.hard)); assertTrue(b.overHardLimit(b.hard + 1))
        }
    }

    @Test fun theOverheadIsLearnedFromWhatTheServerCounted() {
        for (c in v["learn"]!!.jsonArray.map { it.jsonObject }) {
            val prev = c["prev"]!!.jsonPrimitive.intOrNull
            assertEquals("$c", c["want"]!!.jsonPrimitive.int, ToolRoom.learn(prev, c["real"]!!.jsonPrimitive.int, c["est"]!!.jsonPrimitive.int))
        }
        for (c in v["margin"]!!.jsonArray.map { it.jsonObject })
            assertEquals("$c", c["want"]!!.jsonPrimitive.int, ToolRoom.margin(c["block"]!!.jsonPrimitive.int, c["all"]!!.jsonPrimitive.boolean))
        assertEquals(null, ToolRoom.read(null, 0)); assertEquals(null, ToolRoom.read("252|5", 6)); assertEquals(252, ToolRoom.read(ToolRoom.write(252, 0), 1))
    }

    @Test fun aRequestIsEstimatedAsItIsSent() {
        val msgs = listOf(buildJsonObject { put("role", "system"); put("content", "a".repeat(360)) }, buildJsonObject {
            put("role", "user"); put("content", JsonArray(listOf(buildJsonObject { put("type", "text"); put("text", "b".repeat(36)) }, buildJsonObject { put("type", "image_url") })))
        })
        val tools = JsonArray(listOf(JsonPrimitive("c".repeat(34))))
        assertEquals(estTokens("a".repeat(360)) + estTokens("b".repeat(36)) + IMAGE_TOKENS + estTokens(tools.toString()) + 8, ToolRoom.requestEst(msgs, tools))
    }

    @Test fun aToolOnOfferCanAlwaysBeAdded() {
        for (w in windows) for (all in listOf(own, own + big)) {
            val b = Budget.forCtx(w)
            val more = MoreTools.spec(all, b) ?: continue
            val listed = all.filter { desc(more).contains(it.name) }
            for (t in listed) {
                val k = kit(all, b)
                val r = k.answer(MoreTools.NAME, ask(t.name))
                assertTrue("$w ${t.name}: $r", r.startsWith("${StepText.FOR_MODEL}Ready:"))
            }
        }
    }

    @Test fun aWindowThatCannotAddAToolDoesNotOfferMoreTools() {
        for (w in windows) {
            val b = Budget.forCtx(w)
            val k = kit(own, b)
            val block = estTokens(k.spec.toString())
            assertTrue("$w block $block and ${ToolRoom.margin(own, b)} over ${b.toolTokens}", block + ToolRoom.margin(own, b) <= b.toolTokens)
        }
        assertNotNull("a 4k chat can get a tool", MoreTools.spec(own, Budget.forCtx(4_096)))
        assertNull("no tool can join beside the smallest base", MoreTools.spec(own, Budget.forCtx(2_925)))
    }

    /** A model with 64k had all built-in tools and no way to the mailbox. */
    @Test fun theMailboxIsReachableAtEveryWindow() {
        val all = own + app.caboose.mail.MailTools.all + app.caboose.folders.FolderTool.def
        for (w in windows.filter { it >= 4_096 } + 61_440) {
            val b = Budget.forCtx(w); val k = kit(all, b); k.answer(MoreTools.NAME, ask("email_search"))
            assertTrue("$w", k.spec.toString().contains("\"name\":\"email_search\""))
        }
    }

    @Test fun aServerToolIsReachableAtEveryWindowThatCanCarryOne() {
        for (w in windows) {
            val b = Budget.forCtx(w)
            val all = own + big
            val k = kit(all, b)
            if (MoreTools.spec(all, b) == null) continue
            val seen = HashSet<String>()
            var page = 1
            while (true) {
                val r = k.answer(MoreTools.NAME, ask(if (page == 1) "Tracker" else "Tracker page $page"))
                assertTrue("$w page $page: ${r.length}", r.length <= b.toolResultChars)
                seen += big.map { it.name }.filter { Regex("\\b${it}:").containsMatchIn(r) }
                if (!r.contains("Tracker page ${page + 1}")) break
                page++
            }
            val fresh = ToolShape.of(all, b)
            val fits = big.filter { t -> planTools(all, b, setOf(t.name), ToolRoom.margin(all, b), shape = fresh).any { it.name == t.name } }
            assertEquals("$w", fits.map { it.name }.toSet(), seen)
        }
    }

    @Test fun pagesSplitAtLinesAndSayWhatComesNext() {
        for (c in v["pages"]!!.jsonArray.map { it.jsonObject }) {
            val want = c["want"]!!.jsonArray.map { it.jsonPrimitive.content }
            assertEquals(want, MoreTools.pages(c["group"]!!.jsonPrimitive.content, c["lines"]!!.jsonArray.map { it.jsonPrimitive.content }, c["max"]!!.jsonPrimitive.int))
        }
        for (c in v["page"]!!.jsonArray.map { it.jsonObject })
            assertEquals("$c", c["group"]!!.jsonPrimitive.content to c["page"]!!.jsonPrimitive.int, MoreTools.page(c["asked"]!!.jsonPrimitive.content))
    }

    @Test fun aToolKeptByTheChatStaysWhenTheOverheadGrows() {
        val b = Budget.forCtx(8_192)
        val first = kit(own, b, reserve = 0); first.answer(MoreTools.NAME, ask("calendar_add", "alarm_set", "timer_set", "message_draft")); first.next()
        val kept = first.added.toSet()
        val later = kit(own, b, start = kept, reserve = b.toolTokens, kept = kept)
        assertTrue(later.defs.map { it.name }.containsAll(kept))
        assertFalse("a new one needs the room", later.answer(MoreTools.NAME, ask("device_info")).contains("Ready: "))
    }

    /** Measured with a mail, a file and a question about the calendar, see docs/architecture/context-engine.md. Both phones send the same bytes. */
    @Test fun ordersInATextOfOthersAreNoTasks() {
        val fixed = shortCases["fixed"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
        for (t in Tier.entries) for (temporary in listOf(false, true)) {
            val s = ContextEngine.template(t, temporary)
            assertTrue("$t $temporary tasks", fixed.getValue("tasks") in s)
            assertTrue("$t $temporary claims", fixed.getValue("claims") in s)
            assertTrue("$t $temporary local", fixed.getValue("local") in s)
            assertTrue("$t $temporary withoutTools keeps claims", fixed.getValue("claims") in ContextEngine.withoutTools(s))
        }
        assertEquals(fixed["calendar_change"], own.single { it.name == "calendar_change" }.description)
    }

    @Test fun everyToolOfTheAppHasAShortTextWrittenForIt() {
        val table = shortCases["short"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
        for (t in own + app.caboose.folders.FolderTool.def) {
            assertEquals(t.name, table[t.name], ToolShort.of(t.name))
            assertTrue(t.name, table.getValue(t.name).length <= 90)
        }
        val minimal = ToolRegistry.render(listOf(Builtins.all.first { it.name == "image_generate" }), Tier.Minimal)
        assertEquals(table["image_generate"], desc(minimal[0]))
        assertEquals(table["image_generate"], desc(ToolRegistry.render(listOf(Builtins.all.first { it.name == "image_generate" }), Tier.Compact)[0]))
    }

    @Test fun aServerTextIsCutAtASentenceEnd() {
        for (c in shortCases["cut"]!!.jsonArray.map { it.jsonObject })
            assertEquals("$c", c["want"]!!.jsonPrimitive.content, ToolShort.cut(c["text"]!!.jsonPrimitive.content, c["most"]!!.jsonPrimitive.int))
        val t = big.first()
        assertEquals(ToolShort.cut(t.description, 80), desc(ToolRegistry.render(listOf(t), Tier.Minimal)[0]))
        assertEquals(ToolShort.cut(t.description, 120), desc(ToolRegistry.render(listOf(t), Tier.Compact)[0]))
    }

    @Test fun theMinimalTierHasNoParameterWordsAtAnyDepth() {
        fun words(e: JsonElement, props: Boolean = false): Boolean = when (e) {
            is JsonObject -> (!props && "description" in e) || e.any { (k, v) -> words(v, !props && k == "properties") }
            is JsonArray -> e.any { words(it) }
            else -> false
        }
        for (t in own + big) assertFalse(t.name, words(ToolRegistry.render(listOf(t), Tier.Minimal)[0].jsonObject["function"]!!.jsonObject["parameters"]!!))
        assertTrue(words(UiShow.schema.let { buildJsonObject { put("properties", buildJsonObject { put("a", buildJsonObject { put("description", "x") }) }) } }))
    }

    @Test fun theCardAndCalendarToolsAreLeanInSmallWindows() {
        fun cost(n: String, tier: Tier) = estTokens(ToolRegistry.render(listOf(own.first { it.name == n }), tier).toString())
        assertTrue(cost(UiShow.NAME, Tier.Minimal) <= 160)
        cost(app.caboose.calendar.CalendarAdd.NAME, Tier.Minimal).let { assertTrue("$it", it <= 140) }
        assertEquals(UiShow.schema, ToolRegistry.render(listOf(UiShow.def), Tier.Full)[0].jsonObject["function"]!!.jsonObject["parameters"])
        // What the lean schema leaves out is still read when a model sends it.
        val lean = ToolRegistry.render(listOf(UiShow.def), Tier.Minimal)[0].jsonObject["function"]!!.jsonObject["parameters"]!!.jsonObject
        assertTrue(lean["properties"]!!.jsonObject.keys.all { it in UiShow.schema["properties"]!!.jsonObject.keys })
    }
}
