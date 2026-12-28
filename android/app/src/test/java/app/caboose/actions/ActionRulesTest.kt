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
                    health = o.str("health").orEmpty(),
                    rank = o.str("rank")?.let { MorningRank.valueOf(it.uppercase()) } ?: MorningRank.DAY,
                    thing = o.str("thing").orEmpty(),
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
                assertEquals("$id body", eg.str("body"), g.body)
                for (exc in eg.words("excludes")) assertFalse("$id excludes $exc in ${g.body}", exc in g.body)
            }
        }
    }

    @Test fun `a thing of the morning says who, what and where`() {
        val w = doc.getValue("morningWords").jsonObject
        for (c in w.list("news")) assertEquals(c.str("line"), MorningWords.news(c.str("who"), c.str("since"), c.str("folder")!!, c.flag("ready"), !c.flag("unlooked")))
        for (c in w.list("placed")) assertEquals(c.str("line"), MorningWords.placed(c.str("words")!!, c.str("where")!!))
        for (c in w.list("orders")) assertEquals(c.str("line"), MorningWords.order(c.str("title")!!, c.str("folder")!!))
        for (c in w.list("letters")) assertEquals(c.str("line"), MorningWords.letter(c.str("words")!!, c.str("sender")!!))
        for (c in w.list("bills")) assertEquals(c.str("line"), MorningWords.bill(c.str("payee")))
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
        fun gift(id: String, due: LocalDate) = MorningCandidate(id, "A gift", due.atTime(9, 0), overdue = false, ownTime = false, again = due.minusDays(3))
        val gifts = listOf(gift("end", day(25)), gift("mia", LocalDate.of(2027, 1, 5)))
        var said = MorningSaid()
        fun rings(d: LocalDate, l: List<MorningCandidate>): Int = (1..10).count {
            val g = MorningNotice.plan(l, d).gathered ?: return@count false
            MorningNotice.speaks(g, said, d).also { if (it) said = MorningNotice.said(g, d) }
        }
        assertEquals("the day they come up", 1, rings(day(20), gifts))
        assertEquals("nothing new", 0, rings(day(21), gifts))
        assertEquals("three days before the first", 1, rings(day(22), gifts))
        assertEquals("and not on each day until it", 0, rings(day(23), gifts) + rings(day(24), gifts) + rings(day(25), gifts))
        val step = MorningCandidate("step", "Send the form", day(26).atTime(9, 0), overdue = false, ownTime = false)
        assertEquals("a new thing", 1, rings(day(26), gifts.drop(1) + step))
        assertEquals("it stays and is not said again", 0, rings(day(27), gifts.drop(1) + step))
        assertEquals("one that went is forgotten", setOf("mia", "step"), said.items.keys)
    }
}
