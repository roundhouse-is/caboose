import XCTest

/// Live with a server that has a model that hears and speaks in one session, and with one whose session does not open.
final class RealtimeUITests: ScreenTest {
    func testLiveTalksInOneSession() throws { try talk("") }
    func testLiveTalksInTheLargestText() throws { largest(); try talk("large-") }
    func testLiveHidesACallWrittenIntoTheWords() throws { try written("") }
    func testTheWrittenCallInTheLargestText() throws { largest(); try written("large-") }
    func testLiveTakesTheUsualVoiceWhenTheSessionIsRefused() throws { try refused("") }
    func testTheRefusalInTheLargestText() throws { largest(); try refused("large-") }
    func testALongAnswerInTheLargestTextStaysAboveTheButtons() throws { largest(); try long("large-") }
    func testTheWayToTalkIsChosenInASheet() throws { try choose("") }
    func testTheWayToTalkInTheLargestText() throws { largest(); try choose("large-") }

    private func largest() { app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"] }

    private func talk(_ mark: String) throws {
        let talks = RealtimeStandIn(.init(heard: "How long is the platform?", answer: "The platform is two hundred meters long, with a roof over the middle.", seconds: 8))
        server.models(RealtimeStandIn.models); server.realtime = talks
        try start()
        XCTAssert(app.buttons["Voice: Talk anytime, model Talk 2B"].waitForExistence(timeout: patience), "the chip does not say how Live talks")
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
        seen("How long is the platform?"); shot(mark + "realtime-chat")
    }

    /// A model whose name ends in details, that writes a call into what it says, on a server that waits to be asked for each answer and
    /// writes down what the person said only after the answer.
    private func written(_ mark: String) throws {
        let name = "Talk 2B (Test GPU, Vulkan backend)"
        let talks = RealtimeStandIn(.init(heard: "Do you know my sister Ilsvarg?", answer: "<tool_call>\n<function=memory_search>\n<parameter=query>\nIlsvarg\n</parameter>\n</function>\n</tool_call>Let me look in what I remember.",
                                          seconds: 6, late: true, then: "Nothing about Ilsvarg is remembered yet."), waits: true)
        server.models(RealtimeStandIn.models.replacingOccurrences(of: #""name":"Talk 2B""#, with: #""name":"\#(name)""#)); server.realtime = talks
        try start()
        said("look in what I remember")
        // The screen says how Live talks, and a screen reader hears the whole name of the model too.
        XCTAssert(app.buttons["Voice: Talk anytime, model \(name)"].exists, "the whole name is not read out")
        noMarkup(); shot(mark + "realtime-written-live")
        said("Nothing about Ilsvarg")
        // The whole answer is heard before End, so the chat keeps all of it.
        said("Listening")
        XCTAssert(talks.sessions.first?.contains(#""silence_duration_ms":500"#) == true, "\(talks.sessions)")
        // The call was only written, so the server gets no call item for it: what it came to goes back as text, and the model goes on.
        XCTAssert(talks.created.contains { $0.contains("this is what ask found") }, "the result of the written call did not go back as text: \(talks.created)")
        XCTAssertFalse(talks.created.contains { $0.contains(#""type":"function_call""#) }, "a call that was only written went back as a call item")
        app.buttons["End Live"].tap()
        // Written down after the answer was saved, and kept in its place.
        seen("Do you know my sister Ilsvarg?"); noMarkup(); shot(mark + "realtime-written-chat")
    }
    private func noMarkup() {
        for tag in ["tool_call", "<function=", "parameter="] {
            XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", tag)).firstMatch.exists, "\(tag) is on the screen")
        }
    }

    private func refused(_ mark: String) throws {
        let talks = RealtimeStandIn(refuse: "not_implemented")
        server.models(RealtimeStandIn.models); server.realtime = talks
        // Nobody speaks, so the line stays for the picture. The loop itself is what the other Live tests are about.
        try start(speaks: false)
        seen("did not start"); shot(mark + "realtime-fallback")
        // Only one way runs now, so there is nothing to choose.
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Voice:'")).firstMatch.exists)
        // The session is not asked for again.
        XCTAssertEqual(talks.sessions.count, 1)
        app.buttons["End Live"].tap()
    }

    /// The caption of a long answer in the largest text scrolls with the newest words, above the buttons and never under them.
    private func long(_ mark: String) throws {
        let answer = "Tomorrow in Berlin is expected to be mostly sunny with a high of three degrees. The rest of the week turns grey, with rain on Thursday and Friday, and the wind comes from the west at the weekend, so take a coat when you go to the station."
        let talks = RealtimeStandIn(.init(heard: "What is the weather this week?", answer: answer, seconds: 12))
        server.models(RealtimeStandIn.models); server.realtime = talks
        try start()
        said("go to the station")
        let last = app.staticTexts.matching(NSPredicate(format: "label CONTAINS[c] %@", "go to the station")).firstMatch, end = app.buttons["End Live"]
        XCTAssert(last.isHittable, "the newest words are not on the screen")
        XCTAssertLessThanOrEqual(last.frame.maxY, end.frame.minY, "the caption runs under the buttons")
        shot(mark + "long-answer")
        end.tap()
    }

    /// The chip opens the two ways. One at a time moves the same Live to the loop at once, and the choice is kept for the next Live.
    private func choose(_ mark: String) throws {
        let talks = RealtimeStandIn(.init(heard: "How long is the platform?", answer: "The platform is two hundred meters long, with a roof over the middle.", seconds: 8))
        server.models(RealtimeStandIn.models); server.realtime = talks
        try start(speaks: false)
        let chip = app.buttons["Voice: Talk anytime, model Talk 2B"]
        XCTAssert(chip.waitForExistence(timeout: patience), "no chip"); shot(mark + "choice-anytime")
        chip.tap()
        let turns = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'One at a time'")).firstMatch
        XCTAssert(turns.waitForExistence(timeout: patience), "no sheet"); seen("How Live talks"); shot(mark + "choice-sheet")
        turns.tap()
        seen("Now one at a time.")
        let turnsChip = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Voice: One at a time'")).firstMatch
        XCTAssert(turnsChip.waitForExistence(timeout: patience), "the chip did not move"); shot(mark + "choice-turns")
        app.buttons["End Live"].tap()
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        XCTAssert(turnsChip.waitForExistence(timeout: patience), "the choice was not kept")
        XCTAssertEqual(talks.sessions.count, 1, "a kept One at a time opened a session")
        app.buttons["End Live"].tap()
    }

    private func start(speaks: Bool = true) throws {
        let wav = URL.temporaryDirectory.appending(path: "realtime.wav")
        try Data(count: 100).write(to: wav)
        app.launchEnvironment["CABOOSE_MIC_WAV"] = speaks ? wav.path() : ""
        // After the reset the app says why it needs the microphone, and then iOS asks, on every simulator alike.
        app.resetAuthorizationStatus(for: .microphone)
        open()
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        tapFirst(app.buttons["Allow"].firstMatch, until: question("Allow"))
        allow("Allow")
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
