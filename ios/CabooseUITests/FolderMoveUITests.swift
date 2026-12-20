import XCTest

/// Moving a mail to another folder from its row menu, with the folder sheet and Undo, in both looks and sizes.
final class FolderMoveUITests: ScreenTest {
    private var shots = false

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
        for _ in 0..<14 {
            if more.exists, more.isHittable { break }
            app.swipeUp(velocity: .slow)
        }
        return more
    }


    private func openSheet(_ tag: String) {
        let more = moreButton()
        XCTAssert(more.exists && more.isHittable, "the row menu is not on the screen")
        more.tap()
        seen("Move to another folder")
        shot("\(tag)-1-menu")
        tap("Move to another folder")
        seen("Move to")
        seen("Car service")
        shot("\(tag)-2-sheet")
        if tag.hasSuffix("largest") {
            swipeSheetUp()
            seen("Closed folders")
            shot("\(tag)-2-sheet-end")
        }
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
        tap("Move some to another folder")
        seen("0 picked")
        seen("Tap rows to pick.")
        shot("pick-\(tag)-0-pick")
        pickRow("Order 30-118, washer")
        seen("1 picked")
        pickRow("Delivery slot for 30-118")
        seen("2 picked")
        shot("pick-\(tag)-0-two")
        pickRow("Order 30-207, dryer")
        seen("3 picked")
        shot("pick-\(tag)-1-picked")
        tap("Move")
        seen("Move to")
        tap("A new folder")
        seen("Name")
        shot("pick-\(tag)-2-name")
        if tag.hasSuffix("largest") {
            swipeSheetUp()
            seen("Back to folders")
            shot("pick-\(tag)-2-name-end")
        }
        tap("Create folder")
        seen("Moved to Order 30-207, dryer")
        shot("pick-\(tag)-3-moved")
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
}
