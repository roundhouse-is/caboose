import XCTest

/// The Did not run row after two same-sign trips, with Try again and Ask another model, in light and dark, normal and largest text.
final class SlashGuardUITests: ScreenTest {
    private var folder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "slash-guard-iphone-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func launch(_ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_SLASH": "row", "CABOOSE_SEED_THEME": "light",
        ]
        app.launch()
    }

    private func run(_ size: String) {
        launch(size)
        seen("Where is the kettle?")
        seen("Did not run")
        seen("The model on the server sent only the same sign, again and again. Try again, or pick another model.")
        seen("Try again")
        seen("Ask another model")
        XCTAssertFalse(app.buttons["Go on"].exists, "the row has no Go on")
        lightAndDark { look in
            screenAtRest()
            let name = "iphone-did-not-run-\(look)-\(size)"
            let image = XCUIScreen.main.screenshot()
            let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
            try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
        }
    }

    func testNormal() { run("normal") }
    func testLargest() { run("largest") }
}
