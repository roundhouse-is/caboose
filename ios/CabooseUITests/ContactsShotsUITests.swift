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

    private func capture(state: String, _ size: String) {
        let tag = "\(size)-\(state)"
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1",
            "CABOOSE_SEED_CONTACTS": state,
            "CABOOSE_SEED_THEME": "light",
        ]
        app.launchArguments = textSize(size)
        app.launch()
        switch state {
        case "ask":
            let alert = app.alerts["Read your contacts?"].firstMatch
            XCTAssert(alert.waitForExistence(timeout: patience), "Consent alert did not appear for \(tag)")
            lightAndDark { shot("\($0)-\(size)-\(state)") }
        case "answer":
            let answer = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "12 April 1962")).firstMatch
            XCTAssert(answer.waitForExistence(timeout: patience), "Answer did not appear for \(tag)")
            let stepRow = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Read contacts")).firstMatch
            if stepRow.waitForExistence(timeout: patience) {
                stepRow.tap()
                let details = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Clara Lind")).firstMatch
                XCTAssert(details.waitForExistence(timeout: patience), "Expanded step details did not appear for \(tag)")
            }
            lightAndDark { shot("\($0)-\(size)-\(state)") }
        case "refused":
            let settingsBtn = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Open Settings")).firstMatch
            XCTAssert(settingsBtn.waitForExistence(timeout: patience), "Open Settings button did not appear for \(tag)")
            lightAndDark { shot("\($0)-\(size)-\(state)") }
        default:
            XCTFail("Unknown state \(state)")
        }
        app.terminate()
    }

    private func runAll(_ size: String) {
        capture(state: "ask", size)
        capture(state: "answer", size)
        capture(state: "refused", size)
    }

    func testNormal() { runAll("normal") }
    func testLargest() { runAll("largest") }
}
