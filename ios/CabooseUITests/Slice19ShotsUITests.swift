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

    private func launch(_ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        server.models(#"{"object":"list","data":[{"id":"small-9b","object":"model","modality":"text","supported_parameters":["tools"]},{"id":"speaks","object":"model","modality":"speech"}]}"#)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": "folders19", "CABOOSE_SERVER_URL": server.url]
        app.launch()
    }

    private func tour(_ size: String) {
        launch(size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        for _ in 0..<12 where !(button("All folders").exists && button("All folders").isHittable) { app.swipeUp() }
        XCTAssert(button("All folders").waitForExistence(timeout: patience))
        lightAndDark { shot("chats-\($0)-\(size)") }
        for _ in 0..<4 { app.swipeUp() }
        lightAndDark { shot("chats-end-\($0)-\(size)") }
        for _ in 0..<12 where !(button("All folders").exists && button("All folders").isHittable) { app.swipeDown() }
        tap("All folders")
        seen("Needs you")
        lightAndDark { shot("folders-\($0)-\(size)") }
    }

    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
}
