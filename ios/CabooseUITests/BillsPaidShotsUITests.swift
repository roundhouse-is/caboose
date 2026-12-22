import XCTest

/// Pictures of Your bills in the brief's example, light and dark, normal and largest text: an invoice to pay, a direct debit,
/// two receipts, and a mail that gave no bill. Its rows say what each paper is, and the month line counts the paid ones.
final class BillsPaidShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "bills-paid-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    /// iOS asks about notifications once for each install; a shot under that alert shows nothing of the page.
    private func noAlert() {
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"]
        if allow.waitForExistence(timeout: 2) { allow.tap() }
        XCTAssertFalse(allow.exists, "a system alert covers the page")
    }

    private func shot(_ name: String) {
        noAlert()
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func clear(_ tag: String) {
        for f in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where f.lastPathComponent.hasSuffix("-\(tag).png") { try? FileManager.default.removeItem(at: f) }
    }

    private func run(size: String) throws {
        let tag = size == "large" ? "largest" : size
        for look in ["light", "dark"] { clear("\(look)-\(tag)") }
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size == "large" ? "largest" : "normal")
        app.launchEnvironment["CABOOSE_FRESH"] = "1"; app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_BILL"] = "bills-paid"; app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launch()
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience), "the page is drawn by its recipe")
        // The rows of the example: what each paper is, and that the empty card is not there. A row reads as one label, and at the largest
        // text it is further down than one screen, so the list is scrolled to it.
        func row(_ start: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }
        func find(_ e: XCUIElement) -> Bool { for _ in 0..<10 where !e.exists { app.swipeUp() }; return e.exists }
        XCTAssertTrue(find(row("Telefon Beispiel GmbH. Collected")), "the direct debit is a case")
        XCTAssertTrue(find(row("Kraftraum Studio. Paid")), "a receipt is a paid case")
        XCTAssertTrue(find(app.staticTexts["No bill found in it."]), "the paper that gave no bill says so")
        XCTAssertFalse(app.staticTexts["No bills yet"].exists, "papers were found, so the folder is not empty")
        // Back to the top, so the picture is of the page as it opens.
        for _ in 0..<10 where !app.staticTexts["To pay next"].isHittable { app.swipeDown() }
        for look in ["light", "dark"] {
            switchLook(look)
            shot("iphone-yours-\(look)-\(tag)")
        }
        if size == "normal" {
            let noBill = app.staticTexts["No bill found in it."]
            for _ in 0..<12 where !noBill.isHittable { app.swipeUp() }
            XCTAssertTrue(noBill.isHittable, "the no-bill paper row is shown")
            switchLook("light")
            shot("iphone-no-bill-paper")
        }
    }

    func testNormal() throws { try run(size: "normal") }
    func testLarge() throws { try run(size: "large") }
}
