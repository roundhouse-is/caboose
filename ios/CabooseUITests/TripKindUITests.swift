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
        // The trip is from 23 to 30 December 2026 and is looked at before it.
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-20"
        app.launch()
        let change = app.buttons["Change the trip"].firstMatch
        for _ in 0..<10 where !(change.exists && change.isHittable) { app.swipeUp() }
        tapFirst(change, until: app.staticTexts["Change the trip"].firstMatch)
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
