import XCTest

/// Tidy up this folder: each row's change or Keep, reasons, Make changes with one Undo; hidden when no decision model is listed.
final class FolderTidyUITests: ScreenTest {
    /// The year of the made trip to Lyon: the next one in which 12 March is ahead of the day of the run.
    private var spring: Int { let c = Calendar.current.dateComponents([.year, .month, .day], from: .now); return (c.month!, c.day!) < (3, 12) ? c.year! : c.year! + 1 }
    private var shots = false
    private let decisionModels = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["max_tokens","tools"],"architecture":{"input_modalities":["text","image"]},"roundhouse":{"kind":"alias"}},{"id":"small-9b","owned_by":"roundhouse","modality":"text","context_length":32768,"supported_parameters":["tools"],"roundhouse":{"kind":"model"}},{"id":"decision-1","owned_by":"roundhouse-alias","modality":"decision","context_length":8192,"roundhouse":{"kind":"alias","caps":{"decision":true}}}]}"#

    private var slice = "slice5"
    private func shot(_ name: String) {
        guard shots else { return }
        RunLoop.current.run(until: .now + 0.4)
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "tidy-shots/\(slice)", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let image = XCUIScreen.main.screenshot()
        try? image.pngRepresentation.write(to: folder.appending(path: "ios-\(name).png"))
        let a = XCTAttachment(screenshot: image); a.name = "ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }

    private func both(_ name: (String) -> String) {
        guard shots else { return }
        lightAndDark { shot(name($0)) }
    }

    /// The day by which the garage services the car: ahead of the day of the run, or the line says "was due".
    private let due = Calendar.current.date(byAdding: .day, value: 3, to: .now)!
    private func written(_ day: Date, _ format: String) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = format
        return f.string(from: day)
    }
    /// The year is said when it is not that of today.
    private func dueWords(_ format: String) -> String { written(due, written(due, "yyyy") == written(.now, "yyyy") ? format : "\(format) yyyy") }

    private func launch(largest: Bool = false, shots: Bool = false, decision: Bool = true, seed: String? = "tidy", offline: Bool = false) {
        self.shots = shots
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(largest ? "largest" : "normal")
        if decision { server.models(decisionModels) }
        if offline { server.on("/v1/systemone") { _ in .json(500, "{}") } }
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_UNDO_SECONDS"] = "15"
        if let seed { app.launchEnvironment["CABOOSE_SEED_TIDY"] = seed } else { app.launchEnvironment.removeValue(forKey: "CABOOSE_SEED_TIDY") }
        app.launchEnvironment["CABOOSE_SEED_DUE"] = written(due, "yyyy-MM-dd")
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launch()
        if app.buttons["Allow"].waitForExistence(timeout: 3) { app.buttons["Allow"].tap() }
        if question("Allow").waitForExistence(timeout: 3) { allow("Allow") }
        if seed == "tidy" { seen("Trip to Lyon") }
    }

    private func openTidyMenu(tag: String? = nil) {
        tap("More for this folder")
        seen("Tidy up this folder")
        if let tag {
            both { "tidy-\($0)-\(tag)-0-entry" }
            if tag.hasSuffix("largest") {
                let scroll = app.scrollViews.firstMatch
                for _ in 0..<4 { scroll.swipeUp(velocity: .slow) }
                seen("Delete folder")
                both { "tidy-\($0)-\(tag)-0-entry-end" }
                for _ in 0..<4 { scroll.swipeDown(velocity: .slow) }
            }
        }
        tap("Tidy up this folder")
        seen("2 suggestions. Nothing changes until you say so.")
        seen("Its booking number CA-8841 is the one in Car service")
        seen("Dated 2 November 2026; the trip is 12 to 16 March \(spring)")
    }

    private func openTidy(_ tag: String) {
        openTidyMenu(tag: tag)
        both { "tidy-\($0)-\(tag)-1-list" }
        if tag.hasSuffix("largest") {
            app.swipeUp(velocity: .slow)
            seen("Take out")
            both { "tidy-\($0)-\(tag)-1-list-end" }
            app.swipeDown(velocity: .slow)
        }
    }

    /// The Keep or the change of the row whose key starts with `kind`, such as "takeout:".
    private func choice(_ keep: Bool, _ kind: String) -> XCUIElement {
        let el = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "tidy-\(keep ? "keep" : "change")-\(kind)")).firstMatch
        for _ in 0..<6 where !(el.exists && el.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssert(el.waitForExistence(timeout: patience), "the \(keep ? "Keep" : "change") of \(kind) is on the screen")
        return el
    }

    func testTidyOneFolderAndUndo() {
        launch()
        openTidyMenu()
        let notNow = app.buttons["Not now"].firstMatch
        let make = app.buttons["Make 2 changes"].firstMatch
        XCTAssert(notNow.waitForExistence(timeout: patience), "Not now is on the screen")
        XCTAssert(make.waitForExistence(timeout: patience), "Make 2 changes is on the screen")
        XCTAssertGreaterThanOrEqual(make.frame.minX, notNow.frame.maxX, "Make 2 changes sits right of Not now")
        tap("Make 2 changes")
        seen("2 changes made.")
        tap("Undo")
        seen("2 suggestions. Nothing changes until you say so.")
    }

    func testTidyOneFolderAndUndoAX5() {
        launch(largest: true)
        openTidy("largest")
        tap("Make 2 changes")
        seen("2 changes made.")
    }

    /// A look at the mail of a row is a way out of the list: back leads to it, with the answers that were given.
    func testALookAtAMailKeepsTheAnswers() {
        launch()
        openTidyMenu()
        choice(true, "takeout:").tap()
        seen("Make 1 change, keep 1")
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Dated 2 November 2026'")).firstMatch.tap()
        let make = button("Make 1 change")
        XCTAssert(make.waitForNonExistence(timeout: patience), "the mail is not on the screen")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        seen("Make 1 change, keep 1")
    }

    /// A look from the Tidy card in a question is a way out of the list: back leads to it, with the answers that were given.
    func testALookAtARowFromTheCardInAQuestionKeepsTheAnswers() {
        launch(seed: "tidy-question")
        seen("Tidy up: 2 changes to look at")
        tap("Look at the changes")
        seen("2 suggestions. Nothing changes until you say so.")
        choice(true, "takeout:").tap()
        seen("Make 1 change, keep 1")
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Dated 2 November 2026'")).firstMatch.tap()
        let make = button("Make 1 change")
        XCTAssert(make.waitForNonExistence(timeout: patience), "the mail is not on the screen")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        seen("Make 1 change, keep 1")
    }

    /// The app sent away while a mail lies over the list: the mail is still there, and every way back is too.
    func testAwayAndBackInTheListOverAQuestion() {
        launch(seed: "tidy-question")
        tap("Look at the changes")
        choice(true, "takeout:").tap()
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Dated 2 November 2026'")).firstMatch.tap()
        let make = button("Make 1 change")
        XCTAssert(make.waitForNonExistence(timeout: patience), "the mail is not on the screen")
        XCUIDevice.shared.press(.home)
        XCTAssert(app.wait(for: .runningBackground, timeout: patience) || app.state == .runningBackgroundSuspended)
        app.activate()
        XCTAssert(app.wait(for: .runningForeground, timeout: patience))
        XCTAssertFalse(make.exists, "the mail is still on the screen")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        seen("Make 1 change, keep 1")
        tap("Back")
        seen("Tidy up: 2 changes to look at")
        tap("Look at the changes")
        seen("2 suggestions. Nothing changes until you say so.")
    }

    func testHiddenWithoutADecisionModel() {
        launch(decision: false)
        tap("More for this folder")
        XCTAssertFalse(app.buttons["Tidy up this folder"].waitForExistence(timeout: 3))
        seen("Move some to another folder")
        tap("Close")
        let more = app.buttons["More for the conversation Service due for CA-8841"].firstMatch
        for _ in 0..<10 where !(more.exists && more.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(more.waitForExistence(timeout: patience))
        more.tap()
        seen("Move to another folder")
        tap("Move to another folder")
        seen("Move to")
        seen("Car service")
    }

    private func tidyShots(_ tag: String) {
        launch(largest: tag == "largest", shots: true)
        openTidy(tag)
        choice(true, "takeout:").tap()
        seen("Make 1 change, keep 1")
        XCTAssert(choice(true, "takeout:").isSelected, "Keep in this folder is chosen")
        // Both answers of the row stand above the foot in the shot, at the largest text too.
        let change = choice(false, "takeout:"), foot = button("Make 1 change")
        for _ in 0..<4 where change.frame.maxY > foot.frame.minY - 8 { app.swipeUp(velocity: .slow) }
        XCTAssertLessThanOrEqual(change.frame.maxY, foot.frame.minY, "Take out stands above the foot")
        both { "tidy-\($0)-\(tag)-1-list-keep" }
        choice(false, "takeout:").tap()
        seen("Make 2 changes")
        tap("Make 2 changes")
        seen("2 changes made.")
        both { "tidy-\($0)-\(tag)-2-done" }
        tap("Undo")
        seen("2 suggestions. Nothing changes until you say so.")
        both { "tidy-\($0)-\(tag)-4-undone" }
    }

    func testTidyShotsNormal() { tidyShots("normal") }
    func testTidyShotsLargest() { tidyShots("largest") }

    private func zeroShots(_ tag: String) {
        launch(largest: tag == "largest", shots: true)
        openTidyMenu()
        choice(true, "move:").tap()
        tap("Make 1 change, keep 1")
        seen("1 change made.")
        seen("1 taken out, 1 kept.")
        tap("Done")
        tap("More for this folder")
        tap("Tidy up this folder")
        seen("This folder looks right. Nothing to change.")
        both { "tidy-\($0)-\(tag)-3-zero" }
    }

    func testZeroShotsNormal() { zeroShots("normal") }
    func testZeroShotsLargest() { zeroShots("largest") }

    /// Keep on every row: the main button still acts, records each keep and closes, and the next Tidy up asks nothing.
    func testKeepEverythingRecordsAndCloses() {
        launch()
        openTidyMenu()
        choice(true, "move:").tap()
        choice(true, "takeout:").tap()
        tap("Keep as it is")
        tap("More for this folder")
        tap("Tidy up this folder")
        seen("This folder looks right. Nothing to change.")
    }

    private func offlineShots(_ tag: String) {
        launch(largest: tag == "largest", shots: true, offline: true)
        tap("More for this folder")
        tap("Tidy up this folder")
        seen("Your server cannot be reached. Moving by hand works.")
        both { "tidy-\($0)-\(tag)-3-offline" }
    }

    func testOfflineShotsNormal() { offlineShots("normal") }
    func testOfflineShotsLargest() { offlineShots("largest") }

    private func backToShelf() {
        if app.buttons["Chats"].waitForExistence(timeout: 5) { app.buttons["Chats"].tap() }
    }

    private func openTidyAll() {
        seen("Tidy up all folders")
        tap("Tidy up all folders")
        seen("2 suggestions. Nothing changes until you say so.")
        seen("Move")
        seen("Take out")
        seen("Its booking number CA-8841 is the one in Car service")
        seen("Dated 2 November 2026; the trip is 12 to 16 March \(spring)")
    }

    func testTidyAllFromTheFoldersPage() {
        launch()
        backToShelf()
        tap("All folders")
        seen("Tidy up all folders")
        seen("Looks again at every open folder")
        tap("Tidy up all folders")
        seen("2 suggestions. Nothing changes until you say so.")
        seen("Move")
        seen("Take out")
        seen("Its booking number CA-8841 is the one in Car service")
        seen("Dated 2 November 2026; the trip is 12 to 16 March \(spring)")
        tap("Not now")
        seen("2 changes to look at")
        tap("Tidy up all folders")
        seen("2 suggestions. Nothing changes until you say so.")
        tap("Make 2 changes")
        seen("2 changes made.")
    }

    func testHiddenOnTheFoldersPageWithoutADecisionModel() {
        launch(decision: false)
        backToShelf()
        XCTAssertFalse(app.buttons["Tidy up all folders"].waitForExistence(timeout: 3))
        seen("Trip to Lyon")
    }

    private func scrollToBottom() {
        for _ in 0..<8 { app.swipeUp(velocity: .slow) }
    }

    private func scrollUntilAboveBar(_ element: XCUIElement, up: Bool, tries: Int = 12) {
        let limit = app.frame.height - 170
        for _ in 0..<tries {
            if element.exists && element.isHittable && element.frame.minY > 80 && element.frame.maxY < limit { return }
            if up { app.swipeUp(velocity: .slow) } else { app.swipeDown(velocity: .slow) }
        }
    }

    private func tidyAllShots(_ tag: String) {
        slice = "slice6"
        let largest = tag == "largest"
        launch(largest: largest, shots: true)
        backToShelf()
        if largest {
            scrollToBottom()
            let all = button("All folders")
            XCTAssert(all.exists && all.frame.maxY < app.frame.height - 160, "the last shelf row is cut by the bar")
            scrollUntilAboveBar(button("Tidy up all folders"), up: false)
        }
        seen("Tidy up all folders")
        if largest {
            scrollUntilAboveBar(app.staticTexts["Car service"].firstMatch, up: true)
            seen("Their turn,")
            seen("by \(dueWords("EEE d MMM"))")
        } else { seen("Their turn, by \(dueWords("EEEE d MMMM"))") }
        both { "all-\($0)-\(tag)-1-shelf" }
        if largest {
            scrollUntilAboveBar(button("Tidy up all folders"), up: false)
        }
        tap("Tidy up all folders")
        seen("2 suggestions. Nothing changes until you say so.")
        both { "all-\($0)-\(tag)-2-list" }
        if largest {
            app.swipeUp(velocity: .slow)
            seen("Take out")
            both { "all-\($0)-\(tag)-2-list-end" }
        }
        tap("Not now")
        seen("2 changes to look at")
        if largest {
            scrollUntilAboveBar(app.staticTexts["Tidy up all folders"].firstMatch, up: false)
        }
        both { "all-\($0)-\(tag)-3-shelf-ready" }
        tap("Tidy up all folders")
        seen("2 suggestions. Nothing changes until you say so.")
        tap("Make 2 changes")
        seen("2 changes made.")
        tap("Done")
        seen("Tidy up all folders")
        seen("2 changes made.")
        if largest {
            scrollUntilAboveBar(app.staticTexts["Last mail 5 Dec"].firstMatch, up: true)
        }
        both { "all-\($0)-\(tag)-4-shelf-done" }
    }

    func testTidyAllShotsNormal() { tidyAllShots("normal") }
    func testTidyAllShotsLargest() { tidyAllShots("largest") }

    private func emptyShelfShots(_ tag: String) {
        slice = "slice6"
        launch(largest: tag == "largest", shots: true, decision: false, seed: "empty")
        let note = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "A folder keeps one matter")).firstMatch
        let new = app.buttons["New folder"].firstMatch
        for _ in 0..<10 { app.swipeUp(velocity: .slow) }
        XCTAssert(new.exists && new.isHittable && new.frame.maxY < app.frame.height - 170, "the New folder row is cut by the bar")
        seen("A folder keeps one matter")
        both { "all-\($0)-\(tag)-5-empty-shelf" }
    }

    func testEmptyShelfShotsNormal() { emptyShelfShots("normal") }
    func testEmptyShelfShotsLargest() { emptyShelfShots("largest") }

    private func receiptsShots(_ tag: String) {
        slice = "slice4"
        let largest = tag == "largest"
        launch(largest: largest, shots: true, seed: "receipts")
        let card = app.staticTexts["Receipt found from your trip days"].firstMatch
        let notThis = app.buttons["Not this"].firstMatch
        for _ in 0..<12 where !(notThis.exists && notThis.isHittable && notThis.frame.maxY < app.frame.height - 60) { app.swipeUp(velocity: .slow) }
        seen("Receipt found from your trip days")
        seen("Taxis Lyon, 18.40 EUR")
        seen("Not this")
        if !largest {
            XCTAssert(notThis.waitForExistence(timeout: patience), "Not this is on the receipt card")
            let add = app.buttons.matching(identifier: "Add").allElementsBoundByIndex.filter { abs($0.frame.midY - notThis.frame.midY) < 20 }
            XCTAssertEqual(add.count, 1, "expected one Add beside Not this")
            XCTAssertGreaterThanOrEqual(add[0].frame.minX, notThis.frame.maxX, "Add sits right of Not this")
        }
        both { "receipts-\($0)-\(tag)-1-offered" }
        tap("Not this")
        XCTAssert(card.waitForNonExistence(timeout: patience))
        both { "receipts-\($0)-\(tag)-2-none" }
    }

    func testReceiptsShotsNormal() { receiptsShots("normal") }
    func testReceiptsShotsLargest() { receiptsShots("largest") }

    private func chatShots(_ tag: String) {
        slice = "slice6"
        launch(largest: tag == "largest", shots: true, seed: "chat")
        let tidyText = app.staticTexts["Tidy up: 2 changes to look at"].firstMatch
        for _ in 0..<8 where !(tidyText.exists && tidyText.isHittable) { app.swipeDown(velocity: .slow) }
        seen("Tidy up: 2 changes to look at")
        both { "chat-\($0)-\(tag)-1-tidy-card" }
        let movedText = app.staticTexts["Moved to Car service"].firstMatch
        for _ in 0..<8 where !(movedText.exists && movedText.isHittable) { app.swipeUp(velocity: .slow) }
        seen("Moved to Car service")
        both { "chat-\($0)-\(tag)-2-move-receipt" }
        tap("Undo")
        seen("Moved back")
        both { "chat-\($0)-\(tag)-3-move-undone" }
    }

    func testChatShotsNormal() { chatShots("normal") }
    func testChatShotsLargest() { chatShots("largest") }
}
