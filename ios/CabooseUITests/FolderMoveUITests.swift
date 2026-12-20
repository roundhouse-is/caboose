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
}
