import XCTest

/// Live with a server that has a model that hears and speaks in one session, and with one whose session does not open.
final class RealtimeUITests: ScreenTest {
    func testLiveTalksInOneSession() throws { try talk("") }
    func testLiveTalksInTheLargestText() throws { largest(); try talk("large-") }
    func testLiveTakesTheUsualVoiceWhenTheSessionIsRefused() throws { try refused("") }
    func testTheRefusalInTheLargestText() throws { largest(); try refused("large-") }

    private func largest() { app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"] }

    private func talk(_ mark: String) throws {
        let talks = RealtimeStandIn(.init(heard: "How long is the platform?", answer: "The platform is two hundred meters long, with a roof over the middle.", seconds: 8))
        server.models(RealtimeStandIn.models); server.realtime = talks
        try start()
        seen("Talk 2B")
        said("two hundred meters"); shot(mark + "realtime-speaking")
        XCTAssertFalse(server.paths.contains("/v1/audio/transcriptions"), "the loop ran: \(server.paths)")
        XCTAssert(talks.events.starts(with: ["session.update"]) && talks.events.contains("input_audio_buffer.append"), "\(talks.events)")
        // The simulator has no echo cancelling, so a tap speaks over the answer: the server is told what was heard of it.
        let over = app.buttons["Speak over the answer"]
        XCTAssert(over.waitForExistence(timeout: patience), "no way to speak over the answer")
        over.tap()
        let cut = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in talks.events.contains("conversation.item.truncate") }, object: nil)
        wait(for: [cut], timeout: patience)
        app.buttons["End Live"].tap()
        seen("How long is the platform?"); seen("Spoken answers"); shot(mark + "realtime-chat")
    }

    private func refused(_ mark: String) throws {
        let talks = RealtimeStandIn(refuse: "not_implemented")
        server.models(RealtimeStandIn.models); server.realtime = talks
        // Nobody speaks, so the line stays for the picture. The loop itself is what the other Live tests are about.
        try start(speaks: false)
        seen("did not start"); shot(mark + "realtime-fallback")
        XCTAssertFalse(app.staticTexts["Answered by Talk 2B"].exists)
        // The session is not asked for again.
        XCTAssertEqual(talks.sessions.count, 1)
        app.buttons["End Live"].tap()
    }

    private func start(speaks: Bool = true) throws {
        let wav = URL.temporaryDirectory.appending(path: "realtime.wav")
        try Data(count: 100).write(to: wav)
        app.launchEnvironment["CABOOSE_MIC_WAV"] = speaks ? wav.path() : ""
        open()
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
    }
    /// The caption is in capitals on the screen.
    private func said(_ words: String) {
        let found = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", words)).firstMatch
        XCTAssert(found.waitForExistence(timeout: patience), "\(words) is not on the screen")
    }
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
}
