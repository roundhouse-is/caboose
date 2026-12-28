import XCTest

/// A change with a photo: the names under the pictures, one picture only, the result and the refusal, for the UX review.
final class SeveralPicturesShotsUITests: ScreenTest {
    private func tour(_ theme: String, _ size: String) {
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SEED_CHANGE_DIR"] = ProcessInfo.processInfo.environment["PICTURES_DIR"] ?? "/tmp/caboose-several-pictures"
        for (mode, there) in [("roles", "Your photo"), ("many", "Your photo 1"), ("one", "Your photo"), ("result", "Edited from the earlier image, with your photo"), ("refused", "Change it without the photo")] {
            app.launchEnvironment["CABOOSE_SEED_CHANGE"] = mode
            app.launch()
            XCTAssert(app.buttons[there].waitForExistence(timeout: patience))
            settled(app.buttons[there])
            keep("\(mode)-\(theme)-\(size)")
            if mode == "roles" { (app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]).tap(); XCTAssert(app.keyboards.firstMatch.waitForExistence(timeout: patience)); settled(app.buttons[there]); keep("typing-\(theme)-\(size)") }
            app.terminate()
        }
    }
    private func keep(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "iphone-\(name)"; a.lifetime = .keepAlways; add(a) }
    func testLightNormal() { tour("light", "normal") }
    func testDarkLargest() { tour("dark", "largest") }
}
