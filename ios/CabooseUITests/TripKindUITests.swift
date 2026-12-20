import XCTest

/// Step 1 of a new folder offers a trip to the place of the line, as the geocoder knows it. The place is invented, so the test names it.
final class TripKindUITests: ScreenTest {
    func testStepOneOffersATripToThePlaceOfTheLine() {
        app.launchEnvironment["CABOOSE_SEED_PLACES"] = "Selvhaven"
        server.add(.words("Hello."))
        open()
        app.navigationBars.buttons.firstMatch.tap()
        tap("New folder")
        seen("What is it about?")
        let field = app.textFields["What it is about"].exists ? app.textFields["What it is about"] : app.textViews["What it is about"]
        XCTAssertTrue(field.waitForExistence(timeout: patience), "the field is not on the page")
        field.tap()
        field.typeText("Selvhaven Trip December 2026")
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "A trip to Selvhaven")).firstMatch
        for _ in 0..<6 where !(row.exists && row.isHittable) { app.swipeUp() }
        XCTAssertTrue(row.waitForExistence(timeout: patience), "no row A trip to Selvhaven")
        row.tap()
        seen("Where to look?")
    }

    private func openTheFrameSheet() {
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        app.launch()
        let change = app.buttons["Change the trip"].firstMatch
        for _ in 0..<10 where !(change.exists && change.isHittable) { app.swipeUp() }
        tapFirst(change, until: app.staticTexts["Change the trip"].firstMatch)
    }
    /// Opens the calendar under a day button and picks a day of it.
    private func pick(_ button: String, _ day: String) {
        let b = self.button(button)
        for _ in 0..<12 where !(b.exists && b.isHittable) { app.swipeUp() }
        XCTAssertTrue(b.exists, "\(button) is not in the sheet")
        b.tap()
        let cell = app.datePickers.firstMatch.buttons.matching(NSPredicate(format: "label CONTAINS %@", day)).firstMatch
        XCTAssertTrue(cell.waitForExistence(timeout: patience), "\(day) is not in the calendar")
        // The calendar opens with an animation; a tap while it moves lands on another day.
        var at = cell.frame
        for _ in 0..<20 { RunLoop.current.run(until: .now + 0.3); if cell.frame == at { break }; at = cell.frame }
        cell.tap()
    }

    func testAStopThatLeavesBeforeItArrivesIsRefusedWithAMessage() {
        openTheFrameSheet()
        pick("Set arrival", "24. December")
        XCTAssertTrue(button("Arrive Thu 24 Dec").waitForExistence(timeout: patience), "the arrival is not the 24th: " + app.buttons.allElementsBoundByIndex.map(\.label).filter { $0.contains("rriv") }.joined(separator: " | "))
        pick("Set leave", "22. December")
        let town = app.textFields["Town"].firstMatch
        for _ in 0..<12 where !(town.exists && town.isHittable) { app.swipeUp() }
        town.tap()
        town.typeText("Brynhavn")
        let add = app.buttons["Add the stop"].firstMatch
        for _ in 0..<6 where !add.isHittable { app.swipeUp() }
        add.tap()
        seen("Leave is before arrive")
        XCTAssertFalse(button("Remove Brynhavn").exists, "the stop was added")
    }

    func testRemovingAStopAsksFirstAndKeepItKeepsTheStop() {
        openTheFrameSheet()
        let remove = button("Remove Kornmark")
        for _ in 0..<10 where !(remove.exists && remove.isHittable) { app.swipeUp() }
        remove.tap()
        XCTAssertTrue(app.alerts["Remove Kornmark?"].waitForExistence(timeout: patience), "no question before the stop goes")
        app.alerts.buttons["Keep it"].tap()
        XCTAssertTrue(app.alerts.firstMatch.waitForNonExistence(timeout: patience))
        XCTAssertTrue(remove.exists, "Keep it took the stop out")
        remove.tap()
        XCTAssertTrue(app.alerts["Remove Kornmark?"].waitForExistence(timeout: patience))
        app.alerts.buttons["Remove"].tap()
        XCTAssertTrue(remove.waitForNonExistence(timeout: patience), "Remove kept the stop")
    }
}
