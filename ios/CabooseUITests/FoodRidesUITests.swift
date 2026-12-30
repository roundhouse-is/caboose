import XCTest

/// Food and rides on the iPhone: the part of Your shopping, its screen, a meal and a ride page with their menu, an order page named by
/// what was bought, and a trip's row. Normal text in light and the largest text in dark. Invented data.
final class FoodRidesUITests: ScreenTest {
    private var shotsFolder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appending(path: "food-rides-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    private func launchSeed(_ seed: String, large: Bool) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments = textSize(large ? "largest" : "normal")
        app.launch()
        switchLook(large ? "dark" : "light")
    }

    private func text(_ label: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", label)).firstMatch
    }

    /// Scrolls until `label` is in the upper part of the screen.
    private func bringUp(_ label: String) {
        let el = text(label)
        XCTAssert(el.waitForExistence(timeout: patience) || {
            for _ in 0..<10 where !el.exists { app.swipeUp() }
            return el.exists
        }(), "\(label) is not on the screen")
        for _ in 0..<10 { if el.isHittable, el.frame.minY < app.frame.height * 0.45 { break }; app.swipeUp() }
    }

    private func shots(large: Bool) {
        let tag = large ? "dark-largest" : "light-normal"
        launchSeed("food_rides", large: large)
        seen("Orders")
        shot("iphone-shopping-\(tag)")
        bringUp("Food and rides")
        shot("iphone-shopping-food-part-\(tag)")
        let row = text("December: ")
        XCTAssert(row.waitForExistence(timeout: patience), "the Food and rides row is not there")
        row.tap()
        seen("Only amounts the mails state are counted.")
        shot("iphone-food-rides-\(tag)")

        let shareLabel = large ? "Share expense PDF" : "Share for an expense claim"
        launchSeed("food_meal", large: large)
        seen(shareLabel)
        shot("iphone-meal-\(tag)")
        app.buttons["More for this folder"].tap()
        XCTAssert(text("This is a parcel").waitForExistence(timeout: patience), "the meal menu has no This is a parcel")
        shot("iphone-meal-menu-\(tag)")

        launchSeed("food_ride", large: large)
        seen(shareLabel)
        shot("iphone-ride-\(tag)")

        launchSeed("food_order", large: large)
        seen("Order from Boltbox")
        shot("iphone-order-\(tag)")

        launchSeed("food_sorted", large: large)
        seen("4 moved to Food and rides")
        shot("iphone-sorted-\(tag)")

    }

    func testShotsNormal() { shots(large: false) }
    func testShotsLargest() { shots(large: true) }
}
