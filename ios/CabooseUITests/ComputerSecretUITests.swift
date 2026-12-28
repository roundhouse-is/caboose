import XCTest

/// The card that asks for a password of a website, while the person types: the field and "Fill it in" stay where a finger reaches them,
/// above the message field and the keys, on a small phone too, at the sizes of text just below the accessibility ones.
final class ComputerSecretUITests: ScreenTest {
    private func typing(_ seed: String, _ size: String, withButton: Bool = true) {
        app.terminate()
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "jobs"; app.launchEnvironment["CABOOSE_SEED_JOB"] = seed
        app.launchEnvironment["CABOOSE_COMPUTER_DOOR"] = "pretend:jobs"; app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size]
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url; app.launch()
        seen("Type the password for library.example")
        let field = app.secureTextFields["Password"].firstMatch
        XCTAssert(field.waitForExistence(timeout: patience), "the password field is not on the screen")
        field.tap(); field.typeText("Fern-4711")
        let fill = button("Fill it in")
        XCTAssert(fill.wait(for: \.isEnabled, toEqual: true, timeout: patience), "Fill it in does not wake up")
        let keys = app.keyboards.firstMatch, message = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
        XCTAssert(keys.exists)
        let floor = message.exists ? min(message.frame.minY, keys.frame.minY) : keys.frame.minY
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); picture.name = "typing-\(seed)-\(size)"; picture.lifetime = .keepAlways; add(picture)
        for (name, e) in [("the password field", field), ("Fill it in", fill)] where withButton || e === field {
            XCTAssert(e.isHittable, "\(name) cannot be tapped while typing at \(size): \(e.frame)")
            XCTAssertLessThanOrEqual(e.frame.maxY, floor, "\(name) is under the message field at \(size): \(e.frame) against \(floor)")
        }
    }
    func testTheFieldIsInReachAtSizeL() { typing("w-secret", "UICTContentSizeCategoryL"); typing("w-again", "UICTContentSizeCategoryL") }
    func testTheFieldIsInReachAtSizeXXXL() { typing("w-secret", "UICTContentSizeCategoryXXXL"); typing("w-again", "UICTContentSizeCategoryXXXL") }
    /// At the sizes for accessibility the card does not fit above the keys: the field is held in sight, and it is looked at.
    func testTheFieldIsInReachAtTheLargestText() { typing("w-secret", "UICTContentSizeCategoryAccessibilityXXXL", withButton: false) }
}
