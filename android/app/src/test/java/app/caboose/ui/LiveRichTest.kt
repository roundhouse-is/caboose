package app.caboose.ui

import app.caboose.agent.AgentEvent
import app.caboose.agent.Part
import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import app.caboose.agent.ToolStep
import app.caboose.agent.UiShow
import app.caboose.bills.Bill
import app.caboose.bills.BillNote
import app.caboose.data.ChatFiles
import app.caboose.data.Message
import app.caboose.documents.DocCard
import app.caboose.documents.DocKind
import app.caboose.letters.Letter
import app.caboose.letters.LetterNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LiveRichTest {
    private var now = 10_000L
    private val files = mutableSetOf<String>()
    private val tracker = LiveRichTracker(
        clock = { now },
        fileExists = { it in files },
        today = { LocalDate.of(2026, 12, 30) },
    )

    private fun running(id: String, name: String, result: String = "", risk: String = "remote", parts: List<Part> = emptyList()) =
        ToolStep(id, name, "{}", "running", result = result, risk = risk, parts = parts)

    @Test fun workingRowWaitsOneSecondAndHidesDuplicateStep() {
        val turn = tracker.beginTurn()
        tracker.onSteps(turn, listOf(running("s1", "image.generate")))
        assertNull(tracker.view(now).work)
        assertTrue(tracker.view(now).claimedStepIds.isEmpty())
        assertEquals(1_000L, tracker.view(now).nextDelayMs)

        now += 999L
        assertNull(tracker.view(now).work)
        assertEquals(1L, tracker.view(now).nextDelayMs)

        now += 1L
        val v = tracker.view(now)
        val w = v.work!!
        assertEquals(LiveRich.DRAWING, w.main)
        assertEquals("", w.second)
        assertTrue(w.canStop)
        assertEquals(LiveRich.STOP_DRAWING, w.stopDesc)
        assertTrue("s1" in v.claimedStepIds)
        assertEquals("Drawing an image. Stop, button. Stop drawing.", w.announcement)
        assertEquals(9_000L, v.nextDelayMs)
    }

    @Test fun quickToolUnderOneSecondNeverShowsWorkingRow() {
        val turn = tracker.beginTurn()
        tracker.onSteps(turn, listOf(running("s1", "web.search")))
        now += 750L
        assertNull(tracker.view(now).work)
        tracker.onSteps(turn, listOf(ToolStep("s1", "web.search", "{}", "done", risk = "read")))
        assertNull(tracker.view(now).work)
        assertTrue(tracker.view(now).claimedStepIds.isEmpty())
    }

    @Test fun imageSecondLinesAdvanceAtTenAndFortyFiveSeconds() {
        val turn = tracker.beginTurn()
        tracker.onSteps(turn, listOf(running("s1", "image.generate")))
        now += LiveRich.WORK_STILL_MS - 1L
        assertEquals("", tracker.view(now).work!!.second)
        now += 1L
        assertEquals(LiveRich.STILL_DRAWING, tracker.view(now).work!!.second)
        assertEquals(LiveRich.WORK_LONG_MS - LiveRich.WORK_STILL_MS, tracker.view(now).nextDelayMs)
        now += (LiveRich.WORK_LONG_MS - LiveRich.WORK_STILL_MS) - 1L
        assertEquals(LiveRich.STILL_DRAWING, tracker.view(now).work!!.second)
        now += 1L
        assertEquals(LiveRich.LONG_DRAWING, tracker.view(now).work!!.second)
        assertNull(tracker.view(now).nextDelayMs)
    }

    @Test fun progressAndPartsShowInWorkingRow() {
        val turn = tracker.beginTurn()
        tracker.onSteps(turn, listOf(running("s1", "image.generate", result = "Drawing 4 images")))
        now += LiveRich.WORK_WAIT_MS
        assertEquals("Drawing 4 images", tracker.view(now).work!!.main)
        // Updating progress keeps the original start time.
        now += 9_000L
        tracker.onSteps(turn, listOf(running("s1", "image.generate", result = "Drawing 4 images")))
        assertEquals(LiveRich.STILL_DRAWING, tracker.view(now).work!!.second)

        val parts = listOf(
            Part("One", Part.DONE),
            Part("Two", Part.DONE),
            Part("Three", Part.WORKING),
            Part("Four", Part.WAITING),
        )
        tracker.onSteps(turn, listOf(running("s2", "research", parts = parts)))
        now += LiveRich.WORK_WAIT_MS
        val w = tracker.view(now).work!!
        assertEquals("Researching\u2026", w.main)
        assertEquals("2 of 4 parts done", w.second)
    }

    @Test fun wordingMapAndFallbackMatchProposal() {
        assertEquals("Drawing an image\u2026", LiveWork.phrase("image.generate"))
        assertEquals("Writing the document\u2026", LiveWork.phrase("document.write"))
        assertEquals("Researching\u2026", LiveWork.phrase("research"))
        assertEquals("Searching the web\u2026", LiveWork.phrase("web.search"))
        assertEquals("Reading\u2026", LiveWork.phrase("web.fetch"))
        assertEquals("Reading\u2026", LiveWork.phrase("document.read"))
        assertEquals("Reading\u2026", LiveWork.phrase("bill.read"))
        assertEquals("Reading\u2026", LiveWork.phrase("letter.read"))
        assertEquals("Running code\u2026", LiveWork.phrase("code.run"))
        assertEquals("Using your computer\u2026", LiveWork.phrase("computer.files"))
        assertEquals("Using your computer\u2026", LiveWork.phrase("computer.job"))
        assertEquals("Using your computer\u2026", LiveWork.phrase("computer.website"))
        assertEquals("Using your computer\u2026", LiveWork.phrase("screen"))
        assertEquals("Working\u2026", LiveWork.phrase("calendar.read"))
        assertEquals("Read the calendar", LiveWork.secondLine(running("c1", "calendar.read", risk = "read"), 2_000L))
    }

    @Test fun stopAllowedOnlyForSafeToAbandonWork() {
        assertTrue(LiveWork.canStop(running("1", "image.generate", risk = "remote")))
        assertTrue(LiveWork.canStop(running("2", "document.write", risk = "local")))
        assertTrue(LiveWork.canStop(running("3", "research", risk = "remote")))
        assertTrue(LiveWork.canStop(running("4", "web.search", risk = "read")))
        assertTrue(LiveWork.canStop(running("5", "web.fetch", risk = "read")))
        assertTrue(LiveWork.canStop(running("6", "code.run", risk = "local")))
        assertTrue(LiveWork.canStop(running("7", "computer.job", risk = "remote")))
        assertTrue(LiveWork.canStop(running("8", "screen", risk = "remote")))

        assertFalse(LiveWork.canStop(running("9", "email.send", risk = "remote")))
        assertFalse(LiveWork.canStop(running("10", "calendar.add", risk = "phone")))
        assertFalse(LiveWork.canStop(running("11", "reminder.add", risk = "phone")))
        assertFalse(LiveWork.canStop(running("12", "message.draft", risk = "phone")))
        assertFalse(LiveWork.canStop(running("13", "memory.save", risk = "local")))
        assertFalse(LiveWork.canStop(running("14", "app.change", risk = "local")))
        assertFalse(LiveWork.canStop(running("15", "computer.act", risk = "remote")))
        assertFalse(LiveWork.canStop(running("16", "computer.sort", risk = "remote")))
    }

    @Test fun stopShowsStoppingThenStoppedAndDiscardsLateResult() {
        val turn = tracker.beginTurn()
        tracker.onSteps(turn, listOf(running("s1", "image.generate")))
        now += LiveRich.WORK_WAIT_MS
        assertEquals(turn, tracker.requestStop())
        val stopping = tracker.view(now).work!!
        assertTrue(stopping.isStopping)
        assertFalse(stopping.canStop)
        assertEquals(LiveRich.STOPPING, stopping.main)

        // Late result after Stop stays out of Live.
        files += "/late.png"
        assertFalse(tracker.onImage(turn, AgentEvent.Image("/late.png", "A cute puppy", "image-nsfw", "")))
        assertTrue(tracker.view(now).items.isEmpty())
        assertEquals(0L, tracker.state.value.readySeq)

        tracker.finishStop(turn)
        val stoppedView = tracker.view(now)
        val stopped = stoppedView.work!!
        assertTrue(stopped.isStopped)
        assertEquals(LiveRich.STOPPED, stopped.main)
        assertTrue("s1" in stoppedView.claimedStepIds)
        assertEquals(LiveRich.STOPPED_SHOW_MS, stoppedView.nextDelayMs)

        now += LiveRich.STOPPED_SHOW_MS - 1L
        assertNotNull(tracker.view(now).work)
        now += 1L
        tracker.tick(now)
        assertNull(tracker.view(now).work)
        assertTrue(tracker.view(now).claimedStepIds.isEmpty())
    }

    @Test fun supersededTurnResultIsDiscardedFromLive() {
        val t1 = tracker.beginTurn()
        tracker.onSteps(t1, listOf(running("s1", "image.generate")))
        now += LiveRich.WORK_WAIT_MS
        val t2 = tracker.beginTurn()
        assertFalse(tracker.acceptsTurn(t1))
        assertTrue(tracker.acceptsTurn(t2))
        files += "/old.png"
        assertFalse(tracker.onImage(t1, AgentEvent.Image("/old.png", "Old puppy", "image-nsfw", "")))
        assertTrue(tracker.view(now).items.isEmpty())
        assertEquals(0L, tracker.state.value.readySeq)
    }

    @Test fun pictureReplacesWorkingRowAndFoldsOlderPictureOnNewRequest() {
        val t1 = tracker.beginTurn()
        tracker.onSteps(t1, listOf(running("s1", "image.generate")))
        now += 2_000L
        files += "/p1.png"
        assertTrue(tracker.onImage(t1, AgentEvent.Image("/p1.png", "A cute puppy", "image-nsfw", ""), messageId = 11L))
        val v1 = tracker.view(now)
        assertNull(v1.work)
        assertEquals(1L, tracker.state.value.readySeq)
        val pic1 = v1.items.single() as LiveRichItem.Picture
        assertEquals(pic1.key, v1.openKey)
        assertEquals("A cute puppy", pic1.caption)
        assertTrue(pic1.fromWork)
        assertTrue("s1" in v1.claimedStepIds)

        // New image request starts: previous picture folds once the working row appears.
        val t2 = tracker.beginTurn()
        tracker.onSteps(t2, listOf(running("s2", "image.generate")))
        now += LiveRich.WORK_WAIT_MS
        val v2 = tracker.view(now)
        assertNotNull(v2.work)
        assertNull(v2.openKey)

        files += "/p2.png"
        assertTrue(tracker.onImage(t2, AgentEvent.Image("/p2.png", "", "image-nsfw", ""), messageId = 12L))
        val v3 = tracker.view(now)
        assertEquals(2L, tracker.state.value.readySeq)
        val pic2 = v3.items.last() as LiveRichItem.Picture
        assertEquals(pic2.key, v3.openKey)
        assertEquals("", pic2.caption)
    }

    @Test fun multiTakeCountsReadyOnlyAndUpdatesInPlaceWithoutReannouncing() {
        val turn = tracker.beginTurn()
        tracker.onSteps(turn, listOf(running("s1", "image.generate")))
        files += "/a.png"; files += "/b.png"; files += "/c.png"
        val partial = Tiles.encode(listOf(
            Tile(Tile.READY, "/a.png"),
            Tile(Tile.FAILED, why = "timeout"),
            Tile(Tile.READY, "/b.png"),
            Tile(Tile.MAKING),
        ))
        assertTrue(tracker.onImage(turn, AgentEvent.Image("", "A cute puppy", "image-nsfw", "", tiles = partial)))
        assertEquals(1L, tracker.state.value.readySeq)
        val p1 = tracker.view(now).items.single() as LiveRichItem.Picture
        assertEquals(listOf("/a.png", "/b.png"), p1.paths)
        assertEquals("1 of 2", LiveRich.badgeText(p1.shownIndex, p1.paths.size))

        val fuller = Tiles.encode(listOf(
            Tile(Tile.READY, "/a.png"),
            Tile(Tile.FAILED, why = "timeout"),
            Tile(Tile.READY, "/b.png"),
            Tile(Tile.READY, "/c.png"),
        ))
        assertTrue(tracker.onImage(turn, AgentEvent.Image("", "A cute puppy", "image-nsfw", "", tiles = fuller)))
        assertEquals(1L, tracker.state.value.readySeq)
        val p2 = tracker.view(now).items.single() as LiveRichItem.Picture
        assertEquals(listOf("/a.png", "/b.png", "/c.png"), p2.paths)
        assertEquals(0, p2.shownIndex)
        assertEquals("1 of 3", LiveRich.badgeText(p2.shownIndex, p2.paths.size))
    }

    @Test fun imageFailureUnavailableDeniedDeletedAndBlankStates() {
        // Real generation failure -> failed row replaces step line.
        val t1 = tracker.beginTurn()
        tracker.onSteps(t1, listOf(running("f1", "image.generate")))
        now += 1_500L
        tracker.onSteps(t1, listOf(ToolStep("f1", "image.generate", "{}", "failed", result = "Server error")))
        val v1 = tracker.view(now)
        assertNull(v1.work)
        assertTrue(v1.items.single() is LiveRichItem.FailedImage)
        assertTrue("f1" in v1.claimedStepIds)

        // Retry after failure with a different stepId in the same turn replaces failed row in place.
        files += "/retry.png"
        assertTrue(tracker.onImage(t1, AgentEvent.Image("/retry.png", "A cute puppy", "image-nsfw", ""), explicitStepId = "f1-retry"))
        assertTrue(tracker.view(now).items.single() is LiveRichItem.Picture)

        // A new failed row stays until the next turn begins.
        tracker.onSteps(t1, listOf(ToolStep("f1b", "image.generate", "{}", "failed", result = "Server error")))
        assertTrue(tracker.view(now).items.last() is LiveRichItem.FailedImage)
        val t2 = tracker.beginTurn()
        assertFalse(tracker.view(now).items.any { it is LiveRichItem.FailedImage })

        // No image model / unavailable -> no card, step line stays.
        tracker.onSteps(t2, listOf(ToolStep("f2", "image.generate", "{}", "failed", result = "No image model is chosen. Pick one in Settings.")))
        assertEquals(1, tracker.view(now).items.size)
        assertFalse("f2" in tracker.view(now).claimedStepIds)

        // Denied / skipped -> no card, step line stays.
        val t3 = tracker.beginTurn()
        tracker.onSteps(t3, listOf(ToolStep("d1", "image.generate", "{}", "denied", decision = "skipped")))
        assertEquals(1, tracker.view(now).items.size)
        assertFalse("d1" in tracker.view(now).claimedStepIds)

        // Blank path -> no card.
        val t4 = tracker.beginTurn()
        assertFalse(tracker.onImage(t4, AgentEvent.Image("", "Empty", "image-nsfw", "")))
        assertEquals(1, tracker.view(now).items.size)

        // Deleted / missing file -> deleted row.
        val t5 = tracker.beginTurn()
        assertTrue(tracker.onImage(t5, AgentEvent.Image(ChatFiles.DELETED, "Gone", "image-nsfw", "")))
        assertTrue(tracker.view(now).items.last() is LiveRichItem.DeletedImage)

        // Existing picture disappears on disk -> markMissing turns it into deleted row.
        val firstKey = tracker.view(now).items.first().key
        tracker.markMissing(firstKey)
        assertTrue(tracker.view(now).items.first() is LiveRichItem.DeletedImage)
    }

    @Test fun frameCapsAndCompactFallbackMatchSharedNumbers() {
        assertEquals(196f, LiveRich.pictureCap(892f, short = false, big = false), 0f)
        assertEquals(140f, LiveRich.pictureCap(640f, short = false, big = false), 0f)
        assertEquals(140f, LiveRich.pictureCap(420f, short = true, big = false), 0f)
        assertEquals(168f, LiveRich.pictureCap(874f, short = false, big = true), 0f)

        assertEquals(196f, LiveRich.pictureFrameHeight(196f, 236f, hasCaption = true, fontScale = 1f, big = false)!!, 0f)
        assertEquals(120f, LiveRich.pictureFrameHeight(196f, 160f, hasCaption = true, fontScale = 1f, big = false)!!, 0f)
        assertNull(LiveRich.pictureFrameHeight(196f, 159f, hasCaption = true, fontScale = 1f, big = false))
        assertEquals(120f, LiveRich.pictureFrameHeight(196f, 124f, hasCaption = false, fontScale = 1f, big = false)!!, 0f)
        assertNull(LiveRich.pictureFrameHeight(196f, 123f, hasCaption = false, fontScale = 1f, big = false))
        assertEquals(168f, LiveRich.pictureFrameHeight(168f, Float.POSITIVE_INFINITY, hasCaption = true, fontScale = 2f, big = true)!!, 0f)
    }

    @Test fun resultRowsAcceptOnlyRichTypesWithLargeViewsAndKeepOneOpen() {
        val turn = tracker.beginTurn()
        tracker.onSteps(turn, listOf(
            ToolStep("u1", UiShow.LABEL, "{}", "done"),
            ToolStep("u2", UiShow.LABEL, "{}", "done"),
            ToolStep("doc1", "document.write", "{}", "done"),
            ToolStep("b1", "bill.read", "{}", "done"),
            ToolStep("l1", "letter.read", "{}", "done"),
        ))

        val chartJson = UiShow.Turn().handle("""{"type":"chart","title":"Electricity","alt":"Highest Mar, 340 kWh","x":["Jan","Feb","Mar"],"y":[120,210,340]}""", emptyList()).stored
        val tableJson = UiShow.Turn().handle("""{"type":"table","title":"Prices","cols":["A"],"rows":[["1"]]}""", emptyList()).stored
        val noteJson = UiShow.Turn().handle("""{"type":"card","title":"Note","text":"Hello"}""", emptyList()).stored

        assertFalse(tracker.onCard(turn, AgentEvent.Card(tableJson, null), explicitStepId = "u2"))
        assertFalse(tracker.onCard(turn, AgentEvent.Card(noteJson, null), explicitStepId = "u2"))
        assertTrue(tracker.onCard(turn, AgentEvent.Card(chartJson, null), explicitStepId = "u1"))
        assertTrue(tracker.onDoc(turn, DocCard(42L, "Plan", "Summary", kind = DocKind.WEB), explicitStepId = "doc1"))

        val billNote = BillNote(Bill(payee = "Stadtwerke", amount = "84.20", currency = "EUR", due = "2027-01-15"))
        val billNoFile = Message(id = 1L, conversationId = "c", role = "system", content = "", createdAt = now, kind = BillNote.KIND)
        assertFalse(tracker.onBill(turn, billNote, billNoFile, explicitStepId = "b1"))
        files += "/bill.pdf"
        val billWithFile = billNoFile.copy(id = 2L, mediaPath = "/bill.pdf")
        assertTrue(tracker.onBill(turn, billNote, billWithFile, explicitStepId = "b1"))

        val letterNote = LetterNote(Letter(sender = "Town hall", says = "Renew permit"), files = listOf("letter.jpg"))
        val letterRow = Message(id = 3L, conversationId = "c", role = "system", content = "", createdAt = now, kind = LetterNote.KIND, mediaPath = "/media/letter.jpg")
        assertFalse(tracker.onLetter(turn, letterNote, letterRow, explicitStepId = "l1"))
        files += "/media/letter.jpg"
        assertTrue(tracker.onLetter(turn, letterNote, letterRow, explicitStepId = "l1"))

        val v = tracker.view(now)
        assertEquals(4, v.items.size)
        assertEquals(v.items.last().key, v.openKey)
        assertEquals("Chart \u00b7 Electricity", (v.items[0] as LiveRichItem.Result).title)
        assertEquals("Highest Mar, 340 kWh", (v.items[0] as LiveRichItem.Result).subtitle)
        assertEquals(LiveResultKind.Page, (v.items[1] as LiveRichItem.Result).kind)
        assertTrue(setOf("u1", "doc1", "b1", "l1").all { it in v.claimedStepIds })
        assertFalse("u2" in v.claimedStepIds)
    }

    @Test fun accessibilityLabelsMatchProposalStrings() {
        assertEquals("Generated image. A cute puppy.", LiveRich.pictureAccessibilityLabel(1, 0, "A cute puppy"))
        assertEquals("Generated image", LiveRich.pictureAccessibilityLabel(1, 0, ""))
        assertEquals("Generated images, 1 of 4. A cute puppy.", LiveRich.pictureAccessibilityLabel(4, 0, "A cute puppy"))
        assertEquals("Generated images, 2 of 4.", LiveRich.pictureAccessibilityLabel(4, 1, ""))
        assertEquals("Picture", LiveRich.compactTitle(1))
        assertEquals("4 pictures", LiveRich.compactTitle(4))
        assertEquals("No image was made. Ask again to try.", LiveRich.failedAccessibilityLabel())
        assertEquals("The picture is no longer on this phone.", LiveRich.deletedAccessibilityLabel())
        assertEquals("Chart \u00b7 Electricity. Highest Mar, 340 kWh.", LiveRich.resultAccessibilityLabel("Chart \u00b7 Electricity", "Highest Mar, 340 kWh", open = true))
        assertEquals("Chart \u00b7 Electricity", LiveRich.resultAccessibilityLabel("Chart \u00b7 Electricity", "Highest Mar, 340 kWh", open = false))
    }
}
