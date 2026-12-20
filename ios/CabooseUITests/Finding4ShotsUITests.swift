import XCTest

/// Pictures of Chats and one Chat, with the Menu, a failed link and a message on its way, light and dark, normal and largest text.
final class Finding4ShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "finding4-shots", directoryHint: .isDirectory)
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
        server.on("/v1/chat/completions") { _ in .words("The ferry leaves at 9:15.") }
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": theme, "CABOOSE_SEED_SHELL": "chat4", "CABOOSE_SERVER_URL": server.url, "CABOOSE_LOCK": "none"]
        app.launch()
    }

    private func openChat() {
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Ferry to Example Island'")).firstMatch
        for _ in 0..<8 where !(row.exists && row.isHittable) { app.swipeUp() }
        XCTAssert(row.isHittable)
        row.tap()
        seen("At 9:15 and 16:40.")
    }

    private func tour(_ theme: String, _ size: String) {
        launch(theme, size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        shot("chats-\(theme)-\(size)")
        for _ in 0..<4 { app.swipeUp() }
        shot("chats-end-\(theme)-\(size)")
        openChat()
        shot("chat-\(theme)-\(size)")
        tapFirst(app.buttons["Chat menu"], until: button("Auto mode"))
        shot("chat-menu-\(theme)-\(size)")
    }

    private func offline(_ theme: String, _ size: String) {
        launch(theme, size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        openChat()
        server.sleep(true)
        say("Is the late ferry running?")
        seen("Try again")
        shot("chat-offline-\(theme)-\(size)")
    }

    private func sending(_ theme: String, _ size: String) {
        launch(theme, size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        openChat()
        server.hold("/v1/chat/completions")
        defer { server.release("/v1/chat/completions") }
        say("Is the late ferry running?")
        XCTAssert(app.buttons["Stop"].waitForExistence(timeout: patience))
        shot("chat-sending-\(theme)-\(size)")
    }

    func testLightNormal() { tour("light", "normal") }
    func testDarkNormal() { tour("dark", "normal") }
    func testLightLargest() { tour("light", "largest") }
    func testDarkLargest() { tour("dark", "largest") }
    func testOfflineLightNormal() { offline("light", "normal") }
    func testOfflineDarkLargest() { offline("dark", "largest") }
    func testOfflineLightLargest() { offline("light", "largest") }
    func testOfflineDarkNormal() { offline("dark", "normal") }
    func testSendingLightNormal() { sending("light", "normal") }
    func testSendingDarkLargest() { sending("dark", "largest") }
}
