import XCTest

/// Live with a realtime model found by probing a server whose list states nothing, in four corners.
final class RealtimeProbeShotsUITests: ScreenTest {
    private let models = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text"},{"id":"chat-a","modality":"text"},{"id":"talk-2b","name":"Talk 2B","modality":"text"},{"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}]}"#

    private var shotsFolder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "rt-probe-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
    }
    private func allowMicIfAsked() {
        if app.buttons["Allow"].waitForExistence(timeout: 3) { app.buttons["Allow"].tap() }
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
    }
    private func corner(theme: String, size: String) {
        let talks = RealtimeStandIn(serves: ["talk-2b"])
        let wav = URL.temporaryDirectory.appending(path: "rt-probe-\(theme)-\(size).wav")
        try? Data(count: 100).write(to: wav)
        server.models(models); server.realtime = talks
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()
        if size == "largest" { app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"] }
        open()
        let probed = XCTNSPredicateExpectation(predicate: NSPredicate { [server] _, _ in
            server!.requests.contains { $0.path.hasPrefix("/v1/realtime?model=talk-2b") }
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [probed], timeout: patience), .completed, "the server was not probed")
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        allowMicIfAsked()
        let chip = app.buttons["Voice: Talk anytime, model Talk 2B"]
        XCTAssert(chip.waitForExistence(timeout: patience), "the probed realtime model is not offered")
        let opened = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in talks.sessions.count >= 1 }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [opened], timeout: patience), .completed, "the session was not opened")
        shot("ios-live-probed-\(theme)-\(size)")
        chip.tap()
        seen("How Live talks")
        seen("Found by checking your server.")
        shot("ios-info-probed-\(theme)-\(size)")
        app.terminate()
    }
    func testLightNormal() { corner(theme: "light", size: "normal") }
    func testDarkNormal() { corner(theme: "dark", size: "normal") }
    func testLightLargest() { corner(theme: "light", size: "largest") }
    func testDarkLargest() { corner(theme: "dark", size: "largest") }
}
