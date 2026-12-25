import XCTest

/// Live on a server that cannot listen, with one small file in the place of the speech model.
final class EarUITests: ScreenTest {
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
        seen("How should Caboose listen?")
        XCTAssert(button("Add a voice service").exists && button("Download").exists, "both ways, and neither has begun")
        shot("offer")
        tap("Download")
        XCTAssert(app.buttons["Start talking"].waitForExistence(timeout: patience))
        shot("ready")
        app.buttons["Start talking"].tap()
        allowMicrophone()
        seen("It is long."); shot("live")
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

    /// On a server that only chats, Voice in Settings has the iPhone's own voices, the speed, and the Delete of the download that listens.
    func testVoiceInSettingsOnAServerThatOnlyChats() throws {
        server.on("/v1/models") { _ in .json(200, #"{"data":[{"id":"auto","architecture":{"output_modalities":["text"]}}]}"#) }
        server.on("/m/words.txt") { _ in StandIn.Reply(type: "text/plain", pieces: [Data("How long is the platform?".utf8)]) }
        app.launchEnvironment["CABOOSE_EAR_URL"] = "\(server.url)/m/"
        app.launchEnvironment["CABOOSE_EAR_GB"] = "8"
        open()
        openSettings(); tap("Voice")
        seen("Who speaks"); seen("This iPhone"); seen("Speed"); seen("has no voice for that.")
        tap("Who listens"); tap("Download")
        seen("Your voice stays here.")
        let delete = app.buttons["Delete the download for listening"]
        XCTAssert(delete.waitForExistence(timeout: patience), "a working download can be deleted")
        delete.tap()
        XCTAssert(button("Download").waitForExistence(timeout: patience))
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

    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
}
