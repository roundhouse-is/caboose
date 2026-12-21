import XCTest

/// Live and the hearing settings where Parakeet does not fit and the iPhone's own recognizer is faked: a chat-only server, four corners.
final class SystemEarUITests: ScreenTest {
    private let models = #"{"data":[{"id":"auto","architecture":{"output_modalities":["text"]}}]}"#
    private let words = "How long is the platform?"

    private var shotsFolder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "ear-fallback-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image)
        a.name = name; a.lifetime = .keepAlways
        add(a)
        try? image.pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    private func allowMicIfAsked() {
        if app.buttons["Allow"].waitForExistence(timeout: 3) { app.buttons["Allow"].tap() }
        if question("Allow").waitForExistence(timeout: 3) { allow("Allow") }
    }

    private func launch(theme: String, size: String, mic: String, direct: Bool = true) {
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1",
            "CABOOSE_SERVER_URL": server.url,
            "CABOOSE_SEED_THEME": theme,
            "CABOOSE_FORCE_EAR_UNFIT": "1",
            "CABOOSE_SYSTEM_EAR_WORDS": words,
            "CABOOSE_MIC_WAV": mic,
        ]
        if direct { app.launchEnvironment["CABOOSE_SEED_NAV"] = "live" }
        var args: [String] = []
        if size == "largest" { args += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"] }
        app.launchArguments = args
        app.launch()
    }

    func testLiveHearsOnAChatOnlyServerWithTheSystemRecognizer() throws {
        server.on("/v1/models") { [models] _ in .json(200, models) }
        server.add(.words("It leaves at 14:05."))
        let wav = URL.temporaryDirectory.appending(path: "system-ear.wav")
        try Data(count: 100).write(to: wav)
        launch(theme: "light", size: "normal", mic: wav.path())
        XCTAssert(app.buttons["End Live"].waitForExistence(timeout: patience))
        allowMicIfAsked()
        seen("It leaves at 14:05.")
        XCTAssert(server.chats.last?.body.contains(words) == true)
        XCTAssertFalse(server.paths.contains("/v1/audio/transcriptions"))
        app.buttons["End Live"].tap()
    }

    private func corner(theme: String, size: String) {
        // A server that speaks but does not listen, so Settings has its Voice row: on a server that neither speaks nor listens the row is hidden.
        let speaks = String(models.dropLast(2)) + #",{"id":"voice","architecture":{"output_modalities":["speech"]}}]}"#
        server.on("/v1/models") { _ in .json(200, speaks) }
        launch(theme: theme, size: size, mic: "", direct: false)
        seen("What are we working on?")
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        allowMicIfAsked()
        seen("Your phone's speech recognition (Apple)")
        shot("ios-live-\(theme)-\(size)")
        app.buttons["End Live"].tap()
        openSettings()
        tap("Voice")
        tap("Who listens")
        seen("Your phone's speech recognition (Apple)")
        shot("ios-hearing-\(theme)-\(size)")
    }

    func testLightNormal() { corner(theme: "light", size: "normal") }
    func testDarkNormal() { corner(theme: "dark", size: "normal") }
    func testLightLargest() { corner(theme: "light", size: "largest") }
    func testDarkLargest() { corner(theme: "dark", size: "largest") }
}
