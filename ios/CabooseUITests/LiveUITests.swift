import XCTest

/// Live with a model that writes its thinking as if it were an answer.
final class LiveUITests: ScreenTest {
    func testLiveStopsAtThinkingAndSaysTheAnswer() throws {
        let wav = URL.temporaryDirectory.appending(path: "voice.wav")
        try Data(count: 100).write(to: wav)
        let thinking = (1...8).map { "Thought \($0) is here. " } + ["So reply.\n", "</think>", "\n\n"]
        server.add(.tokens(thinking + ["The platform ", "is long."], gap: 0.15), .tokens(thinking + ["It has ", "a roof."], gap: 0.05))
        app.launchEnvironment["CABOOSE_MIC_WAV"] = "\(wav.path()):\(wav.path())"
        open()
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"].firstMatch
        if allow.waitForExistence(timeout: 5) { allow.tap() }
        for _ in 0..<60 where !spoken.contains("It has a roof.") { Thread.sleep(forTimeInterval: 0.5) }
        let first = spoken.firstIndex(of: "The platform is long.") ?? 0
        XCTAssertFalse(spoken.isEmpty, "nothing was spoken")
        XCTAssert(spoken.first == "Thought 1 is here." && first < 8, "the voice stopped early: \(spoken)")
        XCTAssertEqual(Array(spoken.dropFirst(first)), ["The platform is long.", "It has a roof."], "the second time it waited")
        app.buttons["End Live"].tap()
        seen("It has a roof.")
        XCTAssertFalse(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Thought'")).firstMatch.exists)
    }
    private var spoken: [String] { server.requests.filter { $0.path == "/v1/audio/speech" }.map(StandIn.input) }
}
