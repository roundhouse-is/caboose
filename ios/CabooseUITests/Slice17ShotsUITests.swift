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

    private func launch(_ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        server.models(#"{"object":"list","data":[{"id":"small-9b","object":"model","modality":"text","supported_parameters":["tools"]},{"id":"speaks","object":"model","modality":"speech"}]}"#)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": "settings17", "CABOOSE_SERVER_URL": server.url, "CABOOSE_LOCK": "none"]
        app.launch()
    }

    private func back() {
        let b = app.buttons["BackButton"].firstMatch
        if b.exists && b.isHittable { b.tap() } else { app.navigationBars.buttons.element(boundBy: 0).tap() }
    }

    private func tour(_ size: String) {
        launch(size)
        openSettings()
        seen("Server"); seen("Connections"); seen("What Caboose may do")
        lightAndDark { shot("settings-\($0)-\(size)") }
        tap("Connections")
        XCTAssert(app.navigationBars["Connections"].waitForExistence(timeout: patience))
        seen("Built in")
        RunLoop.current.run(until: .now + 0.4)
        lightAndDark { shot("connections-\($0)-\(size)") }
        for _ in 0..<5 { app.swipeUp() }
        lightAndDark { shot("connections-end-\($0)-\(size)") }
        back()
        tap("What Caboose may do")
        seen("Auto mode")
        lightAndDark { shot("may-do-\($0)-\(size)") }
        back()
        tap("More")
        seen("Skills")
        lightAndDark { shot("more-\($0)-\(size)") }
        back()
        tap("Server")
        seen("Models")
        lightAndDark { shot("server-\($0)-\(size)") }
        for _ in 0..<5 { app.swipeUp() }
        lightAndDark { shot("server-end-\($0)-\(size)") }
    }

    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
}
