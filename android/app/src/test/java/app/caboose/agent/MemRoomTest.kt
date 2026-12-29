package app.caboose.agent

import app.caboose.mail.MailTools
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** A tool of a named or asked service gets its place before guessed tools. */
class MemRoomTest {
    private fun ask(vararg n: String) = buildJsonObject { put("names", JsonArray(n.map { JsonPrimitive(it) })) }.toString()
    private fun names(kit: ToolKit) = kit.spec.map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
    private val all = Builtins.all + MailTools.all + MemTools.defs()
    private fun def(name: String, group: String, words: String = "Does the task of $name.") =
        ToolDef(name, "$group/$name", words, buildJsonObject { put("type", "object") }, "remote", "ask", group) { _, _ -> "" }
    private fun service(prefix: String, group: String, n: Int, words: String = "Does the task of $prefix.") = (1..n).map { def("${prefix}__tool_$it", group, words) }

    @Test fun below128kLearnedReserveStaysFullAt4k() {
        val b = Budget.forCtx(4_096)
        val shape = ToolShape.of(all, b)
        val margin = ToolRoom.margin(shape.base + shape.more, b.allBuiltIn)
        assertTrue("the old bounded reserve let the save fit", planTools(all, b, setOf(MemTools.SAVE), margin).any { it.name == MemTools.SAVE })
        assertFalse("the learned 250 must still refuse it", planTools(all, b, setOf(MemTools.SAVE), 250).any { it.name == MemTools.SAVE })
        val k = ToolKit(all, b, emptySet(), reserve = 250) { ToolRegistry.render(it, b.tier) }
        assertFalse(k.answer(MoreTools.NAME, ask(MemTools.SAVE)).contains("Ready: "))
    }

    @Test fun aNamedServicePicksByScoreAt8k() {
        val tracker = service("tracker", "Tracker", 30)
        val other = service("other", "Other", 3)
        val every = Builtins.all + tracker + other
        val b = Budget.forCtx(8_192)
        val cands = Sensor.candidates(every, baseTools(every, b))
        val answers = buildJsonObject {
            put("needs_tools", buildJsonObject { put("noul", 0.9) })
            cands.forEach { c ->
                val score = when (c.name) {
                    "tracker__tool_20" -> 0.95
                    "tracker__tool_10" -> 0.85
                    "other__tool_1" -> 0.99
                    else -> 0.1
                }
                put("tool:" + c.name, buildJsonObject { put("noul", score) })
            }
            put("service:Tracker", buildJsonObject { put("noul", 0.95) })
        }
        val v = Sensor.verdict(answers, cands)
        assertEquals(listOf("tracker__tool_20", "tracker__tool_10", "other__tool_1"), v.add.take(3))
        assertFalse("tracker__tool_1" in v.add)
        val planned = planTools(every, b, v.add, ToolRoom.margin(every, b)).map { it.name }
        assertTrue("$planned", planned.contains("tracker__tool_20"))
    }

    private fun bigTool(name: String, group: String = "Big", repeat: Int = 140) =
        def(name, group, "Handles one record and returns its fields as text. ".repeat(repeat))

    @Test fun aRefusedToolInALargeWindowStaysRefusedAndTheThirdPickedToolStays() {
        val b = Budget.forCtx(131_072)
        val big = (1..4).map { bigTool("big__t$it", repeat = 160) }
        val every = Builtins.all + big
        val three = big.take(3).map { it.name }
        val k = ToolKit(every, b, three) { ToolRegistry.render(it, b.tier) }.also { it.next() }
        val costs = big.map { toolCost(it, b.tier) }
        assertTrue("$costs", three.all { it in k.defs.map { d -> d.name } })
        val r = k.answer(MoreTools.NAME, ask(big[3].name))
        assertTrue("$costs $r", r.contains("from the next message on") && !r.contains("new chat"))
        assertTrue("the third picked tool stays in its turn", big[2].name in k.defs.map { it.name })
        assertFalse("the fourth is refused", big[3].name in k.defs.map { it.name })
        assertTrue("nothing is evicted in a turn", k.evicted.isEmpty())
    }

    @Test fun atSmallWindowAPartnerThatDidNotFitIsNotSavedForTheNextTurn() {
        val b = Budget.forCtx(8_192)
        val k = ToolKit(Builtins.all, b, emptyList()) { ToolRegistry.render(it, b.tier) }.also { it.next() }
        val r = k.answer(MoreTools.NAME, ask("browser_open"))
        assertTrue(r, r.startsWith("${StepText.FOR_MODEL}Ready: browser_open"))
        assertFalse("a partner that did not fit is not in the saved order", k.order.contains("browser_type"))
        assertFalse("nor any other partner that did not fit", k.order.any { it in app.caboose.browser.BrowserTools.names && it !in k.defs.map { d -> d.name } })
        assertEquals(k.added.toList(), k.order)
        val next = ToolKit(Builtins.all, b, k.order, kept = k.order.toSet()) { ToolRegistry.render(it, b.tier) }.also { it.next() }
        assertFalse("the partner does not join the next turn", "browser_type" in next.defs.map { it.name })
    }

