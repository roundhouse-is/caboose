import CoreGraphics
import Foundation
import Testing
@testable import Caboose

@MainActor @Suite struct LiveRichTests {
    private final class TestClock {
        var now: Int64 = 10_000
    }

    private func makeState(_ clock: TestClock, notes: @escaping (String) -> Void = { _ in }) -> LiveRichState {
        LiveRichState(
            nowMs: { clock.now },
            sleepMs: { _ in try await Task.sleep(for: .seconds(3_600)) },
            announce: notes
        )
    }

    private func step(_ id: String = "c1", tool: String, state: Step.State = .running, args: String = "{}", result: String = "", parts: [Part]? = nil, title: String? = nil) -> Step {
        Step(id: id, tool: tool, arguments: args, state: state, result: result, title: title, parts: parts)
    }

    // MARK: Shared numbers & LiveRoom

    @Test func sharedNumbersMatchProposalAndRoomConstraints() {
        #expect(LiveRichMetrics.cardGap == 8)
        #expect(LiveRichMetrics.row == 56)
        #expect(LiveRichMetrics.rowTwo == 72)
        #expect(LiveRichMetrics.rowThumb == 40)
        #expect(LiveRichMetrics.pictureMax == 196)
        #expect(LiveRichMetrics.pictureLow == 140)
        #expect(LiveRichMetrics.pictureBig == 168)
        #expect(LiveRichMetrics.pictureMin == 120)
        #expect(LiveRichMetrics.pictureBadgeInset == 6)
        #expect(LiveRichMetrics.workWaitMs == 1_000)
        #expect(LiveRichMetrics.workStillMs == 10_000)
        #expect(LiveRichMetrics.workLongMs == 45_000)
        #expect(LiveRichMetrics.stoppedShowMs == 1_500)
        #expect(LiveRichMetrics.pictureCardNormal == 236)

        // Normal, small/landscape, largest, clamp, and compact fallback below 120.
        #expect(LiveRichMetrics.pictureFrame(window: 860, rest: 320, hasCaption: true, big: false, short: false) == 196)
        #expect(LiveRichMetrics.pictureFrame(window: 640, rest: 320, hasCaption: true, big: false, short: false) == 140)
        #expect(LiveRichMetrics.pictureFrame(window: 860, rest: 320, hasCaption: true, big: false, short: true) == 140)
        #expect(LiveRichMetrics.pictureFrame(window: 860, rest: 80, hasCaption: true, big: true, short: false) == 168)
        #expect(LiveRichMetrics.pictureFrame(window: 860, rest: 180, hasCaption: true, big: false, short: false) == 140)
        #expect(LiveRichMetrics.pictureFrame(window: 860, rest: 159, hasCaption: true, big: false, short: false) == nil)
        #expect(LiveRichMetrics.pictureFrame(window: 860, rest: 136, hasCaption: false, big: false, short: false) == 120)

        // Working row (56), two-line/failed row (72), and normal picture card (236) keep word top, buttons and 3/2 lines intact.
        let base = LiveRoom.place(room: 600, picture: 96, tag: 60, line: 35, lines: 3, asks: 0, rest: 0)
        for restH in [LiveRichMetrics.row, LiveRichMetrics.rowTwo, LiveRichMetrics.pictureCardNormal] {
            let p = LiveRoom.place(room: 600, picture: 96, tag: 60, line: 35, lines: 3, asks: 0, rest: restH)
            #expect(p.picture)
            #expect(p.top == base.top)
            #expect(p.rest == restH)
            #expect(p.words >= 3 * 35)
        }
        let small = LiveRoom.place(room: 420, picture: 72, tag: 50, line: 30, lines: 2, asks: 0, rest: LiveRichMetrics.pictureCardNormal)
        #expect(small.picture && small.words >= 2 * 30)
    }

    // MARK: Working row timing, wording, progress & announcements

