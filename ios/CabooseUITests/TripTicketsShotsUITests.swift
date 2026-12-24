import XCTest

/// The Ammerfeld to Tindvik trip with both invented tickets: Next, the two ticket cards and Not booked yet.
final class TripTicketsShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-tickets-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }

    private func swipeUntil(_ test: () -> Bool, up: Bool = true) {
        for _ in 0..<24 where !test() {
            let a = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.72 : 0.30))
            let b = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.32 : 0.70))
            a.press(forDuration: 0.1, thenDragTo: b)
        }
    }

    private func both(_ name: String) {
        lightAndDark { look in
            ground(isDark: look == "dark")
            shot("\(look)-\(name)")
        }
    }

    private func run(_ size: String) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "triptickets"
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2027-02-09"
        app.launchArguments += textSize(size)
        app.launch()
        let train = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Train ICE 9903")).firstMatch
        XCTAssertTrue(train.waitForExistence(timeout: patience), "Next names today's train")
        let next = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "After that")).firstMatch
        XCTAssertTrue(next.exists, "Next names what comes after")
        // Its own text, right under that line. The days further down have the same words.
        let under = next.frame.maxY, compare = app.staticTexts.matching(NSPredicate(format: "label == %@", "Compare: it does not agree with its paper.")).allElementsBoundByIndex
        XCTAssertTrue(compare.contains { $0.frame.minY >= under - 1 && $0.frame.minY < under + 20 }, "a doubtful second line in Next shows its Compare text")
        both("\(size)-top")
        swipeUntil({ next.exists && next.isHittable })
        XCTAssertTrue(next.exists && next.isHittable, "Next is reachable")
        both("\(size)-next")
        let back = app.staticTexts.matching(NSPredicate(format: "label CONTAINS[c] %@", "Way back, Sun 14 Feb")).firstMatch
        swipeUntil({ back.exists && back.isHittable }, up: false)
        XCTAssertTrue(back.exists && back.isHittable, "both ticket cards are reachable")
        both("\(size)-cards")
        let notBooked = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Your ticket names 11:03 on")).firstMatch
        let addIt = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Add it")).firstMatch
        swipeUntil({ notBooked.exists && notBooked.isHittable })
        XCTAssertTrue(notBooked.exists, "Not booked yet is reachable")
        both("\(size)-not-booked")
        swipeUntil({ addIt.exists && addIt.isHittable })
        XCTAssertTrue(addIt.exists && addIt.isHittable, "Add it is reachable")
        addIt.tap()
        let form = app.staticTexts.matching(NSPredicate(format: "label == %@", "Add the booking")).firstMatch
        XCTAssertTrue(form.waitForExistence(timeout: patience), "tapping Add it opens the booking form")
        let title = app.textFields["Title"]
        XCTAssertTrue(title.waitForExistence(timeout: patience), "the booking form has its title")
        XCTAssertEqual(title.value as? String, "Train", "the kind fills the title")
        let pickers = app.datePickers
        XCTAssertTrue(pickers.element(boundBy: 0).waitForExistence(timeout: patience), "the booking form has its day")
        XCTAssertTrue(pickers.element(boundBy: 1).exists, "the booking form has its time")
        let dayValue = (pickers.element(boundBy: 0).buttons.firstMatch.value as? String) ?? ""
        let timeValue = (pickers.element(boundBy: 1).buttons.firstMatch.value as? String) ?? ""
        XCTAssertTrue(dayValue.contains("14") && dayValue.contains("2027"), "the day is filled in: \(dayValue)")
        XCTAssertTrue(timeValue.contains("11:03"), "the time is filled in: \(timeValue)")
        XCTAssertEqual(app.switches["Add time"].value as? String, "1", "the time switch is on")
        both("\(size)-add")
        let cancel = app.buttons["Cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: patience), "the booking form can be closed")
        cancel.tap()
        XCTAssertTrue(notBooked.waitForExistence(timeout: patience), "the page returns after Cancel")
        let uncovered = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "This ticket does not cover the 18:09")).firstMatch
        swipeUntil({ uncovered.exists && uncovered.isHittable })
        XCTAssertTrue(uncovered.exists, "the uncovered line is reachable")
        both("\(size)-uncovered")
        let moreDays = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Show the other")).firstMatch
        swipeUntil({ moreDays.exists && moreDays.isHittable })
        if moreDays.exists && moreDays.isHittable { moreDays.tap() }
        let doubtful = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Train RE97 to Kornmark Hbf")).firstMatch
        swipeUntil({ doubtful.exists && doubtful.isHittable })
        XCTAssertTrue(doubtful.exists, "the doubtful train is reachable")
        both("\(size)-doubtful")
    }

    func testNormal() { run("normal") }
    func testLargest() { run("largest") }
}