    @Test fun aSmallServiceThatNoLongerFitsOnAShrinkIsDroppedAndOneThatFitsStays() = runBlocking {
        val p = Sensor.plan(
            object : Sensor.Memo {
                val x = mutableMapOf<String, Set<String>>()
                override fun extras(conv: String) = x[conv]
                override fun seen(conv: String, hash: String) = false
                override fun save(conv: String, hash: String, extras: Set<String>) { x[conv] = extras }
            },
            app.caboose.data.Settings(), Fixtures.models(), "c", all, listOf("hello there"), false, Budget.forCtx(131_072),
            decider = null,
        )
        assertTrue("the base small service is saved with the chat", MemTools.SAVE in p.extra)
        val kept = p.extra
        val at8k = ToolKit(all, Budget.forCtx(8_192), kept, kept = kept) { ToolRegistry.render(it, Budget.forCtx(8_192).tier) }.also { it.next() }
        assertTrue("it stays while it fits by main's rules", MemTools.SAVE in at8k.defs.map { it.name })
        val shrunk = ToolKit(all, Budget.forCtx(512), kept, kept = kept) { ToolRegistry.render(it, Budget.forCtx(512).tier) }.also { it.next() }
        assertFalse("it is dropped when it no longer fits", MemTools.SAVE in shrunk.defs.map { it.name })
    }

    @Test fun memKeepsItsBasePlaceWhateverTheRegistryOrder() {
        val big = largeService("big", "Big", 68)
        val b = Budget.forCtx(131_072)
        val cost = toolCost(big, b.tier)
        assertTrue("the larger small service fits the cap: $cost", cost in 1..2_048)
        val shape = ToolShape.of(big + Builtins.all + MemTools.defs(), b)
        assertTrue("Mem joins the base before a larger small service", MemTools.SAVE in shape.tools.map { it.name })
        assertTrue("the larger small service does not displace Mem", shape.tools.none { it.group == "Big" })
    }

    private fun largeService(prefix: String, group: String, chars: Int) =
        (1..2).map { i -> def("${prefix}__tool_$i", group, "Handles one record and returns its fields as text. ".repeat(chars)) }

    @Test fun twoLargeTwoToolServicesStayOutOfTheBaseAt128k() {
        val a = largeService("alpha", "Alpha", 100)
        val c = largeService("beta", "Beta", 100)
        val every = Builtins.all + a + c
        val b = Budget.forCtx(131_072)
        val shape = ToolShape.of(every, b)
        assertEquals("built-in tools are never dropped for small services", Builtins.all.map { it.name }, shape.tools.map { it.name })
        assertNotNull("more_tools stays reachable", shape.spec)
        assertTrue("more_tools names the large services", shape.spec.toString().contains("Alpha") || shape.spec.toString().contains("alpha__tool_1"))
        val k = ToolKit(every, b, emptySet()) { ToolRegistry.render(it, b.tier) }.also { it.next() }
        assertTrue(k.takes(MoreTools.NAME))
        val r = k.answer(MoreTools.NAME, ask("alpha__tool_1"))
        assertTrue("asked huge tool can still be added: $r", r.startsWith("${StepText.FOR_MODEL}Ready:"))
    }

    @Test fun aHighReserveInALargeWindowStillCarriesTheSaveToolWhenAsked() {
        for (ctx in listOf(1_000_000, 131_072)) {
            val b = Budget.forCtx(ctx)
            val k = ToolKit(all, b, emptySet(), reserve = 1_000_000) { ToolRegistry.render(it, b.tier) }
            val r = k.answer(MoreTools.NAME, ask(MemTools.SAVE))
            assertTrue("$ctx: $r", r.startsWith("${StepText.FOR_MODEL}Ready: ${MemTools.SAVE}"))
            k.next()
            assertTrue("$ctx", MemTools.SAVE in names(k))
        }
    }

    @Test fun theBlockKeepsItsBytesBetweenThreeTurns() {
        val b = Budget.forCtx(1_000_000)
        val first = ToolKit(all, b, emptySet(), reserve = 0) { ToolRegistry.render(it, b.tier) }
        val bytes = first.next().toString()
        assertTrue(bytes, MemTools.SAVE in names(first))
        val next = ToolKit(all, b, emptySet(), reserve = 0) { ToolRegistry.render(it, b.tier) }
        assertEquals(bytes, next.next().toString())
        val third = ToolKit(all, b, emptySet(), reserve = 0) { ToolRegistry.render(it, b.tier) }
        assertEquals(bytes, third.next().toString())
    }

    @Test fun aNamedServiceGetsItsPlaceBeforeManyPickedToolsAt128k() {
        val guessed = (1..60).map { n ->
            ToolDef("guess__tool_$n", "Guess/tool_$n", "Handles one record and returns its fields as text. ".repeat(20),
                buildJsonObject { put("type", "object") }, "remote", "ask", "Guess") { _, _ -> "" }
        }
        val named = (1..3).map { n ->
            ToolDef("bike__tool_$n", "Bike/tool_$n", "Does bike task $n.",
                buildJsonObject { put("type", "object") }, "remote", "ask", "Bike") { _, _ -> "" }
        }
        val every = Builtins.all + guessed + named
        val b = Budget.forCtx(131_072)
        val cands = Sensor.candidates(every, baseTools(every, b))
        val answers = buildJsonObject {
            put("needs_tools", buildJsonObject { put("noul", 0.9) })
            cands.forEach { c ->
                put("tool:" + c.name, buildJsonObject { put("noul", when { c.name == "bike__tool_2" -> 0.95; c.group == "Bike" -> 0.1; else -> 0.99 }) })
            }
            put("service:Bike", buildJsonObject { put("noul", 0.95) })
        }
        val v = Sensor.verdict(answers, cands)
        val planned = planTools(every, b, v.add, ToolRoom.margin(every, b), emptySet()).map { it.name }
        assertEquals("bike__tool_2", v.add.first())
        assertTrue("${v.add.take(5)}", planned.contains("bike__tool_2"))
        assertFalse("bike__tool_1" in v.add); assertFalse("bike__tool_1" in planned)
    }
}
