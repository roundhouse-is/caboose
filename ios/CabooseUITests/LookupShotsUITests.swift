import XCTest

/// The chat answer from the real lookup on the invented trip folder, light and dark, normal and largest text.
final class LookupShotsUITests: ScreenTest {
    private func noAlert() {
        let board = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let deny = board.buttons["Don't Allow"].firstMatch
        if deny.waitForExistence(timeout: 1) { deny.tap() }
        let allow = board.buttons["Allow"].firstMatch
        if allow.waitForExistence(timeout: 1) { allow.tap() }
        XCTAssertFalse(allow.exists || deny.exists, "a system alert covers the page")
    }

    private func shot(_ name: String) {
        noAlert()
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
    }

    private func launch(_ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_LOOKUP": "train", "CABOOSE_SERVER_URL": server.url]
        app.launch()
    }

    private func tour(_ size: String) {
        launch(size)
        seen("Your train R 41 to Kornmark")
        seen("10:30")
        seen("Trip to Kornmark")
        lightAndDark { shot("lookup-ios-\($0)-\(size)") }
    }

    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
}
