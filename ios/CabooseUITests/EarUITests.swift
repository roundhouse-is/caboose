import XCTest

/// Live on a server that cannot listen, with one small file in the place of the speech model.
final class EarUITests: ScreenTest {
    func testLiveOffersTheDownloadAndThenListens() throws {
        let wav = URL.temporaryDirectory.appending(path: "ear.wav"), words = "How long is the platform?"
        try Data(count: 3_300).write(to: wav)
        server.on("/v1/models") { _ in .json(200, #"{"data":[{"id":"auto","architecture":{"output_modalities":["text"]}},{"id":"voice","architecture":{"output_modalities":["speech"]}}]}"#) }
        server.on("/m/words.txt") { _ in StandIn.Reply(type: "text/plain", pieces: [Data(words.utf8)]) }
        server.add(.words("It is long."))
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()
        app.launchEnvironment["CABOOSE_EAR_URL"] = "\(server.url)/m/"
        open()
        tapFirst(app.buttons["Live"], until: button("Download"))
        seen("How should Caboose listen?"); seen("Your server cannot listen.")
        XCTAssert(button("Add a voice service").exists && button("Download").exists, "both ways, and neither has begun")
        shot("offer")
        XCTAssertFalse(server.paths.contains("/m/words.txt"), "nothing without a tap")
        tap("Download")
        XCTAssert(app.buttons["Start talking"].waitForExistence(timeout: patience))
        shot("ready")
        app.buttons["Start talking"].tap()
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        seen("It is long."); shot("live")
        XCTAssert(server.chats.last?.body.contains(words) == true && !server.paths.contains("/v1/audio/transcriptions"))
        app.buttons["End Live"].tap()
        openSettings(); tap("Who listens")
        seen("Your voice stays here."); shot("settings")
        app.buttons["Delete the download for listening"].tap()
        XCTAssert(button("Download").waitForExistence(timeout: patience))
        shot("settings-offer")
        app.navigationBars["Who listens"].buttons.firstMatch.tap(); tap("Credits")
        seen("Parakeet TDT 0.6B v3 by NVIDIA"); shot("credits")
    }
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
}
