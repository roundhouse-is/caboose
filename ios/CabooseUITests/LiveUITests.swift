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
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        let said = XCTNSPredicateExpectation(predicate: NSPredicate { [unowned self] _, _ in spoken.contains("It has a roof.") }, object: nil)
        // The speech engine of the phone listens and writes the words down.
        _ = XCTWaiter.wait(for: [said], timeout: slowPatience)
        let first = spoken.firstIndex(of: "The platform is long.") ?? 0
        XCTAssertFalse(spoken.isEmpty, "nothing was spoken")
        XCTAssert(spoken.first == "Thought 1 is here." && first < 8, "the voice stopped early: \(spoken)")
        XCTAssertEqual(Array(spoken.dropFirst(first)), ["The platform is long.", "It has a roof."], "the second time it waited")
        app.buttons["End Live"].tap()
        seen("It has a roof.")
        XCTAssertFalse(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Thought'")).firstMatch.exists)
    }
    func testACameraPictureGoesOnceAndLiveGoesOnAway() throws { try look(shot: "") }
    func testTheCameraInTheLargestText() throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        try look(shot: "large-")
    }
    private func look(shot mark: String) throws {
        let wav = URL.temporaryDirectory.appending(path: "look.wav"), picture = URL.temporaryDirectory.appending(path: "look.jpg")
        try Data(count: 100).write(to: wav)
        try UIGraphicsImageRenderer(size: CGSize(width: 600, height: 800)).jpegData(withCompressionQuality: 0.8) { c in
            UIColor.systemTeal.setFill(); c.fill(CGRect(x: 0, y: 0, width: 600, height: 800))
            UIColor.systemBrown.setFill(); c.fill(CGRect(x: 200, y: 500, width: 200, height: 200))
            UIColor.systemGreen.setFill(); c.cgContext.fillEllipse(in: CGRect(x: 130, y: 180, width: 340, height: 340))
        }.write(to: picture)
        server.add(.words("That is a fern in a clay pot."), .words("Water it twice a week."))
        // Some of it is heard before the microphone is muted.
        app.launchEnvironment["CABOOSE_MIC_WAV"] = Array(repeating: wav.path(), count: 5).joined(separator: ":")
        app.launchEnvironment["CABOOSE_CAMERA"] = picture.path()
        open()
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        app.switches["Mute microphone"].tap()
        seen("New chat"); shot(mark + "muted")
        app.switches["Camera"].tap()
        seen("Show Caboose what you see"); shot(mark + "sheet")
        tap("Turn on camera")
        seen("Camera on")
        app.buttons["Look"].tap()
        seen("Picture ready."); shot(mark + "ready")
        // On its side there is little height, and the way out has to stay.
        XCUIDevice.shared.orientation = .landscapeLeft
        turned(wide: true); shot(mark + "side")
        XCTAssert(app.buttons["End Live"].isHittable && app.buttons["Replace"].isHittable && app.switches["Camera"].isHittable)
        XCUIDevice.shared.orientation = .portrait
        turned(wide: false)
        app.switches["Mute microphone"].tap()
        seen("Looked at 1 picture"); shot(mark + "looked")
        XCTAssertEqual(server.chats.filter { $0.body.contains("image_url") }.count, 1)
        // Away: the camera goes off and Live goes on.
        XCUIDevice.shared.press(.home)
        let home = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        XCTAssert(app.wait(for: .runningBackground, timeout: 10) && home.wait(for: .runningForeground, timeout: 10), "the home screen is not there")
        shot(mark + "away")
        XCUIDevice.shared.perform(NSSelectorFromString("pressLockButton"))
        // The Lock Screen shows Live as a card of its own.
        let card = home.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Caboose Live'")).firstMatch
        XCTAssert(card.waitForExistence(timeout: 10), "Live is not on the Lock Screen")
        shot(mark + "locked")
        app.activate()
        seen("On air"); XCTAssertFalse(app.buttons["Camera preview"].exists)
        app.buttons["End Live"].tap()
        seen("With a picture from the camera."); shot(mark + "chat")
    }
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
    /// Until the window has turned.
    private func turned(wide: Bool) {
        let w = app.windows.firstMatch, done = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in (w.frame.width > w.frame.height) == wide }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [done], timeout: 10), .completed, "the window did not turn")
    }
    private var spoken: [String] { server.requests.filter { $0.path == "/v1/audio/speech" }.map(StandIn.input) }
}
