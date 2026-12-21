import XCTest

/// The weather card under an answer, folded and open, and the answer from the web when MET Norway did not answer. Ostrelde and its
/// numbers are invented, and nothing goes to the network.
final class WeatherUITests: ScreenTest {
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image)
        a.name = name
        a.lifetime = .keepAlways
        add(a)
        let env = ProcessInfo.processInfo.environment
        if let dir = env["SHOTS_DIR"] ?? env["SIMULATOR_HOST_HOME"].map({ "\($0)/caboose-weather-shots" }) {
            let url = URL(filePath: dir, directoryHint: .isDirectory)
            try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            try? image.pngRepresentation.write(to: url.appending(path: "\(name).png"))
        }
    }
    private func launch(_ seed: String, theme: String, type: String) {
        app.terminate()
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launch()
    }

    func testTheCardStandsUnderTheAnswer() {
        for (theme, size, type) in [("light", "normal", "UICTContentSizeCategoryL"), ("dark", "largest", "UICTContentSizeCategoryAccessibilityXXXL")] {
            launch("weather", theme: theme, type: type)
            let card = app.descendants(matching: .any)["weather-card"]
            XCTAssertTrue(card.waitForExistence(timeout: patience))
            XCTAssertTrue(card.label.hasPrefix("Weather for Ostrelde, as of ") && card.label.contains("4 degrees, light rain, feels like 1."), card.label)
            XCTAssertFalse(button("Weather for Ostrelde").exists, "no step line when the weather is the only step")
            let more = app.buttons["weather-more"]
            if size == "largest" { app.swipeUp() }
            shot("iphone-chat-\(size)-\(theme)")
            XCTAssertEqual(more.label, "Next hours and 6 days, collapsed")
            more.tap()
            XCTAssertTrue(app.buttons["Next hours and 6 days, expanded"].waitForExistence(timeout: patience))
            seen("Coming days")
            app.swipeUp()
            shot("iphone-expanded-\(size)-\(theme)")
            launch("weatherfail", theme: theme, type: type)
            seen("Weather for Ostrelde")
            XCTAssertFalse(card.exists)
            shot("iphone-failed-\(size)-\(theme)")
        }
    }
}
