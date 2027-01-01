package app.caboose.watch

import app.caboose.actions.ActionGroup
import app.caboose.actions.ActionInput
import app.caboose.actions.ActionKind
import app.caboose.actions.ActionRules
import app.caboose.actions.ActionTarget
import app.caboose.actions.MorningCandidate
import app.caboose.actions.MorningNotice
import app.caboose.actions.MorningSaid
import app.caboose.agent.Builtins
import app.caboose.agent.Caps
import app.caboose.agent.ContextEngine
import app.caboose.agent.KeepRules
import app.caboose.agent.LinkFields
import app.caboose.agent.Outside
import app.caboose.agent.PartTools
import app.caboose.agent.StepWords
import app.caboose.agent.TempChat
import app.caboose.agent.Tier
import app.caboose.agent.ToolGroups
import app.caboose.agent.ToolNames
import app.caboose.agent.ToolShort
import app.caboose.agent.ruleHits
import app.caboose.folders.Folder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class WatchUiRulesTest {
    private val vectors: JsonObject by lazy {
        Json.parseToJsonElement(javaClass.getResource("/watch-ui.json")!!.readText()).jsonObject
    }
    private val serverWords = listOf("Müller", "Café", "Straße", "東京", "😀")

    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.b(k: String) = this[k]!!.jsonPrimitive.boolean

    private fun summary(id: Long, kind: String = WatchType.PAGE, state: String = WatchState.ON) = WatchSummary(
        id = id, title = "Watch $id", goal = "Updates", kind = kind, state = state,
    )

    @Test fun adaptiveShareChipMatchesSharedVectors() {
        for (el in vectors["shareChip"]!!.jsonArray) {
            val c = el.jsonObject
            assertEquals(c.s("name"), c.b("expectShop"), WatchUiRules.isShopOrListing(c.s("url")))
        }
    }

    @Test fun filterChipsShowOnlyAboveFiveOrMultipleTypes() {
        for (el in vectors["filterChips"]!!.jsonArray) {
            val c = el.jsonObject
            val watches = c["types"]!!.jsonArray.mapIndexed { idx, t -> summary(idx.toLong() + 1L, kind = t.jsonPrimitive.content) }
            assertEquals(c.s("name"), c.b("expectShow"), WatchUiRules.showFilterChips(watches))
        }
    }

    @Test fun singleFieldParserMatchesSharedVectors() {
        for (el in vectors["singleField"]!!.jsonArray) {
            val c = el.jsonObject
            val parsed = WatchUiRules.parseSingleField(c.s("input"))
            assertNotNull(c.s("name"), parsed)
            assertEquals(c.s("name"), c.s("expectUrl"), parsed!!.url)
            assertEquals(c.s("name"), c.s("expectQuery"), parsed.query)
            assertEquals(c.s("name"), c.b("expectEntity"), parsed.isEntity)
        }
    }

    @Test fun singleFieldParserHandlesBareHostEdgeCases() {
        val withPortAndTracking = WatchUiRules.parseSingleField("northline.example:8443/releases?utm_source=chat&tab=2")!!
        assertEquals("https://northline.example:8443/releases?tab=2", withPortAndTracking.url)
        assertEquals("", withPortAndTracking.query)
        assertFalse(withPortAndTracking.isEntity)

        for (topic in listOf("localhost.local", "192.168.1.5:3000/status", "foo.bar!noturl", "northline.example/releases\tnotes", "user@northline.example")) {
            val parsed = WatchUiRules.parseSingleField(topic)!!
            assertEquals(topic, "", parsed.url)
            assertEquals(topic, topic, parsed.query)
            assertFalse(topic, parsed.isEntity)
        }
    }

    @Test fun singleFieldAndTailPreserveUnicodeServerWords() {
        for (w in serverWords) {
            val parsed = WatchUiRules.parseSingleField("Watch updates for $w")
            assertNotNull(parsed)
            assertTrue(parsed!!.query.contains(w))
            val note = WatchUpdateNote(
                watchId = 1, eventId = 2, watchTitle = "Log $w", goal = "Changes $w",
                kind = WatchEventKind.ACTION, title = "Updated $w", quote = "Quote $w",
                url = "https://kestrel.example/log", host = "kestrel.example", checkedAt = 1_700_000_000_000L,
            )
            val tail = WatchNotes.tail(listOf(note), emptyList(), ZoneOffset.UTC)
            assertTrue("tail missing $w", tail.contains(w))
        }
    }

    @Test fun groupingAndStripSummaryMatchSharedVectors() {
        for (el in vectors["grouping"]!!.jsonArray) {
            val c = el.jsonObject
            val g = WatchUiRules.groupOf(summary(1L, state = c.s("state")))
            assertEquals(c.s("state"), c.s("expectGroup"), g.title)
        }
        val strip = vectors["stripSummary"]!!.jsonObject
        val watches = strip["states"]!!.jsonArray.mapIndexed { idx, s -> summary(idx.toLong() + 1L, state = s.jsonPrimitive.content) }
        assertEquals(strip.s("expect"), WatchUiRules.stripSummary(watches))
    }

    @Test fun disclosureAndStatusLinesContainNoCodesVendorNamesOrRoadmapLabels() {
        for (el in vectors["disclosure"]!!.jsonArray) {
            val c = el.jsonObject
            val got = WatchUiRules.disclosure(c.s("officialUrl"), c.b("externalEnabled"), c.b("isTopic"))
            assertEquals(c.s("name"), c.s("expect"), got)
            c["forbid"]!!.jsonArray.forEach { bad ->
                assertFalse("${c.s("name")} leaked ${bad.jsonPrimitive.content}", got.contains(bad.jsonPrimitive.content, ignoreCase = true))
            }
        }
        val sw = vectors["statusWords"]!!.jsonObject
        val forbidden = sw["forbid"]!!.jsonArray.map { it.jsonPrimitive.content }
        for (stEl in sw["states"]!!.jsonArray) {
            val st = stEl.jsonPrimitive.content
            val line = WatchUiRules.statusLine(summary(1L, state = st), emptyList(), 1_700_000_000_000L, ZoneOffset.UTC)
            for (bad in forbidden) {
                assertFalse("status '$st' leaked '$bad' in '$line'", line.contains(bad, ignoreCase = true))
            }
        }
    }

    @Test fun draftAndUpdateNotesRoundTripAndProseFallback() {
        val draft = WatchDraftNote(
            watchId = 7, title = "Kestrel Winter Build Log", goal = "Shipping delays",
            kind = WatchType.COMPOUND, officialUrl = "https://kestrel.example/log/winter-build-log",
            feedDiscovered = true, indexDiscovered = true, externalEnabled = true,
            query = "Kestrel Winter shipping delay", state = WatchState.DRAFT, at = 1_700_000_000_000L,
        )
        assertEquals(draft, WatchDraftNote.of(draft.encode()))

        val update = WatchUpdateNote(
            watchId = 7, eventId = 42, watchTitle = "Kestrel Winter Build Log", goal = "Shipping delays",
            kind = WatchEventKind.ACTION, sourceKind = WatchSourceKind.OFFICIAL,
            title = "Batch 2 delayed 3 weeks", quote = "Confirm your shipping address by 18 Jan.",
            url = "https://kestrel.example/log/winter-build-log", host = "kestrel.example",
            checkedAt = 1_700_000_000_000L, dueDay = "2027-01-18",
        )
        assertEquals(update, WatchUpdateNote.of(update.encode()))
        assertFalse(WatchUiRules.isProseFallback(update))
        assertTrue(WatchUiRules.isProseFallback(update.copy(quote = "")))

        val tail = WatchNotes.tail(listOf(update), listOf(draft), ZoneOffset.UTC)
        assertTrue(tail.contains("Confirm your shipping address by 18 Jan."))
        assertTrue(tail.contains("https://kestrel.example/log/winter-build-log"))
        assertTrue(tail.contains("2027-01-18"))
    }

    @Test fun remindHelperTargetsDayBeforeDueDay() {
        assertEquals("Remind me 17 Jan", WatchUiRules.remindLabel("2027-01-18"))
        val now = LocalDateTime.of(2027, 1, 10, 8, 0)
        val at = WatchUiRules.remindAtMillis("2027-01-18", now, ZoneOffset.UTC)
        assertNotNull(at)
        assertEquals(LocalDateTime.of(2027, 1, 17, 9, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), at)
        assertNull(WatchUiRules.remindAtMillis("invalid", now, ZoneOffset.UTC))
    }

    @Test fun trackerOverlapFindsKeptTripAndShoppingFolders() {
        val folders = listOf(
            Folder(id = 1, name = "Trip to Cedar City", kind = Folder.TRIP, state = Folder.KEPT, createdAt = 1),
            Folder(id = 2, name = "Your shopping", kind = "", state = Folder.KEPT, createdAt = 2),
        )
        assertEquals("Trip to Cedar City", WatchUiRules.findExistingTracker("Cedar City", "", folders))
        assertNull(WatchUiRules.findExistingTracker("EU battery rules", "https://northline.example/rules", folders))
    }

    @Test fun watchToolFollowsAdr0003AndTempChatAndRegistryContracts() {
        val def = Builtins.all.first { it.name == WatchTool.NAME }
        assertEquals("ask", def.defaultPerm)
        assertTrue(WatchTool.NAME in Caps.cardTools)
        assertTrue(WatchTool.NAME in PartTools.closed)
        assertTrue(KeepRules.sorted(WatchTool.NAME))
        assertEquals(WatchTool.NAME, KeepRules.tool(WatchTool.LABEL))
        assertEquals(WatchTool.NAME, StepWords.name(WatchTool.LABEL))
        assertTrue(StepWords.known(WatchTool.LABEL))
        assertEquals("the web", Outside.reads(WatchTool.NAME))
        assertEquals("the web", Outside.reads(WatchTool.LABEL))
        assertTrue(WatchTool.NAME in LinkFields.all)
        assertEquals(listOf(WatchTool.NAME), ToolGroups.of(ToolGroups.builtin, Builtins.all).toMap()["Watch a page or topic"]?.map { it.name })
        assertNotNull(ToolShort.of(WatchTool.NAME))
        assertTrue(ToolShort.of(WatchTool.NAME)!!.length <= 90)
        assertEquals("Watch a page or topic", ToolNames.plain(WatchTool.LABEL))

        // Temporary chat removes watch tool and adds plain-prose refusal rule without changing saved prompt.
        assertFalse(TempChat.offer(Builtins.all, temporary = true).any { it.name == WatchTool.NAME })
        assertTrue(TempChat.offer(Builtins.all, temporary = false).any { it.name == WatchTool.NAME })
        for (tier in Tier.entries) {
            val temp = ContextEngine.template(tier, temporary = true)
            assertTrue(tier.name, temp.contains("Watches need a saved chat"))
            assertTrue(tier.name, temp.contains("plain text"))
            assertFalse(tier.name, ContextEngine.template(tier, temporary = false).contains("Watches need a saved chat"))
        }

        // Intent triggers pick up keep-an-eye-on requests.
        assertTrue(WatchTool.NAME in ruleHits(Builtins.all, "Keep an eye on https://kestrel.example/log/winter-build-log for shipping delays"))
        assertTrue(WatchTool.NAME in ruleHits(Builtins.all, "Monitor EU right-to-repair battery rules"))
    }

    @Test fun yourTurnRowsAndMorningNoticeDedupRespectWatchRules() {
        val today = LocalDate.of(2027, 1, 10)
        val board = ActionRules.build(
            listOf(
                ActionInput(
                    id = "watch:action:1",
                    kind = ActionKind.WATCH_ACTION,
                    title = "Confirm address by 18 Jan",
                    fromKind = "Watch",
                    fromName = "Kestrel Winter Log",
                    at = 1_700_000_000_000L,
                    dueDay = today,
                    target = ActionTarget.WatchAction(1L, 1L, "https://kestrel.example/log"),
                ),
                ActionInput(
                    id = "watch:blocked:2",
                    kind = ActionKind.WATCH_BLOCKED,
                    title = "Cedar Club: sign in to check",
                    fromKind = "Watch",
                    fromName = "Page",
                    at = 1_700_000_000_100L,
                    dueDay = today,
                    target = ActionTarget.WatchIssue(2L, "https://cedar.example"),
                ),
                ActionInput(
                    id = "watch:failed:3",
                    kind = ActionKind.WATCH_FAILED,
                    title = "Northline: could not check",
                    fromKind = "Watch",
                    fromName = "Topic",
                    at = 1_700_000_000_200L,
                    dueDay = today,
                    target = ActionTarget.WatchIssue(3L),
                ),
            ),
            today,
        )
        val actionRow = board.rows.first { it.kind == ActionKind.WATCH_ACTION }
        assertEquals(ActionGroup.TODAY, actionRow.group)
        assertEquals("Open page", actionRow.button)
        assertEquals("Done", ActionRules.secondButton(ActionKind.WATCH_ACTION))
        assertEquals("Open page", board.rows.first { it.kind == ActionKind.WATCH_BLOCKED }.button)
        assertEquals("Check now", board.rows.first { it.kind == ActionKind.WATCH_FAILED }.button)

        // All lock-screen watch notices use the exact universal redacted copy.
        for (kind in listOf(ActionKind.WATCH_ACTION, ActionKind.WATCH_BLOCKED, ActionKind.WATCH_FAILED)) {
            assertEquals(WatchNoticePolicy.LOCKED_TEXT, ActionRules.lockedWords(kind))
        }

        // Immediate ACTION recorded in MorningSaid prevents repeat in MorningNotice.
        val key = WatchNoticePolicy.morningKey(1L, "ev:1")
        val plan = MorningNotice.plan(listOf(MorningCandidate(key, "Kestrel: Confirm address", "Page", today, rings = true)), today)
        assertNotNull(plan.gathered)
        val alreadySaid = MorningSaid(day = today.toString(), items = mapOf(key to today.toString()))
        assertFalse(MorningNotice.speaks(plan.gathered!!, alreadySaid, today))
    }

    @Test fun watchRunTimesSummarizeMatchesSharedVectors() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/run-times.json")!!.readText()).jsonObject
        assertEquals(doc["onTimeMinutes"]!!.jsonPrimitive.int, WatchLimits.ON_TIME_MINUTES)
        assertEquals(doc["keptDays"]!!.jsonPrimitive.int, WatchLimits.RUN_TIMES_KEPT_DAYS)
        val kindOrder = listOf("timetable", "mail", "watch", "watching")
        for (el in doc["cases"]!!.jsonArray) {
            val c = el.jsonObject
            val name = c.s("name")
            val nowMs = Instant.parse(c.s("now")).toEpochMilli()
            val entries = c["runs"]!!.jsonArray.mapIndexed { idx, rEl ->
                val r = rEl.jsonObject
                WatchRunTimes.Entry(
                    n = idx + 1,
                    kind = r.s("kind"),
                    plannedMs = Instant.parse(r.s("planned")).toEpochMilli(),
                    startedMs = r["started"]?.jsonPrimitive?.contentOrNull?.let { Instant.parse(it).toEpochMilli() },
                    way = r["way"]?.jsonPrimitive?.contentOrNull,
                    end = r["end"]?.jsonPrimitive?.contentOrNull,
                )
            }
            val got = kindOrder.mapNotNull { kind -> WatchRunTimes.summarize(entries, nowMs, kind) }
            val want = c["expect"]!!.jsonArray.map { eEl ->
                val e = eEl.jsonObject
                WatchRunTimes.Line(
                    kind = e.s("kind"),
                    onTime = e["onTime"]!!.jsonPrimitive.int,
                    late = e["late"]!!.jsonPrimitive.int,
                    opened = e["opened"]!!.jsonPrimitive.int,
                    missed = e["missed"]!!.jsonPrimitive.int,
                    cut = e["cut"]!!.jsonPrimitive.int,
                    failed = e["failed"]!!.jsonPrimitive.int,
                    medianLate = e["medianLate"]?.jsonPrimitive?.intOrNull,
                    worstLate = e["worstLate"]?.jsonPrimitive?.intOrNull,
                )
            }
            assertEquals(name, want, got)
        }
    }

    @Test fun priceUnificationMatchesSharedVectors() {
        val sec = vectors["priceUnification"]!!.jsonObject
        val items = sec["items"]!!.jsonArray
        for (el in items) {
            val c = el.jsonObject
            val p = WatchUiRules.PriceItemInput(
                id = 1L,
                title = "Orrin T3",
                state = c.s("state"),
                line = "169 € at Northmarket",
                cheaperCount = c["cheaperCount"]!!.jsonPrimitive.int,
                hasAlert = c.b("hasAlert"),
                pausedAll = c.b("pausedAll"),
                isGiftIdea = c.b("isGiftIdea"),
            )
            val got = WatchUiRules.unifiedItems(emptyList(), listOf(p))
            if (c.b("expectIncluded")) {
                assertEquals(c.s("name"), 1, got.size)
                assertEquals(c.s("name"), c.s("expectState"), got.single().summary.state)
                assertEquals(c.s("name"), WatchType.PRICE, got.single().summary.kind)
            } else {
                assertTrue(c.s("name"), got.isEmpty())
            }
        }
        val fc = sec["filterChipsWithPrice"]!!.jsonObject
        val mixed = fc["types"]!!.jsonArray.mapIndexed { idx, t -> summary(idx.toLong() + 1L, kind = t.jsonPrimitive.content) }
        assertEquals(fc.b("expectShow"), WatchUiRules.showFilterChips(mixed))

        val ss = sec["stripSummaryWithDeal"]!!.jsonObject
        val standing = ss["standingStates"]!!.jsonArray.mapIndexed { idx, st -> summary(idx.toLong() + 1L, state = st.jsonPrimitive.content) }
        val dealPrice = WatchUiRules.PriceItemInput(
            id = 9L, title = "Orrin T3", state = "on", line = "159 €", cheaperCount = ss["priceCheaperCount"]!!.jsonPrimitive.int,
        )
        assertEquals(ss.s("expect"), WatchUiRules.stripSummaryItems(WatchUiRules.unifiedItems(standing, listOf(dealPrice))))

        for (el in sec["shopShortcut"]!!.jsonArray) {
            val c = el.jsonObject
            val count = c["activeCount"]!!.jsonPrimitive.int
            val cheaper = c["cheaperCount"]!!.jsonPrimitive.int
            val list = if (c.b("giftOnly")) {
                listOf(WatchUiRules.PriceItemInput(id = 1L, title = "Gift", state = "on", line = "", isGiftIdea = true))
            } else {
                (1..count).map { idx ->
                    WatchUiRules.PriceItemInput(id = idx.toLong(), title = "Item $idx", state = "on", line = "", cheaperCount = if (idx == 1) cheaper else 0)
                }
            }
            assertEquals(c.s("name"), c.s("expect"), WatchUiRules.shopShortcutSummary(list, c.b("paused")))
        }
    }

    @Test fun followUpRoundTripsAndCheckInActionRulesStayCalm() {
        val followUp = WatchFollowUp(
            mode = WatchFollowUpMode.REPORT_DEEP,
            ranAt = 1_700_000_000_000L,
            pagesChecked = listOf("https://kestrel.example/portal/confirm"),
            summary = "Use the portal to confirm address.",
            actionUrl = "https://kestrel.example/portal/confirm",
            actionUrlLabel = "Confirm address",
            dueDay = "2027-01-18",
            mailTo = "support@kestrel.example",
            mailSubject = "Address confirmation",
            mailBody = "Hello, confirming Batch 2.",
        )
        assertEquals(followUp, WatchFollowUp.of(followUp.encode()))
        assertTrue(followUp.hasContent)
        assertFalse(WatchFollowUp(pagesChecked = listOf("https://kestrel.example/portal")).hasContent)
        assertTrue(WatchFollowUp(summary = "Summary").hasContent)
        assertTrue(WatchFollowUp(skippedReason = "Needs a connection.").hasContent)
        assertTrue(WatchFollowUp(dueDay = "2027-01-18").hasContent)
        val update = WatchUpdateNote(
            watchId = 1L, eventId = 2L, watchTitle = "Kestrel", goal = "Delays",
            kind = WatchEventKind.ACTION, title = "Batch 2 update", quote = "Confirm by 18 Jan.",
            followUp = followUp,
        )
        val tail = WatchNotes.tail(listOf(update), emptyList(), ZoneOffset.UTC)
        assertTrue(tail.contains("Use the portal to confirm address."))
        assertTrue(tail.contains("https://kestrel.example/portal/confirm"))
        assertTrue(tail.contains("Unsent mail draft prepared: Address confirmation"))

        val today = LocalDate.of(2027, 4, 1)
        val board = ActionRules.build(
            listOf(
                ActionInput(
                    id = "watch:checkin:1",
                    kind = ActionKind.WATCH_CHECK_IN,
                    title = "Still watching Kestrel?",
                    fromKind = "Watch",
                    fromName = "Page",
                    at = 1_700_000_000_000L,
                    note = "No updates for 3 months.",
                    target = ActionTarget.WatchCheckIn(1L, 10L),
                ),
            ),
            today,
        )
        val row = board.rows.single()
        assertEquals(ActionGroup.LOOK, row.group)
        assertEquals(0, board.count)
        assertEquals("Keep watching", row.button)
        assertEquals("Pause", ActionRules.secondButton(ActionKind.WATCH_CHECK_IN))
        assertEquals(listOf("Stop watching", "Open watch"), row.menu)
        assertEquals(WatchNoticePolicy.LOCKED_TEXT, ActionRules.lockedWords(ActionKind.WATCH_CHECK_IN))
    }

    @Test fun entityStatusCardHelpersAndNoteRoundTripMatchSharedVectors() {
        val sec = vectors["entityStatusCard"]!!.jsonObject
        val forbid = sec["forbid"]!!.jsonArray.map { it.jsonPrimitive.content }
        for (el in sec["endedLampWords"]!!.jsonArray) {
            val c = el.jsonObject
            val got = WatchUiRules.endedLampWord(c.s("terminalState"))
            assertEquals(c.s("terminalState"), c.s("expect"), got)
            forbid.forEach { bad -> assertFalse("ended word leaked $bad", got.contains(bad, ignoreCase = true)) }
        }
        for (el in sec["sourceLines"]!!.jsonArray) {
            val c = el.jsonObject
            val got = WatchUiRules.entitySourceLine(c.s("sourceKind"), c.s("host"))
            assertEquals(c.s("expect"), got)
            forbid.forEach { bad -> assertFalse("source line leaked $bad", got.contains(bad, ignoreCase = true)) }
        }

        val facts = listOf(
            WatchEntityFact("Status", "Landed"),
            WatchEntityFact("Arrival", "17:42"),
            WatchEntityFact("Terminal", "Terminal 1"),
        )
        val note = WatchUpdateNote(
            watchId = 9L,
            eventId = 99L,
            watchTitle = "Flight NV 412",
            goal = "Status",
            kind = WatchEventKind.ENDED,
            sourceKind = WatchSourceKind.EXTERNAL,
            title = "Northview 412 arrived",
            quote = "Flight NV 412 landed at 17:42 at Terminal 1.",
            checkedAt = 1_798_834_500_000L,
            watchKind = WatchType.ENTITY,
            terminalState = WatchTerminal.LANDED,
            entityFacts = facts,
        )
        assertEquals(note, WatchUpdateNote.of(note.encode()))
        val tail = WatchNotes.tail(listOf(note), emptyList(), ZoneOffset.UTC)
        assertTrue(tail.contains("Facts: Status: Landed · Arrival: 17:42 · Terminal: Terminal 1"))

        val legacyNoteJson = """{"watchId":9,"eventId":98,"watchTitle":"NV 412","kind":"fyi","sourceKind":"external","title":"Update","checkedAt":1000}"""
        val decoded = WatchUpdateNote.of(legacyNoteJson)!!
        assertEquals("", decoded.watchKind)
        assertEquals("", decoded.terminalState)
        assertTrue(decoded.entityFacts.isEmpty())

        // latestEntityStatus prefers snapshot, rejects non-entity, and refuses stale facts across resets and ends.
        val snap = WatchEntityStatus(facts = facts, checkedAt = 1_798_834_500_000L)
        val entityWithSnap = summary(9L, kind = WatchType.ENTITY, state = WatchState.ENDED).copy(terminalState = WatchTerminal.LANDED, entityStatus = snap)
        assertEquals(snap, WatchUiRules.latestEntityStatus(entityWithSnap, emptyList()))
        assertNull(WatchUiRules.latestEntityStatus(summary(10L, kind = WatchType.PAGE).copy(entityStatus = snap), emptyList()))
        val staleFyi = WatchEventSummary(id = 1L, watchId = 9L, kind = WatchEventKind.FYI, sourceKind = WatchSourceKind.EXTERNAL, title = "On time", checkedAt = 100L, entityFacts = listOf(WatchEntityFact("Status", "On time")))
        val endedNoSnap = summary(9L, kind = WatchType.ENTITY, state = WatchState.ENDED).copy(terminalState = WatchTerminal.LANDED, entityStatus = null)
        assertNull(WatchUiRules.latestEntityStatus(endedNoSnap, listOf(staleFyi)))
        val endedWithFacts = WatchEventSummary(id = 2L, watchId = 9L, kind = WatchEventKind.ENDED, sourceKind = WatchSourceKind.EXTERNAL, title = "Landed", checkedAt = 200L, entityFacts = facts)
        assertEquals(WatchEntityStatus(facts, 200L), WatchUiRules.latestEntityStatus(endedNoSnap, listOf(staleFyi, endedWithFacts)))
        val timedOutNoSnap = summary(9L, kind = WatchType.ENTITY, state = WatchState.ENDED).copy(terminalState = "", entityStatus = null)
        assertNull(WatchUiRules.latestEntityStatus(timedOutNoSnap, listOf(staleFyi)))
        val archivedNoSnap = summary(9L, kind = WatchType.ENTITY, state = WatchState.ARCHIVED).copy(terminalState = WatchTerminal.LANDED, entityStatus = null)
        assertNull(WatchUiRules.latestEntityStatus(archivedNoSnap, listOf(staleFyi)))
        assertEquals(WatchEntityStatus(facts, 200L), WatchUiRules.latestEntityStatus(archivedNoSnap, listOf(staleFyi, endedWithFacts)))
        // Newer fact-free ENDED event never resurrects an earlier ENDED event's facts.
        val factFreeEnded = WatchEventSummary(id = 3L, watchId = 9L, kind = WatchEventKind.ENDED, sourceKind = WatchSourceKind.EXTERNAL, title = "Timed out", checkedAt = 300L, entityFacts = emptyList())
        val midFyi = WatchEventSummary(id = 4L, watchId = 9L, kind = WatchEventKind.FYI, sourceKind = WatchSourceKind.EXTERNAL, title = "Delayed", checkedAt = 250L, entityFacts = listOf(WatchEntityFact("Status", "Delayed")))
        assertNull(WatchUiRules.latestEntityStatus(timedOutNoSnap, listOf(factFreeEnded, midFyi, endedWithFacts)))
        assertNull(WatchUiRules.latestEntityStatus(archivedNoSnap, listOf(factFreeEnded, endedWithFacts)))
        // READING and ON after prior ENDED ignore stale facts; ON accepts facts strictly after newest ENDED.
        val readingNoSnap = summary(9L, kind = WatchType.ENTITY, state = WatchState.READING).copy(entityStatus = null)
        assertNull(WatchUiRules.latestEntityStatus(readingNoSnap, listOf(midFyi, endedWithFacts, staleFyi)))
        val onNoSnap = summary(9L, kind = WatchType.ENTITY, state = WatchState.ON).copy(entityStatus = null)
        val sameTimeFyi = midFyi.copy(id = 5L, checkedAt = 200L)
        assertNull(WatchUiRules.latestEntityStatus(onNoSnap, listOf(endedWithFacts, staleFyi)))
        assertNull(WatchUiRules.latestEntityStatus(onNoSnap, listOf(sameTimeFyi, endedWithFacts)))
        assertEquals(WatchEntityStatus(midFyi.entityFacts, 250L), WatchUiRules.latestEntityStatus(onNoSnap, listOf(midFyi, endedWithFacts, staleFyi)))
    }
}
