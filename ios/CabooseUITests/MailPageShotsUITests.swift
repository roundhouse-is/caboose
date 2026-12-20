import XCTest

/// Screenshots of the mail page for an invented car rental and an invented hotel: the card on top, the small print closed, and open.
final class MailPageShotsUITests: ScreenTest {
    private var shotsFolder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "mail-page-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    private func tour(_ seed: String, theme: String, large: Bool) {
        let size = large ? "largest" : "normal"
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        let row = app.staticTexts[seed == "mailcar" ? "Your booking 4400112233 is confirmed" : "Your stay at Hotel Example is booked"].firstMatch
        seen(seed == "mailcar" ? "Car to Exampletown" : "Stay in Sampletown")
        for _ in 0..<14 where !row.isHittable { app.swipeUp() }
        XCTAssert(row.isHittable)
        row.tap()
        XCTAssert(app.navigationBars["Mail"].waitForExistence(timeout: patience))
        XCTAssert(app.staticTexts["What this mail adds"].waitForExistence(timeout: patience))
        let name = "iphone-\(seed)-\(theme)-\(size)"
        shot("\(name)-1-top")
        let fold = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Small print and links, '")).firstMatch
        for _ in 0..<12 where !fold.isHittable { app.swipeUp() }
        shot("\(name)-2-closed")
        fold.tap()
        XCTAssert(app.buttons["Hide small print"].waitForExistence(timeout: patience))
        app.swipeUp()
        shot("\(name)-3-open")
        let whole = app.buttons["Show the whole mail"]
        for _ in 0..<14 where !whole.isHittable { app.swipeUp() }
        app.swipeUp()
        for _ in 0..<14 where !whole.isHittable { app.swipeUp() }
        whole.tap()
        let back = app.buttons["Hide the whole mail"]
        if !back.waitForExistence(timeout: 5) { whole.tap() }
        XCTAssert(back.waitForExistence(timeout: patience))
        shot("\(name)-4-whole")
        app.terminate()
    }

    func testCarLightNormal() { tour("mailcar", theme: "light", large: false) }
    func testCarDarkNormal() { tour("mailcar", theme: "dark", large: false) }
    func testCarLightLargest() { tour("mailcar", theme: "light", large: true) }
    func testCarDarkLargest() { tour("mailcar", theme: "dark", large: true) }
    func testHotelLightNormal() { tour("mailhotel", theme: "light", large: false) }
    func testHotelDarkNormal() { tour("mailhotel", theme: "dark", large: false) }
    func testHotelLightLargest() { tour("mailhotel", theme: "light", large: true) }
    func testHotelDarkLargest() { tour("mailhotel", theme: "dark", large: true) }
}
