import XCTest

/// Pictures of the hearing states on a server that only chats, light and dark, normal and largest text.
final class EarShotsUITests: ScreenTest {
    private let chatOnly = #"{"object":"list","data":[{"id":"chat-a","type":"chat","modalities":{"input":["text"],"output":["text"]}},{"id":"codex-r","type":"chat","modalities":{"input":["text"],"output":["text"]},"api":{"responses":{}}}]}"#

    func testEarStatesForShots() throws {
        let words = "How long is the platform?"
        server.models(chatOnly)
        server.on("/m/words.txt") { _ in StandIn.Reply(type: "text/plain", pieces: [Data(words.utf8)]) }
        XCUIDevice.shared.appearance = .light
        for size in ["normal", "largest"] {
            try offer(size)
            try failed(size)
            try unfit(size)
        }
    }

    /// Voice in Settings on a server that only chats: the iPhone's own voices and the speed are there.
    func testVoicePageForShots() {
        server.models(chatOnly)
        for size in ["normal", "largest"] {
            launch(size, ["CABOOSE_SERVER_URL": server.url])
            openSettings(); tap("Voice")
            seen("Who listens")
            lightAndDark { shot("ios-voice-\($0)-\(size)") }
            reveal(element(containing: "has no voice for that."))
            lightAndDark { shot("ios-voice-\($0)-\(size)-end") }
        }
    }

    private func launch(_ size: String, _ env: [String: String]) {
        app.terminate()
        app.launchArguments = textSize(size)
        var all = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light", "CABOOSE_CHAT_MODEL": "codex-r", "CABOOSE_EAR_GB": "8"]
        for (k, v) in env { all[k] = v }
        app.launchEnvironment = all
        app.launch()
        seen("What are we working on?")
    }

    private func offer(_ size: String) throws {
        launch(size, ["CABOOSE_SERVER_URL": server.url])
        XCTAssert(app.buttons["Live"].exists, "Live is not offered")
        tapFirst(app.buttons["Live"], until: button("Download"))
        seen("How should Caboose listen?"); seen("127.0.0.1 cannot listen.")
        reveal(button("Download"))
        lightAndDark { shot("ios-ear-offer-\($0)-\(size)") }
    }

    private func failed(_ size: String) throws {
        launch(size, ["CABOOSE_SERVER_URL": server.url, "CABOOSE_EAR_URL": "\(server.url)/m/", "CABOOSE_EAR_START_FAIL": "1"])
        tapFirst(app.buttons["Live"], until: button("Download"))
        tap("Download")
        let note = element(containing: "This iPhone could not listen. Delete the download and download it again.")
        XCTAssert(note.waitForExistence(timeout: patience))
        XCTAssert(button("Delete download").waitForExistence(timeout: patience))
        reveal(note)
        lightAndDark { shot("ios-ear-failed-\($0)-\(size)") }
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func reveal(_ e: XCUIElement) {
        for _ in 0..<12 {
            if e.exists, e.isHittable, e.frame.minY > 140, e.frame.maxY < app.frame.height - 120 { return }
            app.swipeUp()
        }
    }

    private func unfit(_ size: String) throws {
        // A server that speaks and does not listen.
        server.models(String(chatOnly.dropLast(2)) + #",{"id":"voice","architecture":{"output_modalities":["speech"]}}]}"#)
        defer { server.models(chatOnly) }
        launch(size, ["CABOOSE_SERVER_URL": server.url, "CABOOSE_EAR_GB": "4", "CABOOSE_SYSTEM_EAR_NONE": "1"])
        XCTAssertFalse(app.buttons["Live"].exists, "Live is shown when nothing can hear")
        openSettings(); tap("Voice"); tap("Who listens")
        seen("This iPhone has too little memory to listen by itself. That needs 6 GB. Use a server that can listen.")
        XCTAssertFalse(button("Download").exists || button("Start it").exists, "a download that can only fail")
        lightAndDark { shot("ios-ear-unfit-\($0)-\(size)") }
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        if let dir = ProcessInfo.processInfo.environment["SHOTS_DIR"] {
            let url = URL(filePath: dir, directoryHint: .isDirectory)
            try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            try? image.pngRepresentation.write(to: url.appending(path: "\(name).png"))
        }
    }
}
