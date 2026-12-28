package app.caboose.actions

import app.caboose.folders.FolderRemind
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
        primaryButton = o.str("primaryButton").orEmpty(),
        page = o["page"]?.jsonObject?.let { ActionPage(it.str("quote")!!, it.str("text")!!) },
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

    @Test fun `shop board cases match shared vectors`() {
        for (c in doc.list("shopBoardCases")) {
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
            }
        }
    }

    @Test fun `shop buttons and locked words match shared vectors`() {
        val buttons = doc.getValue("shopButtons").jsonObject
        for ((k, v) in buttons) {
            val kind = ActionKind.of(k)!!
            val obj = v.jsonObject
            assertEquals(k, obj.str("primary")!!, ActionRules.defaultButton(kind))
            assertEquals("$k menu", obj.words("menu"), ActionRules.menuFor(kind))
        }
        val locked = doc.getValue("shopLocked").jsonObject
        for ((k, v) in locked) {
            assertEquals(k, v.jsonPrimitive.content, ActionRules.lockedWords(ActionKind.of(k)!!))
        }
    }

    @Test fun `a step says how it is closed`() {
        val cases = doc.list("stepButtons")
        assertTrue(cases.isNotEmpty())
        for (c in cases) assertEquals(c.str("id"), c.str("button"), app.caboose.folders.CoverPart.button(app.caboose.folders.FolderEntry(kind = c.str("kind")!!, label = c.str("label")!!, quote = "")))
    }

    @Test fun `shop turn cases match shared vectors`() {
        for (c in doc.list("shopTurnCases")) {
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
            for (r in board.rows) assertEquals("$id overdue($r)", r.id in expectedOverdue, r.overdue)
        }
    }

    @Test fun `shop late and missing rows offer i have it and no done`() {
        val late = ActionRules.build(listOf(ActionInput("late", ActionKind.ORDER_LATE, "Ask Voltwerk about your order", "Order", "Voltwerk: Halden Arc 7700 16 GB", 100L, LocalDate.parse("2026-12-17"))), today).rows.single()
        assertEquals("Write the mail", late.button)
        assertEquals("I have it", ActionRules.secondButton(late.kind))
        assertTrue(late.menu.contains("Later"))

        val missing = ActionRules.build(listOf(ActionInput("missing", ActionKind.ORDER_MISSING, "Tell Voltwerk it did not come", "Order", "Voltwerk: Halden Arc 7700 16 GB", 100L, LocalDate.parse("2026-12-17"))), today).rows.single()
        assertEquals("Write the mail", missing.button)
        assertEquals("I have it", ActionRules.secondButton(missing.kind))
        assertFalse("Done is gone from a missing order row", missing.menu.contains("Done"))
        assertNull(ActionRules.secondButton(ActionKind.DEAL))
    }

    @Test fun `shop turn buttons and locked words match shared vectors`() {
        val buttons = doc.getValue("shopTurnButtons").jsonObject
        for ((k, v) in buttons) {
            val kind = ActionKind.of(k)!!
            val obj = v.jsonObject
            assertEquals(k, obj.str("primary")!!, ActionRules.defaultButton(kind))
            assertEquals("$k menu", obj.words("menu"), ActionRules.menuFor(kind))
            obj.str("second")?.let { assertEquals("$k second", it, ActionRules.secondButton(kind)) }
        }
        val locked = doc.getValue("shopTurnLocked").jsonObject
        for ((k, v) in locked) {
            assertEquals(k, v.jsonPrimitive.content, ActionRules.lockedWords(ActionKind.of(k)!!))
        }
    }

    @Test fun `one morning notice leads with what is most urgent and says what can wait`() {
        for (c in doc.list("morningNotices")) {
            val id = c.str("id")!!
            fun JsonObject.day(k: String) = str(k)?.let(LocalDate::parse)
            val candidates = c.list("candidates").map { o ->
                MorningCandidate(
                    id = o.str("id")!!, label = o.str("label")!!, place = o.str("place").orEmpty(), day = o.day("day"), rings = o["rings"] == null || o.flag("rings"),
                    ownTime = o.flag("ownTime"), done = o.flag("done"), snoozedUntil = o.day("snoozed"), evening = o.flag("evening"), own = o.flag("own"),
                    health = o.str("health").orEmpty(), thing = o.str("thing").orEmpty(),
                )
            }
            val plan = MorningNotice.plan(candidates, today, c.flag("evening"))
            val expect = c.getValue("expect").jsonObject
            assertEquals("$id waits", expect.getValue("waits").jsonPrimitive.int, plan.waits)
            assertEquals("$id separateIds", expect.words("separateIds"), plan.separate.map { it.id })
            val eg = expect["gathered"] as? JsonObject
            if (eg == null) {
                assertNull("$id gathered", plan.gathered)
            } else {
                val g = plan.gathered!!
                assertEquals("$id title", eg.str("title"), g.title)
                assertEquals("$id body", eg.str("body"), g.body)
                assertEquals("$id closed", eg.str("closed"), g.closed)
                assertEquals("$id count", eg.getValue("count").jsonPrimitive.int, g.count)
                assertEquals("$id lockedTitle", eg.str("lockedTitle"), g.lockedTitle)
                assertEquals("$id lockedBody", eg.str("lockedBody"), g.lockedBody)
                for (exc in eg.words("excludes")) assertFalse("$id excludes $exc in ${g.body}", exc in g.title + g.body)
            }
        }
    }

    @Test fun `a thing of the morning says who, what and until when`() {
        val w = doc.getValue("morningWords").jsonObject; fun JsonObject.day() = str("day")?.let(LocalDate::parse)
        for (c in w.list("steps")) assertEquals(c.str("line"), MorningWords.step(c.str("words")!!, c.day()!!, today))
        for (c in w.list("bills")) {
            assertEquals(c.str("line"), MorningWords.bill(c.str("from")!!, c.str("sum")!!, c.day(), today, c.flag("medical")))
            assertEquals(c.str("question"), MorningWords.paid(c.str("from")!!, c.str("sum")!!, c.day(), today, c.flag("medical")))
        }
        for (c in w.list("placed")) assertEquals(c.str("line"), MorningWords.placed(c.str("words")!!, c.str("where")!!))
        for (c in w.list("returns")) assertEquals(c.str("line"), MorningWords.returns(c.str("item")!!, c.day()!!, today))
        for (c in w.list("cancels")) assertEquals(c.str("line"), MorningWords.cancel(c.str("title")!!, c.day()!!, today))
    }

    @Test fun `Later on what ends today means the evening`() {
        for (c in doc.getValue("morningLater").jsonObject.list("cases"))
            assertEquals("$c", LocalDateTime.parse(c.str("to")!!), MorningNotice.later(c.str("day")?.let(LocalDate::parse), LocalDateTime.parse(c.str("now")!!)))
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

    @Test fun `followup rows name the ask, wait and button`() {
        val doc = doc.getValue("followup").jsonObject
        for (c in doc.list("titles")) assertEquals(c.str("title"), FolderRemind.askTitle(c.str("who")))
        for (c in doc.list("lines")) assertEquals(c.str("line"), FolderRemind.newsLine(c.str("quiet")!!, c.str("folder")!!))
        assertEquals(doc.str("ready"), FolderRemind.mailButton(true))
        assertEquals(doc.str("notReady"), FolderRemind.mailButton(false))
        for (c in doc.list("mailTitles")) {
            assertEquals(c.str("want"), FolderRemind.mailAskTitle(c.str("title")!!, c.flag("titleToday")))
        }
        for (c in doc.list("followupCases")) {
            val id = c.str("id")!!
            val board = ActionRules.build(c.list("items").map(::input), today)
            val expect = c.getValue("expect").jsonObject
            assertEquals("$id count", expect.getValue("count").jsonPrimitive.int, board.count)
            assertEquals("$id overdueCount", expect.getValue("overdueCount").jsonPrimitive.int, board.overdueCount)
            assertEquals("$id groups", expect.words("groups"), board.sections.map { it.group.key })
            assertEquals("$id order", expect.words("order"), board.rows.map { it.id })
            val byId = board.rows.associateBy { it.id }
            for ((rowId, v) in expect["titles"]!!.jsonObject) assertEquals("$id title($rowId)", v.jsonPrimitive.content, byId.getValue(rowId).title)
            for ((rowId, v) in expect["details"]!!.jsonObject) assertEquals("$id detail($rowId)", v.jsonPrimitive.content, byId.getValue(rowId).note)
            for ((rowId, v) in expect["from"]!!.jsonObject) assertEquals("$id from($rowId)", v.jsonPrimitive.content, byId.getValue(rowId).fromText)
            for ((rowId, v) in expect["buttons"]!!.jsonObject) assertEquals("$id button($rowId)", v.jsonPrimitive.content, byId.getValue(rowId).button)
            for ((rowId, v) in expect["spoken"]!!.jsonObject) assertEquals("$id spoken($rowId)", v.jsonPrimitive.content, ActionRules.rowSpoken(byId.getValue(rowId)))
        }
    }

    @Test fun `displayWhen drops repeated Today and Tomorrow under headers`() {
        fun row(group: ActionGroup, whenText: String, kind: ActionKind = ActionKind.FOLDER_STEP) = ActionRow(
            id = "r1",
            kind = kind,
            group = group,
            title = "Item",
            whenText = whenText,
            fromText = "Folder Test",
            overdue = group == ActionGroup.OVERDUE,
            button = "Done",
            menu = emptyList(),
            input = ActionInput("r1", kind, "Item", "Folder", "Test", 1L),
        )

        assertEquals("", ActionRules.displayWhen(row(ActionGroup.TODAY, "Today"), grouped = true))
        assertEquals("09:00", ActionRules.displayWhen(row(ActionGroup.TODAY, "Today 09:00"), grouped = true))
        assertEquals("", ActionRules.displayWhen(row(ActionGroup.TOMORROW, "Tomorrow"), grouped = true))
        assertEquals("14:30", ActionRules.displayWhen(row(ActionGroup.TOMORROW, "Tomorrow 14:30"), grouped = true))
        assertEquals("By Thu 31 Dec", ActionRules.displayWhen(row(ActionGroup.LATER, "By Thu 31 Dec"), grouped = true))
        assertEquals("Was due Tue 15 Dec", ActionRules.displayWhen(row(ActionGroup.OVERDUE, "Was due Tue 15 Dec"), grouped = true))
        assertEquals("Run at 07:30", ActionRules.displayWhen(row(ActionGroup.OK, "Run at 07:30", ActionKind.RUN), grouped = true))
        assertEquals("You decide", ActionRules.displayWhen(row(ActionGroup.NO_DAY, "You decide", ActionKind.FOLDER_DECIDE), grouped = true))

        assertEquals("Today", ActionRules.displayWhen(row(ActionGroup.TODAY, "Today"), grouped = false))
        assertEquals("Today 09:00", ActionRules.displayWhen(row(ActionGroup.TODAY, "Today 09:00"), grouped = false))
        assertEquals("Tomorrow", ActionRules.displayWhen(row(ActionGroup.TOMORROW, "Tomorrow"), grouped = false))
    }

    @Test fun `fromLabel shows folder name without Folder prefix`() {
        val item = ActionInput("s1", ActionKind.SUBSCRIPTION_CANCEL, "Cancel", "Folder", "Your bills", 1L)
        assertEquals("Your bills", ActionRules.fromLabel(item))
    }

    @Test fun `subscription cancel row names the draft action and Keep it`() {
        assertEquals("Write to cancel", ActionRules.defaultButton(ActionKind.SUBSCRIPTION_CANCEL))
        assertEquals("Keep it", ActionRules.secondButton(ActionKind.SUBSCRIPTION_CANCEL))
    }

    @Test fun `chat nudge visibility and spoken label follow rules`() {
        assertTrue(ActionRules.showChatNudge(emptyChat = true, temporary = false, count = 3, typing = false, draft = ""))
        assertFalse(ActionRules.showChatNudge(emptyChat = true, temporary = true, count = 3, typing = false, draft = ""))
        assertFalse(ActionRules.showChatNudge(emptyChat = true, temporary = false, count = 0, typing = false, draft = ""))
        assertFalse(ActionRules.showChatNudge(emptyChat = true, temporary = false, count = 3, typing = true, draft = ""))
        assertFalse(ActionRules.showChatNudge(emptyChat = true, temporary = false, count = 3, typing = false, draft = "hi"))
        assertFalse(ActionRules.showChatNudge(emptyChat = false, temporary = false, count = 3, typing = false, draft = ""))

        assertEquals("", ActionRules.nudgeSpoken(0, 0))
        assertEquals("Your turn: 3 for today", ActionRules.nudgeSpoken(3, 0))
        assertEquals("Your turn: 3 for today, 1 overdue", ActionRules.nudgeSpoken(3, 1))
    }

    /** The mail is checked many times a day. The gathered notice speaks once, and on later days only when there is news. */
    @Test fun theGatheredNoticeIsSaidOnce() {
        fun day(d: Int) = LocalDate.of(2026, 12, d)
        val due = day(24)
        fun gift(on: LocalDate) = MorningCandidate("mia", "A gift", day = due, rings = on >= due.minusDays(3), again = due.minusDays(3))
        fun step(on: LocalDate, by: LocalDate) = MorningCandidate("step", "Send the form", day = by, rings = on == by || on == by.minusDays(1), again = on)
        var said = MorningSaid()
        fun rings(d: LocalDate, vararg l: MorningCandidate): Int = (1..10).count {
            val g = MorningNotice.plan(l.toList(), d, evening = said.day == "$d").gathered ?: return@count false
            MorningNotice.speaks(g, said, d).also { if (it) said = MorningNotice.said(g, d, said) }
        }
        assertEquals("a gift two weeks before is a row", 0, rings(day(12), gift(day(12))))
        assertEquals("three days before", 1, rings(day(21), gift(day(21))))
        assertEquals("and not on each day until it", 0, rings(day(22), gift(day(22))) + rings(day(23), gift(day(23))))
        assertEquals("the day before a step ends", 1, rings(day(27), step(day(27), day(28))))
        assertEquals("and its last day", 1, rings(day(28), step(day(28), day(28))))
        val moved = step(day(28), day(28)).copy(id = "step${MorningNotice.AT_EVENING}", evening = true)
        assertEquals("in the evening the person asked for", 1, rings(day(28), moved))
        assertEquals("both stay said", setOf("step", moved.id), said.items.keys)
        assertEquals("one that went is forgotten", setOf("step"), run { rings(day(29), step(day(29), day(29))); said.items.keys })
    }

    /** What an earlier version said is not said once more after the update, and a thing that waits now is not lost: it rings on its last day. */
    @Test fun whatAnEarlierVersionSaidIsKept() {
        val day = LocalDate.of(2026, 12, 28); val old = kotlinx.serialization.json.Json.decodeFromString<MorningSaid>("""{"day":"2026-12-28","items":{"shop:return:4":"2026-12-28","letter:3:0":"2026-12-28"}}""")
        fun back(on: LocalDate) = MorningCandidate("shop:return:4", "Last day to return: Glass teapot", day = day.plusDays(3), rings = on == day.plusDays(3), again = day.plusDays(3))
        fun speaks(on: LocalDate, c: MorningCandidate) = MorningNotice.plan(listOf(c), on, evening = old.day == "$on").gathered?.let { MorningNotice.speaks(it, old, on) } ?: false
        assertFalse("not on the day of the update", speaks(day, MorningCandidate("new", "Send the form today", day = day)))
        assertFalse(speaks(day.plusDays(1), back(day.plusDays(1))))
        assertTrue(speaks(day.plusDays(3), back(day.plusDays(3))))
    }
}
