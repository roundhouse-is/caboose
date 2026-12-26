import XCTest

/// A trip whose mails do not agree: the train says both times, the page asks about the return of the car, and one place twice is one. All data is invented.
final class TripTellsShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        screenAtRest()
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = "iphone-tells-\(name)"
        a.lifetime = .keepAlways
        add(a)
    }
    private func has(_ s: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", s)).firstMatch }

    private func swipeUntil(_ test: () -> Bool) {
        for _ in 0..<30 where !test() {
            let a = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72)), b = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.42))
            a.press(forDuration: 0.1, thenDragTo: b)
        }
        XCTAssertTrue(test(), "it did not come into view")
    }

    private func open(_ theme: String, _ size: String) {
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "triptells"
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2027-02-08"
        app.launchArguments += textSize(size)
        app.launch()
        XCTAssertTrue(has("Compare the time").waitForExistence(timeout: patience), "the page says what to compare")
    }
    private func shots(_ tag: String) {
        shot("\(tag)-top")
        let use = app.buttons["Use 08:20"].firstMatch, other = app.buttons["Another car"].firstMatch
        swipeUntil({ use.exists && use.isHittable })
        shot("\(tag)-compare")
        swipeUntil({ other.exists && other.isHittable })
        shot("\(tag)-asks")
    }

    func testBothValuesAndTheQuestionLightNormal() {
        open("light", "normal")
        XCTAssertTrue(has("Caboose read: 08:05").exists)
        XCTAssertTrue(has("Mail from Nordbahn, 4 Feb: 08:20").exists)
        shots("light-normal")
        XCTAssertTrue(has("Kornmark, Olsund").exists)
        XCTAssertFalse(has("Kornmark, Kornmark").exists)
        app.buttons["It is the return"].firstMatch.tap()
        XCTAssertTrue(app.buttons["Undo"].firstMatch.waitForExistence(timeout: patience))
        XCTAssertFalse(app.buttons["It is the return"].firstMatch.exists, "the question is answered")
        shot("light-normal-after-return")
        app.buttons["Undo"].firstMatch.tap()
        XCTAssertTrue(app.buttons["It is the return"].firstMatch.waitForExistence(timeout: patience), "Undo asks again")
    }
    func testBothValuesAndTheQuestionDarkLargest() { open("dark", "largest"); shots("dark-largest") }
    func testBothValuesAndTheQuestionLightLargest() { open("light", "largest"); shots("light-largest") }
    func testBothValuesAndTheQuestionDarkNormal() { open("dark", "normal"); shots("dark-normal") }
}
