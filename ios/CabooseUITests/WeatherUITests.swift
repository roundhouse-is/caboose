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

    private func revealAboveComposer(_ el: XCUIElement) {
        let composer = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
        let limit = composer.exists ? composer.frame.minY - 8 : app.frame.height * 0.8
        for _ in 0..<8 where !el.isHittable || el.frame.maxY > limit {
            app.swipeUp()
        }
    }

    private func revealBelowBar(_ el: XCUIElement) {
        let bar = app.navigationBars.firstMatch
        let limit = bar.exists && bar.frame.maxY > 0 ? bar.frame.maxY + 8 : 120
        for _ in 0..<4 where !el.isHittable || el.frame.minY < limit {
            app.swipeDown()
        }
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
            XCTAssertEqual(more.label, "Hours and 6 days, collapsed")
            more.tap()
            XCTAssertTrue(app.buttons["Hours and 6 days, expanded"].waitForExistence(timeout: patience))
            XCTAssertTrue(app.buttons["weather-metric-temperature"].waitForExistence(timeout: patience))
            XCTAssertTrue(app.buttons["weather-metric-rain"].exists)
            XCTAssertTrue(app.buttons["weather-metric-wind"].exists)
            if size == "normal" {
                let rain = app.buttons["weather-metric-rain"]
                revealBelowBar(rain)
                rain.tap()
                XCTAssertTrue(rain.isSelected)
                let firstDay = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'weather-day-'")).firstMatch
                XCTAssertTrue(firstDay.waitForExistence(timeout: patience))
                XCTAssertEqual(firstDay.value as? String, "Collapsed")
                revealAboveComposer(firstDay)
                firstDay.tap()
                XCTAssertEqual(firstDay.value as? String, "Expanded")
                let showAll = app.buttons["Show all 24 hours"]
                XCTAssertTrue(showAll.waitForExistence(timeout: patience))
                let collapse = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Collapse '")).firstMatch
                XCTAssertTrue(collapse.waitForExistence(timeout: patience))
                revealAboveComposer(collapse)
                shot("iphone-expanded-\(size)-\(theme)")
                collapse.tap()
                XCTAssertEqual(firstDay.value as? String, "Collapsed")
            } else {
                app.swipeUp()
                shot("iphone-expanded-\(size)-\(theme)")
            }
            launch("weatherfail", theme: theme, type: type)
            seen("Weather for Ostrelde")
            XCTAssertFalse(card.exists)
            shot("iphone-failed-\(size)-\(theme)")
        }
    }

    /// In Live the card takes the place of the finished steps. The tool answers with the invented card of a debug build.
    func testLiveShowsTheCard() throws {
        let wav = URL.temporaryDirectory.appending(path: "weather.wav")
        try Data(count: 100).write(to: wav)
        server.add(.call("weather", #"{"place":"Ostrelde"}"#), .words("Light rain until two, then dry. Take a jacket."))
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()
        app.launchEnvironment["CABOOSE_WEATHER_SEED"] = "1"
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryL"]
        app.resetAuthorizationStatus(for: .microphone)
        open()
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        // iOS asks every time after the reset, and the app says why it needs the microphone first. So both screens come, in this order.
        tapFirst(app.buttons["Allow"].firstMatch, until: question("Allow"))
        allow("Allow")
        let card = app.descendants(matching: .any)["weather-card"]
        _ = card.waitForExistence(timeout: patience)
        shot("iphone-live-normal")
        XCTAssertTrue(card.exists, app.debugDescription)
    }
}
