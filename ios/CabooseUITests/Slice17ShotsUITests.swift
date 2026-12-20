import XCTest

/// Pictures of Settings, its pages and More, light and dark, normal and largest text.
final class Slice17ShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "slice17-shots", directoryHint: .isDirectory)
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
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": theme, "CABOOSE_SEED_SHELL": "settings17", "CABOOSE_SERVER_URL": server.url, "CABOOSE_LOCK": "none"]
        app.launch()
    }

    private func back() {
        let b = app.buttons["BackButton"].firstMatch
        if b.exists && b.isHittable { b.tap() } else { app.navigationBars.buttons.element(boundBy: 0).tap() }
    }

    private func tour(_ theme: String, _ size: String) {
        launch(theme, size)
        openSettings()
        seen("Server"); seen("Connections"); seen("What Caboose may do")
        shot("settings-\(theme)-\(size)")
        tap("Connections")
        XCTAssert(app.navigationBars["Connections"].waitForExistence(timeout: patience))
        seen("Built in")
        RunLoop.current.run(until: .now + 0.4)
        shot("connections-\(theme)-\(size)")
        for _ in 0..<5 { app.swipeUp() }
        shot("connections-end-\(theme)-\(size)")
        back()
        tap("What Caboose may do")
        seen("Auto mode")
        shot("may-do-\(theme)-\(size)")
        back()
        tap("More")
        seen("Skills")
        shot("more-\(theme)-\(size)")
        back()
        tap("Server")
        seen("Models")
        shot("server-\(theme)-\(size)")
        for _ in 0..<5 { app.swipeUp() }
        shot("server-end-\(theme)-\(size)")
    }

    func testLightNormal() { tour("light", "normal") }
    func testDarkNormal() { tour("dark", "normal") }
    func testLightLargest() { tour("light", "largest") }
    func testDarkLargest() { tour("dark", "largest") }
}
