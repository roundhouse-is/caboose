import XCTest

/// Pictures of Chats and All folders with open, needing-you and closed folders, light and dark, normal and largest text.
final class FolderShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "chats-folders-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ theme: String, _ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        server.models(#"{"object":"list","data":[{"id":"small-9b","object":"model","modality":"text","supported_parameters":["tools"]},{"id":"speaks","object":"model","modality":"speech"}]}"#)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": theme, "CABOOSE_SEED_SHELL": "folders19", "CABOOSE_SERVER_URL": server.url]
        app.launch()
    }

    private func scrollTo(_ text: String) {
        let el = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        let h = app.windows.firstMatch.frame.height
        for _ in 0..<24 {
            if el.exists, el.frame.maxY < h - 80, el.frame.minY > 120 { return }
            app.swipeUp()
        }
        XCTAssert(el.exists, "\(text) did not come on the screen")
    }

    private func tour(_ theme: String, _ size: String) {
        launch(theme, size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        if question("Allow").waitForExistence(timeout: 2) { allow("Allow") }
        let all = button("All folders")
        for _ in 0..<12 where !(all.exists && all.isHittable) { app.swipeUp() }
        XCTAssert(all.waitForExistence(timeout: patience))
        if question("Allow").exists { allow("Allow") }
        shot("ios-chats-\(theme)-\(size)")
        tap("All folders")
        seen("Needs you")
        shot("ios-folders-needs-\(theme)-\(size)")
        scrollTo("Closed · 4")
        shot("ios-folders-closed-\(theme)-\(size)")
    }

    func testLightNormal() { tour("light", "normal") }
    func testDarkNormal() { tour("dark", "normal") }
    func testLightLargest() { tour("light", "largest") }
    func testDarkLargest() { tour("dark", "largest") }
}
