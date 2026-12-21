import XCTest

/// Moving a mail to another folder from its row menu, with the folder sheet and Undo, in both looks and sizes.
final class FolderMoveUITests: ScreenTest {
    private var shots = false
    private let decisionModels = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["max_tokens","tools"],"architecture":{"input_modalities":["text","image"]},"roundhouse":{"kind":"alias"}},{"id":"small-9b","owned_by":"roundhouse","modality":"text","context_length":32768,"supported_parameters":["tools"],"roundhouse":{"kind":"model"}},{"id":"decision-1","owned_by":"roundhouse-alias","modality":"decision","context_length":8192,"roundhouse":{"kind":"alias","caps":{"decision":true}}}]}"#

    private func shot(_ name: String) {
        guard shots else { return }
        RunLoop.current.run(until: .now + 0.4)
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let slice = name.hasPrefix("put-") ? "slice3" : name.hasPrefix("pick-") ? "slice2" : "slice1"
        let folder = docs.appending(path: "tidy-shots/\(slice)", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let image = XCUIScreen.main.screenshot()
        try? image.pngRepresentation.write(to: folder.appending(path: "ios-\(name).png"))
        let a = XCTAttachment(screenshot: image); a.name = "ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }

    private func swipeSheetUp() {
        let scroll = app.scrollViews.firstMatch
        XCTAssert(scroll.waitForExistence(timeout: patience), "no sheet to scroll")
        for _ in 0..<4 {
            let a = scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.85))
            let b = scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.25))
            a.press(forDuration: 0.05, thenDragTo: b, withVelocity: .slow, thenHoldForDuration: 0)
        }
    }

    private func launch(theme: String = "light", largest: Bool = false, shots: Bool = false, seed: String = "move") {
        self.shots = shots
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", largest ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        server.models(decisionModels)
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_UNDO_SECONDS"] = "15"
        app.launchEnvironment["CABOOSE_SEED_TIDY"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launch()
        seen(seed == "move" ? "Car papers" : "Washing machine")
        if app.buttons["Allow"].waitForExistence(timeout: 3) { app.buttons["Allow"].tap() }
        if question("Allow").waitForExistence(timeout: 3) { allow("Allow") }
    }

    private func moreButton() -> XCUIElement {
        let more = app.buttons["More for the conversation Service due for CA-8841"].firstMatch
        // A button whose middle is under the bottom edge counts as hittable, and a tap there opens nothing.
        for _ in 0..<14 {
            if more.exists, more.isHittable, more.frame.minY > 120, more.frame.maxY < app.frame.height - 60 { break }
            if more.exists, more.frame.minY <= 120 { app.swipeDown(velocity: .slow) } else { app.swipeUp(velocity: .slow) }
        }
        return more
    }


    private func openSheet(_ tag: String) {
        let more = moreButton()
        XCTAssert(more.exists && more.isHittable, "the row menu is not on the screen")
        more.tap()
        seen("Move to another folder")
        seen("Select")
        shot("\(tag)-1-menu")
        if tag.hasSuffix("largest") {
            swipeSheetUp()
            seen("Select")
            shot("\(tag)-1-menu-end")
        }
        tap("Move to another folder")
        seen("Move to")
        seen("Car service")
        shot("\(tag)-2-sheet")
        let closedRow = button("Closed folders")
        if !closedRow.isHittable { swipeSheetUp() }
        XCTAssert(closedRow.waitForExistence(timeout: patience))
        closedRow.tap()
        seen("Old taxi papers")
        shot("\(tag)-2-sheet-end")
    }

    func testMoveAMailAndUndo() {
        launch()
        openSheet("light-normal")
        tap("Car service")
        seen("Moved to Car service")
        shot("light-normal-3-moved")
        tap("Undo")
        XCTAssert(app.staticTexts["Moved to Car service"].waitForNonExistence(timeout: patience))
        for _ in 0..<10 where !moreButton().exists { app.swipeDown(velocity: .slow) }
        XCTAssert(moreButton().exists, "the mail is not back in the trip")
        shot("light-normal-4-undone")
    }

    func testMoveShots() {
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            launch(theme: theme, largest: largest, shots: true)
            openSheet(tag)
            tap("Car service")
            seen("Moved to Car service")
            XCTAssertFalse(app.buttons["More for the conversation Service due for CA-8841"].exists, "the moved mail is still in the folder")
            XCTAssertFalse(app.staticTexts["No mail yet."].exists, "empty folder without a mailbox should not say No mail yet.")
            shot("\(tag)-3-moved")
            if largest {
                let rem = app.staticTexts["Reminders"].firstMatch
                for _ in 0..<10 where !(rem.exists && rem.isHittable) { app.swipeUp(velocity: .slow) }
                shot("\(tag)-3-moved-end")
            }
            tap("Undo")
            XCTAssert(app.staticTexts["Moved to Car service"].waitForNonExistence(timeout: patience))
            shot("\(tag)-4-undone")
        }
    }

    private func pickRow(_ name: String) {
        let b = button(name)
        let list = app.collectionViews.firstMatch
        for i in 0..<48 {
            if b.exists && b.isHittable {
                let low = max(b.frame.minY + 10, 140)
                let high = min(b.frame.maxY - 10, list.frame.maxY - 30)
                if low <= high {
                    RunLoop.current.run(until: .now + 0.3)
                    let y = (low + high) / 2
                    b.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: (y - b.frame.minY) / max(1, b.frame.height))).tap()
                    return
                }
            }
            if i < 28 { list.swipeUp(velocity: .fast) } else { list.swipeDown(velocity: .fast) }
            RunLoop.current.run(until: .now + 0.15)
        }
        XCTAssert(b.exists && b.isHittable, "\(name) is not on the screen")
    }

    private func pickThree(_ tag: String, shots: Bool = false) {
        launch(theme: tag.contains("dark") ? "dark" : "light", largest: tag.contains("largest"), shots: shots, seed: "pick")
        tap("More for this folder")
        seen("Move some to another folder")
        shot("pick-\(tag)-0-entry")
        if tag.hasSuffix("largest") {
            swipeSheetUp()
            seen("Delete folder")
            shot("pick-\(tag)-0-entry-end")
        }
        let moveSome = button("Move some to another folder")
        for _ in 0..<6 where !moveSome.isHittable { app.scrollViews.firstMatch.swipeUp(velocity: .slow) }
        moveSome.tap()
        seen("0 picked")
        seen("Tap rows to pick.")
        seen("Cancel")
        if !tag.hasSuffix("largest") {
            let cancel = app.buttons["Cancel"].firstMatch
            let move = app.buttons["Move"].firstMatch
            XCTAssertGreaterThanOrEqual(move.frame.minX, cancel.frame.maxX, "Move sits right of Cancel")
        }
        shot("pick-\(tag)-0-pick")
        pickRow("Order 30-118, washer")
        seen("1 picked")
        shot("pick-\(tag)-0-one")
        pickRow("Delivery slot for 30-118")
        seen("2 picked")
        shot("pick-\(tag)-0-two")
        pickRow("Order 30-207, dryer")
        seen("3 picked")
        if !tag.hasSuffix("largest") {
            let notThese = app.buttons["Not these"].firstMatch
            let move = app.buttons["Move"].firstMatch
            XCTAssertGreaterThanOrEqual(move.frame.minX, notThese.frame.maxX, "Move sits right of Not these")
        }
        shot("pick-\(tag)-1-picked")
        tap("Move")
        seen("Move to")
        tap("A new folder")
        seen("New folder")
        seen("Moving 3 mails")
        seen("Folder name")
        let done = app.keyboards.buttons["done"].firstMatch
        if done.waitForExistence(timeout: 2) { done.tap() }
        else if app.keyboards.buttons["Done"].firstMatch.exists { app.keyboards.buttons["Done"].firstMatch.tap() }
        shot("pick-\(tag)-2-name")
        if tag.hasSuffix("largest") {
            swipeSheetUp()
            seen("Pick another folder")
            shot("pick-\(tag)-2-name-end")
        }
        let create = app.buttons["Create folder"].firstMatch
        if !create.isHittable { swipeSheetUp() }
        create.tap()
        seen("Moved 3 mails to Order 30-207, dryer")
        shot("pick-\(tag)-3-moved")
        if shots {
            tap("Undo")
            XCTAssert(app.staticTexts["Moved 3 mails to Order 30-207, dryer"].waitForNonExistence(timeout: patience))
            shot("pick-\(tag)-4-undone")
        }
    }

    func testPickThreeIntoANewFolder() {
        pickThree("light-normal")
        tap("Open")
        XCTAssert(app.navigationBars["Order 30-207, dryer"].waitForExistence(timeout: patience), "the new folder did not open under its name")
    }

    func testPickThreeIntoANewFolderAX5() {
        pickThree("light-largest")
    }

    func testPickShots() {
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            pickThree(tag, shots: true)
        }
    }

    private func putTogether(_ tag: String, shots: Bool = false) {
        launch(theme: tag.contains("dark") ? "dark" : "light", largest: tag.contains("largest"), shots: shots, seed: "join")
        tap("More for this folder")
        seen("Put together with another folder")
        seen("Combine both into one folder")
        shot("put-\(tag)-0-entry")
        if tag.hasSuffix("largest") {
            swipeSheetUp()
            seen("Delete folder")
            shot("put-\(tag)-0-entry-end")
        }
        let putEntry = button("Put together with another folder")
        for _ in 0..<6 where !putEntry.isHittable { app.scrollViews.firstMatch.swipeUp(velocity: .slow) }
        putEntry.tap()
        seen("Put together with")
        seen("Joining Washing machine")
        seen("New washing machine")
        seen("Dryer claim")
        seen("No mail yet")
        shot("put-\(tag)-1-pick")
        if tag.hasSuffix("largest") {
            swipeSheetUp()
            seen("Dryer claim")
            shot("put-\(tag)-1-pick-end")
        }
        let newWash = button("New washing machine")
        for _ in 0..<6 where !newWash.isHittable { app.scrollViews.firstMatch.swipeUp(velocity: .slow) }
        newWash.tap()
        seen("become one folder")
        seen("Name")
        seen("Pick another folder")
        shot("put-\(tag)-2-confirm")
        if tag.hasSuffix("largest") {
            swipeSheetUp()
            seen("Steps, dates")
            shot("put-\(tag)-2-confirm-end")
        }
        let confirm = app.buttons["Put together"].firstMatch
        if !confirm.isHittable { swipeSheetUp() }
        confirm.tap()
        seen("Put together as Washing machine")
        shot("put-\(tag)-3-made")
        if tag.hasSuffix("largest") {
            let rv = app.staticTexts["Repair visit booked"].firstMatch
            for _ in 0..<10 where !(rv.exists && rv.isHittable) { app.swipeUp(velocity: .slow) }
            shot("put-\(tag)-3-made-end")
        }
        if shots {
            tap("Undo")
            XCTAssert(app.staticTexts["Put together as Washing machine"].waitForNonExistence(timeout: patience))
            shot("put-\(tag)-4-undone")
        }
    }

    func testPutTwoTogether() {
        putTogether("light-normal")
        tap("Undo")
        XCTAssert(app.staticTexts["Put together as Washing machine"].waitForNonExistence(timeout: patience))
        tap("More for this folder")
        tap("Put together with another folder")
        seen("New washing machine")
    }

    func testPutShots() {
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            putTogether(tag, shots: true)
        }
    }

    private func putError(_ tag: String, shots: Bool = false) {
        launch(theme: tag.contains("dark") ? "dark" : "light", largest: tag.contains("largest"), shots: shots, seed: "join")
        tap("More for this folder")
        tap("Put together with another folder")
        seen("New washing machine")
        tap("New washing machine")
        seen("Name")
        let field = app.textFields["Name"].exists ? app.textFields["Name"] : app.textViews["Name"]
        XCTAssert(field.waitForExistence(timeout: patience), "no name field")
        if !field.isHittable { swipeSheetUp() }
        focus(field)
        // The cursor goes to the end, so that the old name is taken out before the new one.
        field.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: ((field.value as? String) ?? "").count + 2))
        field.typeText("Dryer claim")
        XCTAssertEqual((field.value as? String) ?? "", "Dryer claim", "the name field still holds \(field.value ?? "")")
        seen("Another folder is called this. Pick a different name.")
        let done = app.keyboards.buttons["Done"].firstMatch
        if done.waitForExistence(timeout: 2) { done.tap() }
        else if app.keyboards.buttons["done"].firstMatch.exists { app.keyboards.buttons["done"].firstMatch.tap() }
        seen("Pick another folder")
        shot("put-\(tag)-2-confirm-error")
        if tag.hasSuffix("largest") {
            swipeSheetUp()
            seen("Steps, dates")
            shot("put-\(tag)-2-confirm-error-end")
        }
    }

    func testPutErrorShots() {
        for (theme, largest, tag) in [("light", false, "light-normal"), ("dark", false, "dark-normal"), ("light", true, "light-largest"), ("dark", true, "dark-largest")] {
            putError(tag, shots: true)
        }
    }
}
