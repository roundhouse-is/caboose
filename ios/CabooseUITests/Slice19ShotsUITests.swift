import XCTest

/// Pictures of Chats with many folders and the Folders page, light and dark, normal and largest text.
final class Slice19ShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "slice19-shots", directoryHint: .isDirectory)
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

    private func tour(_ theme: String, _ size: String) {
        launch(theme, size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        for _ in 0..<12 where !(button("All folders").exists && button("All folders").isHittable) { app.swipeUp() }
        XCTAssert(button("All folders").waitForExistence(timeout: patience))
        shot("chats-\(theme)-\(size)")
        for _ in 0..<4 { app.swipeUp() }
        shot("chats-end-\(theme)-\(size)")
        for _ in 0..<12 where !(button("All folders").exists && button("All folders").isHittable) { app.swipeDown() }
        tap("All folders")
        seen("Needs you")
        shot("folders-\(theme)-\(size)")
    }

    func testLightNormal() { tour("light", "normal") }
    func testDarkNormal() { tour("dark", "normal") }
    func testLightLargest() { tour("light", "largest") }
    func testDarkLargest() { tour("dark", "largest") }
}
