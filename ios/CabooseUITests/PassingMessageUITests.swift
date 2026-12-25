import XCTest

/// A message that passes lies over the page: the box at the foot stays where it is, and the message is above it. The same as
/// `PassingMessageUiTest` of the Android app. All folders are invented, see `Debug.seedTidy`.
final class PassingMessageUITests: ScreenTest {
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "ios-message-\(name)"; a.lifetime = .keepAlways; add(a) }

    private func staysPut(_ size: String) {
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment.merge(["CABOOSE_FRESH": "1", "CABOOSE_SEED_TIDY": "move", "CABOOSE_SEED_THEME": "light", "CABOOSE_UNDO_SECONDS": "60"]) { $1 }
        app.launch()
        let box = app.buttons["folder-message"].firstMatch
        XCTAssert(box.waitForExistence(timeout: patience))
        settled(box); let before = box.frame
        lightAndDark { shot("1-before-\($0)-\(size)") }
        app.navigationBars.buttons["Add"].firstMatch.tap()
        let note = app.buttons["add-note"].firstMatch
        for _ in 0..<8 where !(note.exists && note.frame.maxY < app.frame.maxY - 20) { app.swipeUp() }
        note.tap()
        let field = app.textViews.firstMatch.waitForExistence(timeout: patience) ? app.textViews.firstMatch : app.textFields.firstMatch
        write("The tap was changed", into: field); tap("Save")
        let undo = app.buttons["Undo"].firstMatch
        XCTAssert(undo.waitForExistence(timeout: patience)); settled(undo)
        XCTAssertEqual(box.frame, before, "the box moved for the message")
        XCTAssertLessThanOrEqual(undo.frame.maxY, box.frame.minY + 1, "the message lies on the box")
        XCTAssert(box.isHittable)
        lightAndDark { shot("2-during-\($0)-\(size)") }
        for _ in 0..<8 { app.swipeUp(velocity: .fast) }
        lightAndDark { shot("2-during-end-\($0)-\(size)") }
        undo.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).press(forDuration: 0.05, thenDragTo: undo.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 3)))
        XCTAssert(undo.waitForNonExistence(timeout: patience), "a swipe does not take the message away")
        XCTAssertEqual(box.frame, before)
        lightAndDark { shot("3-after-\($0)-\(size)") }
    }
    func testTheBoxStaysPut() { staysPut("normal") }
    func testTheBoxStaysPutInTheLargestText() { staysPut("largest") }
}
