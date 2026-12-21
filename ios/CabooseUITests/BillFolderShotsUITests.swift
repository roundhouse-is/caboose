import XCTest

/// Pictures of a folder made from a scanned bill, light and dark, normal and largest text.
final class BillFolderShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "bills-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    /// iOS asks about notifications once for each install; a shot under that alert shows nothing of the page.
    private func noAlert() {
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"]
        if allow.waitForExistence(timeout: 3) { allow.tap() }
        XCTAssertFalse(allow.exists, "a system alert covers the page")
    }

    private func shot(_ name: String) {
        noAlert()
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    /// The bill's step, which names whom and how much. The sentence on top that said the same is left out while the step is open.
    private var step: XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Pay Abrechnungsstelle Nord GmbH, 189.90 EUR")).firstMatch }
    private var top: XCUIElement { app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "A bill from Abrechnungsstelle Nord GmbH")).firstMatch }

    private func run(theme: String, size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        // The stand-in server of ScreenTest stays, so the page is drawn as with a server.
        app.launchEnvironment["CABOOSE_FRESH"] = "1"; app.launchEnvironment["CABOOSE_SEED_BILL"] = "folder"; app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launch()
        XCTAssertTrue(step.waitForExistence(timeout: patience), "the step is drawn from the bill")
        XCTAssertFalse(top.exists, "while the step is open the top says nothing the step says")
        XCTAssertFalse(app.buttons["Look for new mails now"].exists, "a folder of papers has no mail line")
        let tag = "\(theme)-\(size)"
        shot("iphone-\(tag)-0")
        for i in 1...3 { app.swipeUp(); shot("iphone-\(tag)-\(i)") }
    }

    /// The general folder with a mail that names another account: the warning stands on top, and the account is no number on top.
    private func changed(theme: String, size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        // The stand-in server of ScreenTest stays, so the page is drawn as with a server.
        app.launchEnvironment["CABOOSE_FRESH"] = "1"; app.launchEnvironment["CABOOSE_SEED_BILL"] = "changed"; app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launch()
        XCTAssertTrue(app.staticTexts["New account. Check before paying."].waitForExistence(timeout: patience), "the changed account is a warning on top")
        XCTAssertTrue(step.waitForExistence(timeout: patience), "the step names the bill")
        XCTAssertFalse(top.exists, "while the step is open the top says nothing the step says")
        let tag = "changed-\(theme)-\(size)"
        shot("iphone-\(tag)-0")
        for i in 1...2 { app.swipeUp(); shot("iphone-\(tag)-\(i)") }
    }

    func testChangedLightNormal() { changed(theme: "light", size: "normal") }
    func testChangedDarkNormal() { changed(theme: "dark", size: "normal") }
    func testChangedLightLargest() { changed(theme: "light", size: "largest") }
    func testChangedDarkLargest() { changed(theme: "dark", size: "largest") }

    func testLightNormal() { run(theme: "light", size: "normal") }
    func testDarkNormal() { run(theme: "dark", size: "normal") }
    func testLightLargest() { run(theme: "light", size: "largest") }
    func testDarkLargest() { run(theme: "dark", size: "largest") }
}
