import XCTest

/// Tidy up this folder: ticks, reasons, Make changes with one Undo; hidden when no decision model is listed.
final class FolderTidyUITests: ScreenTest {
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

    private func launch(theme: String = "light", largest: Bool = false, shots: Bool = false, decision: Bool = true, seed: String? = "tidy", offline: Bool = false) {
        self.shots = shots
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", largest ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        if decision { server.models(decisionModels) }
        if offline { server.on("/v1/systemone") { _ in .json(500, "{}") } }
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_UNDO_SECONDS"] = "15"
        if let seed { app.launchEnvironment["CABOOSE_SEED_TIDY"] = seed } else { app.launchEnvironment.removeValue(forKey: "CABOOSE_SEED_TIDY") }
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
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
            shot("tidy-\(tag)-0-entry")
            if tag.hasSuffix("largest") {
                let scroll = app.scrollViews.firstMatch
                for _ in 0..<4 { scroll.swipeUp(velocity: .slow) }
                seen("Delete folder")
                shot("tidy-\(tag)-0-entry-end")
                for _ in 0..<4 { scroll.swipeDown(velocity: .slow) }
            }
        }
        tap("Tidy up this folder")
        seen("2 suggestions. Nothing changes until you say so.")
        seen("Its booking number CA-8841 is the one in Car service")
        seen("Dated 2 November 2026; the trip is 12 to 16 March 2027")
    }

    private func openTidy(_ tag: String) {
        openTidyMenu(tag: tag)
        shot("tidy-\(tag)-1-list")
        if tag.hasSuffix("largest") {
            app.swipeUp(velocity: .slow)
            seen("TAKE OUT")
            shot("tidy-\(tag)-1-list-end")
            app.swipeDown(velocity: .slow)
        }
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
        openTidy("light-largest")
        tap("Make 2 changes")
        seen("2 changes made.")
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

    func testTidyShots() {
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            launch(theme: theme, largest: largest, shots: true)
            openTidy(tag)
            app.buttons["Ticked"].firstMatch.tap()
            seen("Make 1 change")
            shot("tidy-\(tag)-1-list-partial")
            app.buttons["Not ticked"].firstMatch.tap()
            seen("Make 2 changes")
            tap("Make 2 changes")
            seen("2 changes made.")
            shot("tidy-\(tag)-2-done")
            tap("Undo")
            seen("2 suggestions. Nothing changes until you say so.")
            shot("tidy-\(tag)-4-undone")
        }
    }

    private func zeroShots(theme: String, largest: Bool, tag: String) {
        launch(theme: theme, largest: largest, shots: true)
        openTidyMenu()
        app.buttons["Ticked"].firstMatch.tap()
        seen("Make 1 change")
        tap("Make 1 change")
        seen("1 change made.")
        tap("Done")
        tap("More for this folder")
        tap("Tidy up this folder")
        seen("This folder looks right. Nothing to change.")
        shot("tidy-\(tag)-3-zero")
    }

    func testZeroShots() {
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            zeroShots(theme: theme, largest: largest, tag: tag)
        }
    }

    private func offlineShots(theme: String, largest: Bool, tag: String) {
        launch(theme: theme, largest: largest, shots: true, offline: true)
        tap("More for this folder")
        tap("Tidy up this folder")
        seen("Your server cannot be reached. Moving by hand works.")
        shot("tidy-\(tag)-3-offline")
    }

    func testOfflineShots() {
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            offlineShots(theme: theme, largest: largest, tag: tag)
        }
    }

    private func backToShelf() {
        if app.buttons["Chats"].waitForExistence(timeout: 5) { app.buttons["Chats"].tap() }
    }

    private func openTidyAll() {
        seen("Tidy up all folders")
        tap("Tidy up all folders")
        seen("2 suggestions. Nothing changes until you say so.")
        seen("MOVE")
        seen("TAKE OUT")
        seen("Its booking number CA-8841 is the one in Car service")
        seen("Dated 2 November 2026; the trip is 12 to 16 March 2027")
    }

    func testTidyAllFromTheFoldersPage() {
        launch()
        backToShelf()
        tap("All folders")
        seen("Tidy up all folders")
        seen("Looks again at every open folder")
        tap("Tidy up all folders")
        seen("2 suggestions. Nothing changes until you say so.")
        seen("MOVE")
        seen("TAKE OUT")
        seen("Its booking number CA-8841 is the one in Car service")
        seen("Dated 2 November 2026; the trip is 12 to 16 March 2027")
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

    func testTidyAllShots() {
        slice = "slice6"
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            launch(theme: theme, largest: largest, shots: true)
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
                seen("by Mon 21 Dec")
            } else { seen("Their turn, by Monday 21 December") }
            shot("all-\(tag)-1-shelf")
            if largest {
                scrollUntilAboveBar(button("Tidy up all folders"), up: false)
            }
            tap("Tidy up all folders")
            seen("2 suggestions. Nothing changes until you say so.")
            shot("all-\(tag)-2-list")
            if largest {
                app.swipeUp(velocity: .slow)
                seen("TAKE OUT")
                shot("all-\(tag)-2-list-end")
            }
            tap("Not now")
            seen("2 changes to look at")
            if largest {
                scrollUntilAboveBar(app.staticTexts["Tidy up all folders"].firstMatch, up: false)
            }
            shot("all-\(tag)-3-shelf-ready")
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
            shot("all-\(tag)-4-shelf-done")
        }
    }

    func testEmptyShelfShots() {
        slice = "slice6"
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            launch(theme: theme, largest: largest, shots: true, decision: false, seed: "empty")
            let note = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "A folder keeps one matter")).firstMatch
            let new = app.buttons["New folder"].firstMatch
            for _ in 0..<10 { app.swipeUp(velocity: .slow) }
            XCTAssert(new.exists && new.isHittable && new.frame.maxY < app.frame.height - 170, "the New folder row is cut by the bar")
            seen("A folder keeps one matter")
            shot("all-\(tag)-5-empty-shelf")
        }
    }

    func testReceiptsShots() {
        slice = "slice4"
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            launch(theme: theme, largest: largest, shots: true, seed: "receipts")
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
            shot("receipts-\(tag)-1-offered")
            tap("Not this")
            XCTAssert(card.waitForNonExistence(timeout: patience))
            shot("receipts-\(tag)-2-none")
        }
    }

    func testChatShots() {
        slice = "slice6"
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            launch(theme: theme, largest: largest, shots: true, seed: "chat")
            let tidyText = app.staticTexts["Tidy up: 2 changes to look at"].firstMatch
            for _ in 0..<8 where !(tidyText.exists && tidyText.isHittable) { app.swipeDown(velocity: .slow) }
            seen("Tidy up: 2 changes to look at")
            shot("chat-\(tag)-1-tidy-card")
            let movedText = app.staticTexts["Moved to Car service"].firstMatch
            for _ in 0..<8 where !(movedText.exists && movedText.isHittable) { app.swipeUp(velocity: .slow) }
            seen("Moved to Car service")
            shot("chat-\(tag)-2-move-receipt")
            tap("Undo")
            seen("Moved back")
            shot("chat-\(tag)-3-move-undone")
        }
    }
}
