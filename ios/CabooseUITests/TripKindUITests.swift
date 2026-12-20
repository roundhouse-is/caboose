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
}
