import XCTest

/// A Dresden trip with days the person set and an older Hamburg to Munich train ticket under Not sure about. Light and dark, normal and
/// largest text. All data is invented.
final class TripOutsideShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "trip-outside-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }

    private func swipeUntil(_ test: () -> Bool, up: Bool = true) {
        for _ in 0..<24 where !test() {
            let a = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.72 : 0.30))
            let b = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.32 : 0.70))
            a.press(forDuration: 0.1, thenDragTo: b)
        }
    }

    private func run(_ size: String) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripoutside"
        // The trip is from 9 to 11 January 2027 and is looked at before it.
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-28"
        app.launchArguments += textSize(size)
        app.launch()
        seen("Dresden trip")
        lightAndDark { shot("\($0)-\(size)-page") }
        let day = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Saturday 9 January")).firstMatch
        let days = app.buttons["Show the days"].firstMatch
        if !day.exists {
            swipeUntil({ (days.exists && days.isHittable) || day.exists })
            if days.exists && days.isHittable { days.tap() }
        }
        swipeUntil({ day.exists && day.isHittable })
        if day.exists {
            if day.frame.minY > app.frame.height * 0.65 {
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.60)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.32)))
            }
            lightAndDark { shot("\($0)-\(size)-days") }
        }
        let start = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Start a folder for it")).firstMatch
        swipeUntil({ start.exists && start.isHittable })
        XCTAssertTrue(start.exists && start.isHittable, "Start a folder for it is not reachable")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Another trip to Munich")).firstMatch.exists)
        lightAndDark { shot("\($0)-\(size)-not-sure") }
        if size == "largest" {
            // At the largest text the row is taller than the screen: a second shot shows every button whole.
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.62)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.50)))
            lightAndDark { shot("\($0)-largest-not-sure-buttons") }
        }
    }

    func testNormal() { run("normal") }
    func testLargest() { run("largest") }
}
