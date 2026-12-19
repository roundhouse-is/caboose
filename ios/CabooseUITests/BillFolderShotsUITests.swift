import XCTest

/// Pictures of a folder made from a scanned bill, light and dark, normal and largest text.
final class BillFolderShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "bills-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func run(theme: String, size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_BILL": "folder", "CABOOSE_SEED_THEME": theme]
        app.launch()
        let line = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Bill of Abrechnungsstelle Nord GmbH")).firstMatch
        XCTAssertTrue(line.waitForExistence(timeout: patience), "the sentence is drawn from the bill")
        XCTAssertFalse(app.buttons["Look for new mails now"].exists, "a folder of papers has no mail line")
        let tag = "\(theme)-\(size)"
        shot("iphone-\(tag)-0")
        for i in 1...3 { app.swipeUp(); shot("iphone-\(tag)-\(i)") }
    }

    func testLightNormal() { run(theme: "light", size: "normal") }
    func testDarkNormal() { run(theme: "dark", size: "normal") }
    func testLightLargest() { run(theme: "light", size: "largest") }
    func testDarkLargest() { run(theme: "dark", size: "largest") }
}
