import XCTest

/// Voice in Settings: what Live talks with, and what reads aloud, with a chat server alone, with a second one that talks and has
/// voices, once that one speaks, once its model is gone, and where Live goes one at a time.
final class VoicePageShotsUITests: ScreenTest {
    private let chats = #"{"object":"list","data":[{"id":"chat-a","type":"chat","modalities":{"input":["text"],"output":["text"]}}]}"#
    private let talks = #"{"object":"list","data":[{"id":"talk-2b","name":"Talk 2B","type":"chat","modalities":{"input":["text"],"output":["text"]}}]}"#

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot(), folder = URL.documentsDirectory.appending(path: "voice-page-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
    }
    private func page(_ state: String, _ size: String) {
        app.swipeDown(); lightAndDark { shot("ios-voice-\(state)-\($0)-\(size)") }
        app.swipeUp(); lightAndDark { shot("ios-voice-\(state)-\($0)-\(size)-end") }
    }

    private func pictures(_ size: String) throws {
        let home = try StandIn(models: talks)
        home.realtime = RealtimeStandIn(serves: ["talk-2b"])
        home.on("/props") { _ in .json(200, #"{"voices":["female","male"]}"#) }
        server.models(chats)
        app.launchArguments += textSize(size)
        open()
        openSettings(); tap("Voice"); page("one", size)
        app.buttons["BackButton"].firstMatch.tap()
        tap("Server"); tap("Add a server"); tap("Type an address")
        tapFirst(app.textFields["Server address"], until: app.keyboards.firstMatch)
        write(home.url); tap("Connect"); seen("Connected"); tap("Continue")
        XCTAssert(button("Live voice").waitForExistence(timeout: patience), "live voice is not offered")
        lightAndDark { shot("ios-voice-add-\($0)-\(size)") }
        app.swipeUp(); lightAndDark { shot("ios-voice-add-\($0)-\(size)-end") }
        tap("Add 127")
        XCTAssert(app.navigationBars["Server"].waitForExistence(timeout: patience))
        app.buttons["BackButton"].firstMatch.tap()
        tap("Voice"); page("two", size)

        // A person picks its voice.
        app.swipeDown(); tap("Who speaks"); tap("127")
        XCTAssert(button("Who speaks, 127").waitForExistence(timeout: patience), "the server does not speak")
        page("speaks", size)

        // Its model is not there any more when the app starts again.
        home.models(chats.replacingOccurrences(of: "chat-a", with: "chat-b")); home.realtime = nil
        app.terminate(); app.launchEnvironment["CABOOSE_FRESH"] = nil; open()
        openSettings(); tap("Voice")
        XCTAssert(button("Who speaks, This iPhone").waitForExistence(timeout: patience) || app.staticTexts["This iPhone"].waitForExistence(timeout: patience), "the iPhone does not speak")
        page("gone", size)
    }

    /// One at a time was chosen in Live.
    private func turns(_ size: String) throws {
        server.models(RealtimeStandIn.models); server.realtime = RealtimeStandIn(serves: ["talk-2b"])
        app.launchArguments += textSize(size); app.launchEnvironment["CABOOSE_MIC_WAV"] = ""
        open()
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        tap("Voice: Talk anytime"); tap("One at a time")
        let chip = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Voice: One at a time'")).firstMatch
        XCTAssert(chip.waitForExistence(timeout: patience), "the choice was not taken")
        app.buttons["End Live"].tap()
        openSettings(); tap("Voice"); seen("You chose One at a time in Live"); page("turns", size)
    }

    func testNormal() throws { try pictures("normal") }
    func testLargest() throws { try pictures("largest") }
    func testTurnsNormal() throws { try turns("normal") }
    func testTurnsLargest() throws { try turns("largest") }
}
