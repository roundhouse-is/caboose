import XCTest

/// Live on a server that cannot listen, with one small file in the place of the speech model.
final class EarUITests: ScreenTest {
    private let chatOnly = #"{"object":"list","data":[{"id":"chat-a","type":"chat","modalities":{"input":["text"],"output":["text"]}},{"id":"codex-r","type":"chat","modalities":{"input":["text"],"output":["text"]},"api":{"responses":{}}}]}"#

    func testLiveOffersTheDownloadAndThenListens() throws {
        let wav = try clip(), words = "How long is the platform?"
        server.on("/v1/models") { _ in .json(200, #"{"data":[{"id":"auto","architecture":{"output_modalities":["text"]}},{"id":"voice","architecture":{"output_modalities":["speech"]}}]}"#) }
        server.on("/m/words.txt") { _ in StandIn.Reply(type: "text/plain", pieces: [Data(words.utf8)]) }
        server.add(.words("It is long."))
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()
        app.launchEnvironment["CABOOSE_EAR_URL"] = "\(server.url)/m/"
        app.launchEnvironment["CABOOSE_EAR_GB"] = "8"
        open()
        tapFirst(app.buttons["Live"], until: button("Download"))
        seen("How should Caboose listen?"); seen("127.0.0.1 cannot listen.")
        XCTAssert(button("Add a voice service").exists && button("Download").exists, "both ways, and neither has begun")
        shot("offer")
        XCTAssertFalse(server.paths.contains("/m/words.txt"), "nothing without a tap")
        tap("Download")
        XCTAssert(app.buttons["Start talking"].waitForExistence(timeout: patience))
        shot("ready")
        app.buttons["Start talking"].tap()
        allowMicrophone()
        seen("It is long."); shot("live")
        XCTAssert(server.chats.last?.body.contains(words) == true && !server.paths.contains("/v1/audio/transcriptions"))
        app.buttons["End Live"].tap()
        openSettings(); tap("Voice"); tap("Who listens")
        seen("Your voice stays here."); shot("settings")
        app.buttons["Delete the download for listening"].tap()
        XCTAssert(button("Download").waitForExistence(timeout: patience))
        shot("settings-offer")
        // Credits are under More, About, since Settings has its eight rows.
        app.navigationBars["Who listens"].buttons.firstMatch.tap()
        app.navigationBars["Voice"].buttons["BackButton"].tap()
        // The row of Settings, not "More for" of the chat behind the sheet.
        let more = app.buttons.matching(NSPredicate(format: "label == 'More' OR label BEGINSWITH 'More,'")).firstMatch
        XCTAssert(more.waitForExistence(timeout: patience), "Settings has its More row")
        more.tap(); tap("About"); tap("Credits")
        seen("Parakeet TDT 0.6B v3 by NVIDIA"); shot("credits")
    }

    func testLiveOnAChatOnlyServerHearsAnswersAndThePhoneSpeaks() throws { try liveOnAChatOnlyServer("chat-a", route: "/v1/chat/completions") }
    func testLiveOnAResponsesOnlyModelHearsAnswersAndThePhoneSpeaks() throws { try liveOnAChatOnlyServer("codex-r", route: "/v1/responses") }

    private func liveOnAChatOnlyServer(_ model: String, route: String) throws {
        let wav = try clip(), words = "How long is the platform?", answer = "The platform is long and it has a roof over the middle."
        server.models(chatOnly)
        server.on("/m/words.txt") { _ in StandIn.Reply(type: "text/plain", pieces: [Data(words.utf8)]) }
        server.on("/v1/chat/completions") { _ in .words(answer) }
        server.on("/v1/responses") { _ in StandIn.Reply(pieces: [
            StandIn.Reply.event(#"{"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":"The platform is long "}"#),
            StandIn.Reply.event(#"{"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":"and it has a roof over the middle."}"#),
            StandIn.Reply.event(#"{"type":"response.completed","response":{"model":"codex-r","usage":{"input_tokens":12,"output_tokens":9}}}"#),
        ]) }
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()
        app.launchEnvironment["CABOOSE_EAR_URL"] = "\(server.url)/m/"
        app.launchEnvironment["CABOOSE_EAR_GB"] = "8"
        app.launchEnvironment["CABOOSE_CHAT_MODEL"] = model
        open()
        XCTAssert(app.buttons["Live"].exists, "Live is offered on a server that only chats")
        tapFirst(app.buttons["Live"], until: button("Download"))
        seen("How should Caboose listen?"); seen("127.0.0.1 cannot listen.")
        XCTAssert(button("Add a voice service").exists && button("Download").exists, "both ways, and neither has begun")
        XCTAssertFalse(server.paths.contains("/m/words.txt"), "nothing without a tap")
        tap("Download")
        XCTAssert(app.buttons["Start talking"].waitForExistence(timeout: patience))
        XCTAssert(server.paths.contains("/m/words.txt"))
        app.buttons["Start talking"].tap()
        waitForSpeaking()
        seen(answer); shot("chat-only-\(model)")
        XCTAssertFalse(app.staticTexts.containing(NSPredicate(format: "label CONTAINS[c] 'could not'")).firstMatch.exists)
        app.buttons["End Live"].tap()
        seen(words); seen(answer)
        XCTAssert(server.paths.contains(route), "the model was not asked on \(route): \(server.paths)")
        XCTAssertFalse(server.paths.contains(route == "/v1/responses" ? "/v1/chat/completions" : "/v1/responses"))
        XCTAssertFalse(server.paths.contains("/v1/audio/speech"), "the phone speaks, not the server")
        XCTAssertFalse(server.paths.contains("/v1/audio/transcriptions"), "the phone hears, not the server")
        XCTAssert(server.requests.first { $0.path == route }?.body.contains(words) == true)
    }

    func testADownloadThatCannotStartOffersDeleteNotAnotherDownload() throws {
        let wav = try clip(), words = "How long is the platform?"
        server.models(chatOnly)
        server.on("/m/words.txt") { _ in StandIn.Reply(type: "text/plain", pieces: [Data(words.utf8)]) }
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()
        app.launchEnvironment["CABOOSE_EAR_URL"] = "\(server.url)/m/"
        app.launchEnvironment["CABOOSE_EAR_START_FAIL"] = "1"
        app.launchEnvironment["CABOOSE_EAR_GB"] = "8"
        app.launchEnvironment["CABOOSE_CHAT_MODEL"] = "codex-r"
        open()
        tapFirst(app.buttons["Live"], until: button("Download"))
        tap("Download")
        seen("This iPhone could not listen. Delete the download and download it again.")
        XCTAssert(button("Delete download").waitForExistence(timeout: patience))
        XCTAssertFalse(button("Start talking").exists || button("Start it").exists || button("Download").exists, "a retry that can only fail")
        button("Delete download").tap()
        XCTAssert(button("Download").waitForExistence(timeout: patience))
        XCTAssertFalse(server.paths.contains("/v1/audio/transcriptions"))
    }

    func testBelowTheMemoryLimitHidesLiveAndSaysWhatToDo() throws {
        // A server that speaks, so Settings has its Voice row: on a server that neither speaks nor listens the row is hidden.
        server.models(String(chatOnly.dropLast(2)) + #",{"id":"voice","architecture":{"output_modalities":["speech"]}}]}"#)
        app.launchEnvironment["CABOOSE_EAR_GB"] = "4"
        app.launchEnvironment["CABOOSE_SYSTEM_EAR_NONE"] = "1"
        app.launchEnvironment["CABOOSE_CHAT_MODEL"] = "codex-r"
        open()
        XCTAssertFalse(app.buttons["Live"].exists, "Live is hidden when nothing can hear")
        openSettings(); tap("Voice"); tap("Who listens")
        seen("This iPhone has too little memory to listen by itself. That needs 6 GB. Use a server that can listen.")
        XCTAssertFalse(button("Download").exists || button("Start it").exists, "a download that can only fail")
    }

    /// The 16 kHz mono clip made with the phone's own voice saying "How long is the platform?".
    private func clip() throws -> URL {
        try XCTUnwrap(Bundle(for: Self.self).url(forResource: "live-clip", withExtension: "wav"), "live-clip.wav is not in the test bundle")
    }

    private func allowMicrophone() {
        let our = app.buttons["Allow"].firstMatch
        if our.waitForExistence(timeout: 3) { our.tap() }
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
    }

    /// Answers our question or the system's if they come, and returns when the phone's voice is speaking. A short answer can be spoken
    /// while a test that waits for a permission that is never asked looks on.
    private func waitForSpeaking() {
        let speaking = app.staticTexts["Speaking"].firstMatch
        let end = Date.now + patience
        while Date.now < end {
            if speaking.exists { return }
            let our = app.buttons["Allow"].firstMatch
            if our.exists, our.isHittable { our.tap(); _ = our.waitForNonExistence(timeout: 2); continue }
            let sys = question("Allow")
            if sys.exists { sys.tap(); _ = sys.waitForNonExistence(timeout: 2); continue }
            if speaking.waitForExistence(timeout: 0.5) { return }
        }
        XCTFail("the phone's voice did not start")
    }

    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
}
