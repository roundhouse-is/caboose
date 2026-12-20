import XCTest

/// Pictures of the Models screen with check results (yes, no, could not tell), light and dark, normal and largest text.
final class ModelCheckShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "model-check-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    private func capture(_ mode: String, _ theme: String, _ size: String, expect line: String) {
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1",
            "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_PROBE": mode,
            "CABOOSE_SEED_THEME": theme,
        ]
        app.launch()
        let serverNav = app.navigationBars["Server"]
        if !serverNav.waitForExistence(timeout: 10) {
            let settingsBtn = app.buttons["Settings"]
            XCTAssert(settingsBtn.waitForExistence(timeout: patience), "Settings button not found")
            settingsBtn.tap()
            let serverRow = app.cells.containing(.staticText, identifier: "Server").firstMatch
            XCTAssert(serverRow.waitForExistence(timeout: patience), "Server row not found")
            serverRow.tap()
            XCTAssert(serverNav.waitForExistence(timeout: patience), "Server screen not shown")
        }
        let target = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", line)).firstMatch
        if size == "largest" {
            for _ in 0..<6 {
                if target.exists && target.isHittable { break }
                app.swipeUp()
            }
        }
        seen("Check this model")
        seen(line)
        let image = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: image)
        attachment.name = "ios-\(mode)-\(theme)-\(size)"
        attachment.lifetime = .keepAlways
        add(attachment)
        try? image.pngRepresentation.write(to: folder.appending(path: "ios-\(mode)-\(theme)-\(size).png"))
    }

    func testYesLightNormal() { capture("yes", "light", "normal", expect: "Answers in JSON: yes") }
    func testYesDarkNormal() { capture("yes", "dark", "normal", expect: "Answers in JSON: yes") }
    func testYesLightLargest() { capture("yes", "light", "largest", expect: "Answers in JSON: yes") }
    func testYesDarkLargest() { capture("yes", "dark", "largest", expect: "Answers in JSON: yes") }
    func testNoLightNormal() { capture("no", "light", "normal", expect: "Answers in JSON: no") }
    func testNoDarkNormal() { capture("no", "dark", "normal", expect: "Answers in JSON: no") }
    func testNoLightLargest() { capture("no", "light", "largest", expect: "Answers in JSON: no") }
    func testNoDarkLargest() { capture("no", "dark", "largest", expect: "Answers in JSON: no") }
    func testUnknownLightNormal() { capture("unknown", "light", "normal", expect: "Answers in JSON: could not tell, it ran out of room") }
    func testUnknownDarkNormal() { capture("unknown", "dark", "normal", expect: "Answers in JSON: could not tell, it ran out of room") }
    func testUnknownLightLargest() { capture("unknown", "light", "largest", expect: "Answers in JSON: could not tell, it ran out of room") }
    func testUnknownDarkLargest() { capture("unknown", "dark", "largest", expect: "Answers in JSON: could not tell, it ran out of room") }
}
