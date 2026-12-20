import XCTest

/// Screenshots for the read-only contacts tool on iPhone: permission ask, chat answer with expanded step,
/// and refused state with Open Settings. Light and dark, normal and largest text.
final class ContactsShotsUITests: ScreenTest {
    private var folder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "contacts-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let data = XCUIScreen.main.screenshot().pngRepresentation
        try? data.write(to: folder.appending(path: "ios-\(name).png"))
    }

    private func capture(state: String, theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")-\(state)"
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1",
            "CABOOSE_SEED_CONTACTS": state,
            "CABOOSE_SEED_THEME": theme,
        ]
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        switch state {
        case "ask":
            let alert = app.alerts["Read your contacts?"].firstMatch
            XCTAssert(alert.waitForExistence(timeout: patience), "Consent alert did not appear for \(tag)")
            shot(tag)
        case "answer":
            let answer = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "12 April 1962")).firstMatch
            XCTAssert(answer.waitForExistence(timeout: patience), "Answer did not appear for \(tag)")
            let stepRow = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Read contacts")).firstMatch
            if stepRow.waitForExistence(timeout: patience) {
                stepRow.tap()
                let details = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Clara Lind")).firstMatch
                XCTAssert(details.waitForExistence(timeout: patience), "Expanded step details did not appear for \(tag)")
            }
            shot(tag)
        case "refused":
            let settingsBtn = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Open Settings")).firstMatch
            XCTAssert(settingsBtn.waitForExistence(timeout: patience), "Open Settings button did not appear for \(tag)")
            shot(tag)
        default:
            XCTFail("Unknown state \(state)")
        }
        app.terminate()
    }

    private func runAll(theme: String, large: Bool) {
        capture(state: "ask", theme: theme, large: large)
        capture(state: "answer", theme: theme, large: large)
        capture(state: "refused", theme: theme, large: large)
    }

    func testLightNormal() { runAll(theme: "light", large: false) }
    func testDarkNormal() { runAll(theme: "dark", large: false) }
    func testLightLargest() { runAll(theme: "light", large: true) }
    func testDarkLargest() { runAll(theme: "dark", large: true) }
}
