package app.caboose.actions

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class ActionRulesTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/actions.json")!!.readText()).jsonObject
    private val today = LocalDate.parse(doc.getValue("today").jsonPrimitive.content)

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.list(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.words(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun JsonObject.flag(k: String) = this[k]?.jsonPrimitive?.boolean ?: false

    private fun input(o: JsonObject): ActionInput = ActionInput(
        id = o.str("id")!!,
        kind = ActionKind.of(o.str("kind")!!)!!,
        title = o.str("title")!!,
        fromKind = o.str("fromKind")!!,
        fromName = o.str("fromName").orEmpty(),
        at = o.getValue("at").jsonPrimitive.long,
        dueDay = o.str("dueDay")?.let(LocalDate::parse),
        dueTime = o.str("dueTime")?.let(LocalTime::parse),
        folderId = o.str("folderId").orEmpty(),
        folderName = o.str("folderName").orEmpty(),
        snoozedUntil = o.str("snoozedUntil")?.let(LocalDate::parse),
        excluded = o.flag("excluded"),
    )

    @Test fun `board cases match shared vectors`() {
        for (c in doc.list("boardCases")) {
            val id = c.str("id")!!
            val board = ActionRules.build(c.list("items").map(::input), today)
            val expect = c.getValue("expect").jsonObject
            assertEquals("$id count", expect.getValue("count").jsonPrimitive.int, board.count)
            assertEquals("$id overdueCount", expect.getValue("overdueCount").jsonPrimitive.int, board.overdueCount)
            assertEquals("$id groups", expect.words("groups"), board.sections.map { it.group.key })
            assertEquals("$id order", expect.words("order"), board.rows.map { it.id })
            val byId = board.rows.associateBy { it.id }
            expect["when"]?.jsonObject?.forEach { (rowId, v) ->
                assertEquals("$id when($rowId)", v.jsonPrimitive.content, byId.getValue(rowId).whenText)
            }
            val expectedOverdue = expect.words("overdueIds").toSet()
            for (r in board.rows) {
                assertEquals("$id overdue($r)", r.id in expectedOverdue, r.overdue)
                if (r.overdue) {
                    assertTrue("$id overdue text", r.whenText.startsWith("Was due "))
                }
            }
        }
    }

    @Test fun `morning notices gather same-day reminders and keep timed ones separate`() {
        for (c in doc.list("morningNotices")) {
            val id = c.str("id")!!
            val candidates = c.list("candidates").map { o ->
                MorningCandidate(
                    id = o.str("id")!!,
                    label = o.str("label")!!,
                    at = LocalDateTime.parse(o.str("at")!!),
                    overdue = o.flag("overdue"),
                    ownTime = o.flag("ownTime"),
                    done = o.flag("done"),
                )
            }
            val plan = MorningNotice.plan(candidates, today)
            val expect = c.getValue("expect").jsonObject
            assertEquals("$id separateIds", expect.words("separateIds"), plan.separate.map { it.id })
            val eg = expect["gathered"] as? JsonObject
            if (eg == null) {
                assertNull("$id gathered", plan.gathered)
            } else {
                val g = plan.gathered!!
                assertEquals("$id title", eg.str("title"), g.title)
                assertEquals("$id at", LocalDateTime.parse(eg.str("at")!!), g.at)
                assertEquals("$id count", eg.getValue("count").jsonPrimitive.int, g.count)
                assertEquals("$id lockedTitle", eg.str("lockedTitle"), g.lockedTitle)
                assertEquals("$id lockedBody", eg.str("lockedBody"), g.lockedBody)
                for (inc in eg.words("includes")) assertTrue("$id includes $inc in ${g.body}", inc in g.body)
                for (exc in eg.words("excludes")) assertFalse("$id excludes $exc in ${g.body}", exc in g.body)
            }
        }
    }

    @Test fun `widget shows count only`() {
        for (w in doc.list("widgetCases")) {
            val count = w.getValue("count").jsonPrimitive.int
            val overdue = w.getValue("overdue").jsonPrimitive.int
            val line = ActionRules.widgetLine(count, overdue)
            assertEquals(w.str("line"), line)
            assertEquals(w.flag("redLamp"), count > 0 && overdue > 0)
            assertFalse(line.contains("dentist"))
            assertFalse(line.contains("water"))
        }
    }

    @Test fun `buttons and menus match contract with no Allow all`() {
        val buttons = doc.getValue("buttons").jsonObject
        for ((k, v) in buttons) {
            val kind = ActionKind.of(k)!!
            val obj = v.jsonObject
            val primary = obj.str("primary")!!
            if (kind == ActionKind.APPROVAL) {
                val choices = obj.words("choices")
                assertTrue("Allow once" in choices)
                assertTrue("Not now" in choices)
                assertTrue("Always for this tool" in choices)
                assertFalse("Allow all" in choices)
                assertTrue(obj.words("forbidden").none { it in choices })
            } else {
                assertEquals(k, primary, ActionRules.defaultButton(kind))
            }
            assertEquals("$k menu", obj.words("menu"), ActionRules.menuFor(kind))
        }
    }
}
