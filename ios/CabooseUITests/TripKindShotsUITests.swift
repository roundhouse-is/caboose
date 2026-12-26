import XCTest

/// Step 1 with A trip to the place of the line, and the menu of a trip folder with Not a trip. Light and dark, normal and largest text.
final class TripKindShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-kind-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }

    private func run(_ size: String) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(size)
        // Step 1 with the line already in it, so no keyboard covers the rows.
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripstart"
        app.launch()
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "A trip to Selvhaven")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: patience), "no row A trip to Selvhaven")
        let footer = app.buttons["Start empty"].firstMatch
        for _ in 0..<12 where row.frame.maxY > min(footer.frame.minY, app.frame.maxY - 60) {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2)))
        }
        XCTAssertFalse(app.keyboards.firstMatch.exists, "a keyboard covers step 1")
        lightAndDark { shot("start-\($0)-\(size)") }
        app.terminate()

        app.launchEnvironment["CABOOSE_SEED_NAV"] = "trip"
        // The trip is from 23 to 30 December 2026 and is looked at before it.
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-20"
        app.launch()
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Trip to Selvhaven")).firstMatch.waitForExistence(timeout: patience))
        let notices = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Allow notices")).firstMatch
        if notices.waitForExistence(timeout: 3) { lightAndDark { shot("notices-\($0)-\(size)") } }
        let mail = app.buttons["Open the mail"].firstMatch
        scrollTo(mail)
        XCTAssertTrue(button("Map of").exists, "the Next card has no Map button")
        lightAndDark { shot("next-card-\($0)-\(size)") }
        let add = app.buttons["Add"].firstMatch, ask = app.buttons["folder-message"].firstMatch
        scrollTo(add)
        XCTAssertTrue(ask.exists, "no box to ask about this folder")
        lightAndDark { shot("next-\($0)-\(size)") }
        if size != "largest" {
            let day = app.buttons["Add to Wednesday 23 December"].firstMatch
            scrollTo(day)
            lightAndDark { shot("days-\($0)-\(size)") }
        }
        for _ in 0..<20 { app.swipeDown() }
        tap("More for this folder")
        seen("Not a trip")
        lightAndDark { shot("menu-\($0)-\(size)") }
        tap("Delete folder")
        // The app deletes at once and keeps the folder until the page is left, with an Undo; that page is the shot.
        seen("This folder is deleted")
        scrollTo(app.buttons["Undo"].firstMatch)
        lightAndDark { shot("delete-\($0)-\(size)") }
    }

    func testNormal() { run("normal") }
    func testLargest() { run("largest") }
}
