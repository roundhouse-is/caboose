import XCTest

/// Pictures of each card under an answer, light and dark, at the normal and the largest text. Invented data.
final class AnswerCardsShotsUITests: ScreenTest {
    /// The buttons name the reminder too.
    private func named(_ start: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot(), a = XCTAttachment(screenshot: image)
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
    private static let all = ["reminder", "reminder-changed", "reminder-long", "reminder-out", "day", "day-one", "day-lessons", "day-forty", "day-old", "booking", "booking-moved", "booking-cancelled", "contact", "contacts", "place", "several"]
    /// The simulator can miss a change of its look, and then a picture would have the wrong name.
    private func isDark() -> Bool {
        var p = [UInt8](repeating: 0, count: 4)
        guard let image = XCUIScreen.main.screenshot().image.cgImage,
              let c = CGContext(data: &p, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
        c.interpolationQuality = .medium
        c.draw(image, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return p[0] < 128
    }
    private func pictures(_ size: String, _ type: String, _ seeds: [String] = all) {
        defer { XCUIDevice.shared.appearance = .light }
        for (theme, look) in [("light", XCUIDevice.Appearance.light), ("dark", .dark)] {
            app.terminate()
            XCUIDevice.shared.appearance = look
            for seed in seeds {
                app.terminate()
                app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
                app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
                app.launchEnvironment["CABOOSE_SEED_CARDS"] = seed
                app.launch()
                let card = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'card-'")).firstMatch
                XCTAssertTrue(card.waitForExistence(timeout: patience), "\(seed)\n\(app.debugDescription)")
                // A booking asks once whether it may send notices.
                let no = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.buttons.firstMatch
                if seed.hasPrefix("booking"), no.waitForExistence(timeout: 2) { no.tap() }
                XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'is not answering'")).firstMatch.exists, seed)
                settled(card)
                XCTAssertEqual(isDark(), theme == "dark", "\(seed), \(theme)")
                shot("iphone-\(seed)-\(theme)-\(size)")
                if size == "largest" || seed == "day-forty" || seed == "several" {
                    app.swipeDown(); shot("iphone-\(seed)-up-\(theme)-\(size)")
                    app.swipeUp(); app.swipeUp(); shot("iphone-\(seed)-end-\(theme)-\(size)")
                }
            }
        }
    }
    /// The booking, which is taller than the screen, and the cards with buttons.
    func testBookingsNormal() { pictures("normal", "UICTContentSizeCategoryL", ["booking", "booking-moved", "booking-cancelled", "reminder", "day"]) }
    func testBookingsLargest() { pictures("largest", "UICTContentSizeCategoryAccessibilityXXXL", ["booking", "booking-moved", "booking-cancelled", "reminder", "day"]) }
    /// The question whether to keep a fact that is not from the person.
    func testOffers() {
        pictures("normal", "UICTContentSizeCategoryL", ["memory", "memory-long"])
        pictures("largest", "UICTContentSizeCategoryAccessibilityXXXL", ["memory", "memory-long"])
    }
    /// A long list over New Year, with what was taken out since.
    func testLessons() {
        for (size, type) in [("normal", "UICTContentSizeCategoryL"), ("largest", "UICTContentSizeCategoryAccessibilityXXXL")] {
            pictures(size, type, ["day-lessons"])
            let more = app.buttons["Show 8 more"].firstMatch
            for _ in 0..<8 where !more.isHittable { app.swipeUp() }
            more.tap()
            let all = app.buttons["Open the calendar"].firstMatch
            for _ in 0..<12 where !all.isHittable { app.swipeUp() }
            XCTAssertTrue(all.isHittable, size); shot("iphone-day-lessons-all-\(size)")
        }
    }
    func testNormal() { pictures("normal", "UICTContentSizeCategoryL") }
    func testLargest() { pictures("largest", "UICTContentSizeCategoryAccessibilityXXXL") }
    func testTheSheet() {
        for (size, type) in [("normal", "UICTContentSizeCategoryL"), ("largest", "UICTContentSizeCategoryAccessibilityXXXL")] {
            app.terminate()
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", type]
            app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
            app.launchEnvironment["CABOOSE_SEED_CARDS"] = "reminder"
            app.launch()
            let b = named("Change the time")
            XCTAssertTrue(b.waitForExistence(timeout: patience))
            if !b.isHittable { app.swipeUp() }
            b.tap()
            XCTAssertTrue(app.buttons["Change it"].firstMatch.waitForExistence(timeout: patience))
            shot("iphone-reminder-sheet-\(size)")
        }
    }
}
