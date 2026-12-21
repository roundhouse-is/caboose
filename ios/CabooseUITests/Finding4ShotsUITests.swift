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

    private func launch(_ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        server.models(#"{"object":"list","data":[{"id":"small-9b","object":"model","modality":"text","supported_parameters":["tools"]},{"id":"speaks","object":"model","modality":"speech"}]}"#)
        server.on("/v1/chat/completions") { _ in .words("The ferry leaves at 9:15.") }
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": "chat4", "CABOOSE_SERVER_URL": server.url, "CABOOSE_LOCK": "none"]
        app.launch()
    }

    private func openChat() {
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Ferry to Example Island'")).firstMatch
        for _ in 0..<8 where !(row.exists && row.isHittable) { app.swipeUp() }
        XCTAssert(row.isHittable)
        row.tap()
        seen("At 9:15 and 16:40.")
    }

    private func tour(_ size: String) {
        launch(size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        lightAndDark { shot("chats-\($0)-\(size)") }
        for _ in 0..<4 { app.swipeUp() }
        lightAndDark { shot("chats-end-\($0)-\(size)") }
        openChat()
        lightAndDark { shot("chat-\($0)-\(size)") }
        tapFirst(app.buttons["Chat menu"], until: button("Auto mode"))
        lightAndDark { shot("chat-menu-\($0)-\(size)") }
    }

    private func offline(_ size: String) {
        launch(size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        openChat()
        server.sleep(true)
        say("Is the late ferry running?")
        seen("Try again")
        lightAndDark { shot("chat-offline-\($0)-\(size)") }
    }

    private func sending(_ size: String) {
        launch(size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        openChat()
        server.hold("/v1/chat/completions")
        defer { server.release("/v1/chat/completions") }
        say("Is the late ferry running?")
        XCTAssert(app.buttons["Stop"].waitForExistence(timeout: patience))
        lightAndDark { shot("chat-sending-\($0)-\(size)") }
    }

    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
    func testOfflineNormal() { offline("normal") }
    func testOfflineLargest() { offline("largest") }
    func testSendingNormal() { sending("normal") }
    func testSendingLargest() { sending("largest") }
}