    @Test func workingRowWaitsOneSecondThenUpdatesAtTenAndFortyFiveSeconds() {
        let clock = TestClock()
        var heard: [String] = []
        let rich = makeState(clock) { heard.append($0) }
        rich.beginTurn()

        let draw = step("d1", tool: "image_generate", args: #"{"prompt":"A cute puppy"}"#)
        rich.stepped([draw], drawing: "Drawing")
        #expect(!rich.work.isVisible)
        #expect(!rich.hiddenStepIds.contains("d1"))

        clock.now += 999
        rich.reconcile(now: clock.now)
        #expect(!rich.work.isVisible)

        clock.now += 1
        rich.reconcile(now: clock.now)
        guard case .running(let id, _, let copy1, _) = rich.work else {
            Issue.record("expected running working row")
            return
        }
        #expect(id == "d1")
        #expect(copy1.mainLine == "Drawing an image…")
        #expect(copy1.detailLine == nil)
        #expect(copy1.canStop)
        #expect(copy1.stopLabel == "Stop drawing")
        #expect(rich.hiddenStepIds.contains("d1"))
        #expect(heard == ["Drawing an image. Stop, button."])

        // Reconciling again does not duplicate the announcement.
        rich.reconcile(now: clock.now)
        #expect(heard.count == 1)

        // 10 s: "Still drawing."
        clock.now = 20_000
        rich.reconcile(now: clock.now)
        if case .running(_, _, let copy10, _) = rich.work {
            #expect(copy10.detailLine == "Still drawing.")
            #expect(rich.work.isTwoLine)
        } else {
            Issue.record("expected 10 s running row")
        }
        #expect(heard == ["Drawing an image. Stop, button.", "Still drawing."])

        // 45 s: "Still drawing. This is taking longer than usual."
        clock.now = 55_000
        rich.reconcile(now: clock.now)
        if case .running(_, _, let copy45, _) = rich.work {
            #expect(copy45.detailLine == "Still drawing. This is taking longer than usual.")
        } else {
            Issue.record("expected 45 s running row")
        }
        #expect(heard == ["Drawing an image. Stop, button.", "Still drawing.", "Still drawing. This is taking longer than usual."])

        // Quick tool finishing before 1 s never shows a row or announces.
        rich.beginTurn()
        let quickHeard = heard.count
        rich.stepped([step("q1", tool: "web_search", state: .running)])
        clock.now += 500
        rich.reconcile(now: clock.now)
        rich.stepped([step("q1", tool: "web_search", state: .done)])
        #expect(!rich.work.isVisible)
        #expect(heard.count == quickHeard)
    }

    @Test func wordingMapProgressAndPartsList() {
        let cases: [(tool: String, expected: String, stop: String)] = [
            ("image_generate", "Drawing an image…", "Stop drawing"),
            ("document.write", "Writing the document…", "Stop writing the document"),
            ("document_write", "Writing the document…", "Stop writing the document"),
            ("research", "Researching…", "Stop researching"),
            ("web.search", "Searching the web…", "Stop searching the web"),
            ("web_search", "Searching the web…", "Stop searching the web"),
            ("web.fetch", "Reading…", "Stop reading"),
            ("document_read", "Reading…", "Stop reading"),
            ("bill_read", "Reading…", "Stop reading"),
            ("letter_read", "Reading…", "Stop reading"),
            ("code.run", "Running code…", "Stop running code"),
            ("computer.job", "Using your computer…", "Stop using your computer"),
            ("screen", "Using your computer…", "Stop using your computer"),
        ]
        for c in cases {
            let copy = LiveWork.copy(tool: c.tool, plainName: "Tool", arguments: "{}", parts: nil, progress: nil, elapsedMs: 1_000)
            #expect(copy.mainLine == c.expected, "\(c.tool)")
            #expect(copy.stopLabel == c.stop, "\(c.tool)")
            #expect(copy.canStop, "\(c.tool)")
        }

        let unknown = LiveWork.copy(tool: "custom_lookup", plainName: "Custom lookup", arguments: "{}", parts: nil, progress: nil, elapsedMs: 1_000)
        #expect(unknown.mainLine == "Working…")
        #expect(unknown.detailLine == "Custom lookup")
        #expect(!unknown.canStop)

        // Real progress replaces the image main line.
        let four = LiveWork.copy(tool: "image_generate", plainName: "Draw an image", arguments: #"{"count_n":4}"#, parts: nil, progress: "Drawing 4 images", elapsedMs: 1_000)
        #expect(four.mainLine == "Drawing 4 images")
        let inferredFour = LiveWork.copy(tool: "image_generate", plainName: "Draw an image", arguments: #"{"count_n":4}"#, parts: nil, progress: "Drawing", elapsedMs: 1_000)
        #expect(inferredFour.mainLine == "Drawing 4 images")

        // Parts list shows "2 of 4 parts done" in the small line.
        let parts = [
            Part(name: "A", state: Part.done),
            Part(name: "B", state: Part.done),
            Part(name: "C", state: Part.working),
            Part(name: "D", state: Part.waiting),
        ]
        let partCopy = LiveWork.copy(tool: "delegate", plainName: "Parts", arguments: "{}", parts: parts, progress: nil, elapsedMs: 2_000)
        #expect(partCopy.detailLine == "2 of 4 parts done")
        #expect(partCopy.canStop)
    }

    @Test func stopOnlyOfferedForSafeToAbandonTools() {
        for safe in ["image_generate", "document_write", "research", "web_search", "web_fetch", "code_run", "computer_files", "computer_job", "computer_sort", "computer_website", "screen"] {
            #expect(LiveWork.canStop(safe), "\(safe)")
        }
        for unsafe in ["email_send", "email_draft", "calendar_add", "calendar_change", "reminder_add", "alarm_set", "timer_set", "memory_save", "computer_act", "browser_click", "browser_type", "server__write"] {
            #expect(!LiveWork.canStop(unsafe), "\(unsafe)")
        }
    }

    // MARK: Stop, supersede & late results

    @Test func stopCancelsTurnKeepsLiveOpenAndDropsLateImage() {
        let clock = TestClock()
        var heard: [String] = []
        let rich = makeState(clock) { heard.append($0) }
        let turn = rich.beginTurn()
        rich.stepped([step("d1", tool: "image_generate")], drawing: "Drawing")
        clock.now += 1_500
        rich.reconcile(now: clock.now)

        var cancelled = 0
        #expect(rich.requestStop { cancelled += 1 })
        #expect(cancelled == 1)
        if case .stopping(let id, _, _) = rich.work { #expect(id == "d1") } else { Issue.record("expected stopping") }

        // Late picture from the stopped turn stays in chat only.
        rich.pictureAdded(entryId: UUID(), file: "late.png", caption: "A cute puppy", stepId: "d1", turn: turn)
        #expect(rich.items.isEmpty)

        // Steps clear -> transitions to Stopped and announces once.
        rich.stepped([], drawing: nil)
        if case .stopped(let id, _) = rich.work { #expect(id == "d1") } else { Issue.record("expected stopped") }
        #expect(heard.contains("Stopped"))

        clock.now += 1_499
        rich.reconcile(now: clock.now)
        #expect(rich.work.isVisible)

        clock.now += 1
        rich.reconcile(now: clock.now)
        #expect(!rich.work.isVisible)
    }

    @Test func supersededTurnIgnoresLateImage() {
        let clock = TestClock()
        let rich = makeState(clock)
        let first = rich.beginTurn()
        rich.stepped([step("d1", tool: "image_generate")])
        clock.now += 2_000
        rich.reconcile(now: clock.now)

        rich.supersedeTurn()
        #expect(!rich.work.isVisible)
        rich.pictureAdded(entryId: UUID(), file: "old.png", caption: "Old puppy", stepId: "d1", turn: first)
        #expect(rich.items.isEmpty)
    }

    // MARK: Picture card state machine & accessibility

    @Test func pictureCardReplacesWorkingRowUpdatesTakesFoldsAndHandlesMissingOrFailed() {
        let clock = TestClock()
        var heard: [String] = []
        let rich = makeState(clock) { heard.append($0) }
        let turn1 = rich.beginTurn()
        rich.stepped([step("p1", tool: "image_generate")])
        clock.now += 2_000
        rich.reconcile(now: clock.now)
        #expect(rich.work.isVisible)

        let e1 = UUID(), e2 = UUID(), e3 = UUID()
        rich.pictureAdded(entryId: e1, file: "p1.png", caption: "A cute puppy", stepId: "p1", turn: turn1)
        #expect(!rich.work.isVisible)
        #expect(rich.hiddenStepIds.contains("p1"))
        #expect(heard.filter { $0 == "Image ready." }.count == 1)

        // While the step is still running for takes 2 and 3, the working row does not come back.
        rich.stepped([step("p1", tool: "image_generate", state: .running)], drawing: "Drawing 2 of 3")
        #expect(!rich.work.isVisible)

        rich.pictureAdded(entryId: e2, file: "p2.png", caption: "A cute puppy", stepId: "p1", turn: turn1)
        rich.pictureAdded(entryId: e3, file: "p3.png", caption: "A cute puppy", stepId: "p1", turn: turn1)
        #expect(heard.filter { $0 == "Image ready." }.count == 1)

        if case .picture(let pic) = rich.items.first {
            #expect(pic.readyTakes.count == 3)
            #expect(pic.badgeText == "1 of 3")
            #expect(pic.compactTitle == "3 pictures")
            #expect(pic.accessibilityLabel == "Generated images, 1 of 3. A cute puppy.")
        } else {
            Issue.record("expected picture item")
        }

        // Deleting one take updates the ready count without turning into a deleted row.
        rich.markPictureDeleted(entryId: e2)
        if case .picture(let pic) = rich.items.first {
            #expect(pic.readyTakes.count == 2)
            #expect(pic.badgeText == "1 of 2")
            #expect(!pic.isDeleted)
        }

        // Deleting all takes switches to the deleted row copy.
        rich.markPictureDeleted(entryId: e1)
        rich.markPictureDeleted(entryId: e3)
        if case .picture(let pic) = rich.items.first {
            #expect(pic.isDeleted)
            #expect(pic.accessibilityLabel == "The picture is no longer on this phone.")
        }

        // Empty caption produces nil caption line and label without trailing sentence.
        let turn2 = rich.beginTurn()
        rich.pictureAdded(entryId: UUID(), file: "plain.png", caption: "   ", stepId: "p2", turn: turn2)
        if case .picture(let pic) = rich.items.last {
            #expect(pic.trimmedCaption == nil)
            #expect(pic.accessibilityLabel == "Generated image")
        }

        // Empty image payload creates no card.
        rich.pictureAdded(entryId: UUID(), file: "blank.png", caption: "Blank", stepId: "blank", turn: turn2, isEmpty: true)
        #expect(!rich.items.contains { $0.stepId == "blank" })

        // Failed image shows failed row; skipped image creates no card and leaves step line visible.
        let turn3 = rich.beginTurn()
        rich.stepped([step("fail1", tool: "image_generate", state: .failed)])
        #expect(rich.items.contains { if case .failedImage(_, let sid, _) = $0 { return sid == "fail1" }; return false })
        #expect(rich.hiddenStepIds.contains("fail1"))

        let turn4 = rich.beginTurn()
        #expect(!rich.items.contains { if case .failedImage = $0 { return true }; return false })
        rich.stepped([step("skip1", tool: "image_generate", state: .skipped)])
        #expect(!rich.hiddenStepIds.contains("skip1"))

        // Retry after failure replaces failed row with picture card in turn4.
        rich.pictureAdded(entryId: UUID(), file: "retry.png", caption: "Redrawn puppy", stepId: "r1", turn: turn4)
        #expect(rich.items.last?.stepId == "r1")
    }

    // MARK: Result rows, viewers & back handling

    @Test func resultRowsViewerAndAskCardInteraction() {
        let clock = TestClock()
        let rich = makeState(clock)
        let turn = rich.beginTurn()

        let chart = Card.Chart(head: .init(title: "Electricity"), kind: .bar, x: ["Jan", "Feb", "Mar"], series: [.init(name: "kWh", y: [210, 260, 340])], unit: "kWh")
        rich.chartReady(chart, key: "chart Electricity", stepId: "ch1", turn: turn)
        #expect(rich.hiddenStepIds.contains("ch1"))

        let docId = UUID()
        rich.documentReady(docId: docId, name: "Trip plan", line: "Version 1", stepId: "doc1", turn: turn)
        #expect(rich.hiddenStepIds.contains("doc1"))

        // Bill without original PDF gets no result row.
        var noPdfBill = Bill()
        noPdfBill.payee = .init("Kornmark Power", .printed)
        rich.billReady(noPdfBill, stepId: "b0", turn: turn)
        #expect(!rich.items.contains { $0.stepId == "b0" })

        var pdfBill = noPdfBill
        pdfBill.original = "bill.pdf"
        rich.billReady(pdfBill, stepId: "b1", turn: turn)
        #expect(rich.hiddenStepIds.contains("b1"))

        // Letter without file gets no result row.
        let emptyLetter = LetterNote(letter: Letter(sender: "City Hall"))
        rich.letterReady(emptyLetter, stepId: "l0", turn: turn) { _ in false }
        #expect(!rich.items.contains { $0.stepId == "l0" })

        let healthFolder = UUID(), generalFolder = UUID()
        let fileLetter = LetterNote(letter: Letter(sender: "City Hall"), files: ["letter.pdf"], home: generalFolder, kept: true)
        rich.letterReady(fileLetter, stepId: "l1", turn: turn) { $0 == healthFolder }
        #expect(rich.hiddenStepIds.contains("l1"))
        if case .result(let r) = rich.items.first(where: { $0.stepId == "l1" }), case .letter(_, let health, _) = r.target {
            #expect(!health)
        } else {
            Issue.record("expected non-health filed letter result row")
        }

        let healthLetter = LetterNote(letter: Letter(sender: "Clinic"), files: ["health.pdf"], home: healthFolder, kept: true)
        rich.letterReady(healthLetter, stepId: "l2", turn: turn) { $0 == healthFolder }
        if case .result(let r) = rich.items.first(where: { $0.stepId == "l2" }), case .letter(_, let health, _) = r.target {
            #expect(health)
        } else {
            Issue.record("expected health filed letter result row")
        }

        let unkeptHealthLetter = LetterNote(letter: Letter(sender: "Clinic"), files: ["draft.pdf"], home: healthFolder, kept: false)
        rich.letterReady(unkeptHealthLetter, stepId: "l3", turn: turn) { $0 == healthFolder }
        if case .result(let r) = rich.items.first(where: { $0.stepId == "l3" }), case .letter(_, let health, _) = r.target {
            #expect(!health)
        } else {
            Issue.record("expected unkept health-folder letter to stay unlocked")
        }

        // Opening chart viewer, back handling, and closing on ask card arrival.
        if let chartItem = rich.items.first(where: { $0.stepId == "ch1" }) {
            rich.open(chartItem)
            if case .chart = rich.viewer {} else { Issue.record("expected chart viewer") }
        }
        #expect(LiveBack.decide(.init(viewerOpen: true)) == .closeViewer)
        #expect(LiveBack.decide(.init(lookSheetOpen: true, viewerOpen: true)) == .closeLookSheet)
        rich.onAskArrived()
        #expect(rich.viewer == nil)

        // Opening document viewer flags sheet mode.
        if let docItem = rich.items.first(where: { $0.stepId == "doc1" }) {
            rich.open(docItem)
            #expect(rich.viewer?.isDocumentSheet == true)
        }
    }

    @Test func realtimeCancelCallsHaltsWithoutEndingSession() {
        var talk = RealtimeTalk(.init(instructions: "Hi", tools: [Realtime.askTool], history: []))
        _ = talk.take(.server(JSON.obj(("type", .string("session.created")), ("session", .obj(("id", .string("s1")))))))
        _ = talk.take(.server(JSON.obj(("type", .string("session.updated")), ("session", .obj(("id", .string("s1")))))))
        _ = talk.take(.server(JSON.obj(("type", .string("response.created")), ("response", .obj(("id", .string("r1")))))))
        _ = talk.take(.server(JSON.obj(
            ("type", .string("response.done")),
            ("response", .obj(
                ("id", .string("r1")),
                ("status", .string("completed")),
                ("output", .array([.obj(
                    ("type", .string("function_call")),
                    ("call_id", .string("call_1")),
                    ("name", .string("ask")),
                    ("arguments", .string(#"{"question":"Draw a puppy"}"#))
                )]))
            ))
        )))
        #expect(talk.asking)

        let effects = talk.take(.cancelCalls)
        #expect(effects.contains(.halt))
        #expect(!talk.asking)
        #expect(talk.ready)
    }

    @Test func approvalWaitPausesWorkingRowAndShiftsElapsedTime() {
        let clock = TestClock()
        var heard: [String] = []
        let rich = makeState(clock) { heard.append($0) }
        rich.beginTurn()
        rich.stepped([step("d1", tool: "image_generate")], drawing: "Drawing")
        rich.setApprovalWaiting(true)

        clock.now += 15_000
        rich.reconcile(now: clock.now)
        #expect(!rich.work.isVisible)
        #expect(heard.isEmpty)

        rich.setApprovalWaiting(false)
        #expect(!rich.work.isVisible)
        #expect(heard.isEmpty)

        clock.now += 1_000
        rich.reconcile(now: clock.now)
        if case .running(_, _, let copy, _) = rich.work {
            #expect(copy.mainLine == "Drawing an image…")
            #expect(copy.detailLine == nil)
        } else {
            Issue.record("expected running row 1 s after approval resumes")
        }
        #expect(heard == ["Drawing an image. Stop, button."])
    }

    @Test func liveRichOrderKeepsNewerCardOpenBelowOlderRichItem() {
        #expect(LiveRichOrder.cardsAreNewer(lastCardTurn: 2, lastRichTurn: 1, workVisible: false))
        #expect(!LiveRichOrder.cardsAreNewer(lastCardTurn: 1, lastRichTurn: 2, workVisible: false))
        #expect(!LiveRichOrder.cardsAreNewer(lastCardTurn: 2, lastRichTurn: 2, workVisible: false))
        #expect(!LiveRichOrder.cardsAreNewer(lastCardTurn: 3, lastRichTurn: 1, workVisible: true))
    }

    @Test func temporaryChatKeepsPictureFilesReadable() throws {
        let store = try Store.temporary()
        let file = try store.keep(Data([1, 2, 3, 4]), as: "png")
        let clock = TestClock()
        let rich = makeState(clock)
        let turn = rich.beginTurn()
        rich.pictureAdded(entryId: UUID(), file: file, caption: "Temporary puppy", stepId: "t1", turn: turn)
        rich.refreshFiles(exists: { FileManager.default.fileExists(atPath: store.media.appending(path: $0).path) }, removed: [])
        if case .picture(let pic) = rich.items.first {
            #expect(!pic.isDeleted)
            #expect(pic.readyTakes.count == 1)
        } else {
            Issue.record("expected temp picture card")
        }
    }
}
