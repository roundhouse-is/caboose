import XCTest

/// Background runs under About, with an invented record of the last weeks: light and dark, normal and largest text. Back on About, its row
/// is there, as it is in debug and TestFlight builds. The look is set by the seed, since the app keeps its own over the system's.
final class RunTimesShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "run-times-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }

    private func shoot(_ theme: String, large: Bool) {
        let size = large ? "largest" : "normal"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchEnvironment["CABOOSE_SEED_RUN_TIMES"] = "demo"
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        XCTAssert(app.navigationBars["Background runs"].waitForExistence(timeout: patience), "Background runs did not open")
        seen("Timetable runs")
        settled(app.navigationBars["Background runs"])
        shot("\(theme)-\(size)")
        // Down to the price watches at the end, a screen at a time.
        for n in 1...(large ? 6 : 1) {
            app.swipeUp()
            shot("\(theme)-\(size)-\(n)")
        }
        app.navigationBars["Background runs"].buttons.firstMatch.tap()
        XCTAssert(app.navigationBars["About"].waitForExistence(timeout: patience), "No way back to About")
        seen("Background runs")
        shot("about-\(theme)-\(size)")
    }

    func testLightNormal() { shoot("light", large: false) }
    func testDarkNormal() { shoot("dark", large: false) }
    func testLightLargest() { shoot("light", large: true) }
    func testDarkLargest() { shoot("dark", large: true) }
}
