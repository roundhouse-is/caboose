import XCTest

/// UI tests and screenshots for picking Live's Talk anytime (realtime) voice model in Settings > Models and in How Live talks.
final class LiveVoicePickShotsUITests: ScreenTest {
    private let statedModels = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text"},{"id":"chat-a","modality":"text"},{"id":"realtime-fake","name":"Realtime Fake","modality":"text"},{"id":"lfm3-audio-2b","name":"LFM3 Audio 2B","modality":"text","roundhouse":{"caps":{"realtime":true,"audio_in":true,"audio_out":true}}},{"id":"talk-2b","name":"Talk 2B","modality":"text","roundhouse":{"caps":{"realtime":true,"audio_in":true,"audio_out":true}}},{"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}]}"#
    private let unstatedModels = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text"},{"id":"chat-a","modality":"text"},{"id":"talk-2b","name":"Talk 2B","modality":"text"},{"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}]}"#

    private var shotsFolder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "live-pick-shots", directoryHint: .isDirectory)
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

    private func back() {
        let b = app.buttons["BackButton"].firstMatch
        if b.exists && b.isHittable {
            b.tap()
        } else {
            app.navigationBars.buttons.firstMatch.tap()
        }
    }

    private func openServerModels() {
        if !app.buttons["Settings"].firstMatch.waitForExistence(timeout: 3) {
            back()
        }
        let settingsBtn = app.buttons["Settings"].firstMatch
        XCTAssert(settingsBtn.waitForExistence(timeout: patience), "Settings button not found")
        settingsBtn.tap()
        let serverRow = app.cells.containing(.staticText, identifier: "Server").firstMatch
        XCTAssert(serverRow.waitForExistence(timeout: patience), "Server row not found")
        serverRow.tap()
        XCTAssert(app.navigationBars["Server"].waitForExistence(timeout: patience), "Server screen not shown")
    }

    private func scrollTo(_ element: XCUIElement) {
        for _ in 0..<8 {
            if element.exists && element.isHittable { return }
            app.swipeUp()
        }
    }

    private func corner(theme: String, size: String) {
        let talks = RealtimeStandIn(serves: ["lfm3-audio-2b", "talk-2b"])
        let wav = URL.temporaryDirectory.appending(path: "live-pick-\(theme)-\(size).wav")
        try? Data(count: 100).write(to: wav)
        server.models(statedModels); server.realtime = talks
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()
        if size == "largest" { app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"] }
        open()

        openServerModels()
        let ttsRow = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Text to speech'")).firstMatch
        let liveRow = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Live voice'")).firstMatch
        scrollTo(liveRow)
        XCTAssert(liveRow.waitForExistence(timeout: patience), "Live voice row missing")
        XCTAssert(liveRow.label.contains("Chosen by Caboose"), "default should be Chosen by Caboose, got: \(liveRow.label)")
        if ttsRow.exists { XCTAssertGreaterThan(liveRow.frame.minY, ttsRow.frame.minY, "Live voice must appear after Text to speech") }
        shot("ios-models-\(theme)-\(size)")

        liveRow.tap()
        seen("Chosen by Caboose")
        seen("Listed by your server")
        seen("LFM3 Audio 2B")
        seen("Talk 2B")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] 'Realtime Fake'")).firstMatch.exists, "non-realtime model must not appear")
        XCTAssertFalse(app.buttons["Add a server for this"].exists, "single-server picker must not show Add a server for this")
        XCTAssertFalse(app.buttons["Another server"].exists, "single-server picker must not show Another server")
        shot("ios-picker-\(theme)-\(size)")

        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Talk 2B'")).firstMatch.tap()
        let updatedRow = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Live voice' AND label CONTAINS 'Talk 2B'")).firstMatch
        XCTAssert(updatedRow.waitForExistence(timeout: patience), "Live voice row did not update to Talk 2B")

        app.buttons["Done"].firstMatch.tap()
        if !app.buttons["Live"].waitForExistence(timeout: 3) {
            let newChat = app.buttons["New chat"].firstMatch
            XCTAssert(newChat.waitForExistence(timeout: patience), "New chat button not found")
            newChat.tap()
        }
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        allowMicIfAsked()
        let chip = app.buttons["Voice: Talk anytime, model Talk 2B"]
        XCTAssert(chip.waitForExistence(timeout: patience), "Live chip did not use Talk 2B")
        let openedTalk2b = XCTNSPredicateExpectation(predicate: NSPredicate { [server] _, _ in
            server!.requests.contains { $0.path.contains("model=talk-2b") }
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [openedTalk2b], timeout: patience), .completed, "talk-2b session did not open")

        chip.tap()
        seen("How Live talks")
        let modelBtn = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Model: Talk 2B'")).firstMatch
        XCTAssert(modelBtn.waitForExistence(timeout: patience), "tappable Model line missing")
        XCTAssert(modelBtn.label.contains("Listed by your server"), "sheet should use picker wording, got: \(modelBtn.label)")
        XCTAssertFalse(modelBtn.label.contains("Listed by your server."), "sheet should match picker wording without period, got: \(modelBtn.label)")
        shot("ios-live-sheet-\(theme)-\(size)")

        modelBtn.tap()
        seen("LFM3 Audio 2B")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] 'Realtime Fake'")).firstMatch.exists, "non-realtime model must not appear in sheet picker")
        shot("ios-sheet-picker-\(theme)-\(size)")
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'LFM3 Audio 2B'")).firstMatch.tap()
        let updatedLine = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Model: LFM3 Audio 2B'")).firstMatch
        XCTAssert(updatedLine.waitForExistence(timeout: patience), "sheet Model line did not update")
        let openedLfm = XCTNSPredicateExpectation(predicate: NSPredicate { [server] _, _ in
            server!.requests.contains { $0.path.contains("model=lfm3-audio-2b") }
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [openedLfm], timeout: patience), .completed, "restarted lfm3-audio-2b session did not open")
        app.terminate()
    }

    private func probedPicker(theme: String) {
        let talks = RealtimeStandIn(serves: ["talk-2b"])
        server.models(unstatedModels); server.realtime = talks
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        open()
        let probed = XCTNSPredicateExpectation(predicate: NSPredicate { [server] _, _ in
            server!.requests.contains { $0.path.hasPrefix("/v1/realtime?model=talk-2b") }
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [probed], timeout: patience), .completed, "server was not probed")
        openServerModels()
        let liveRow = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Live voice'")).firstMatch
        scrollTo(liveRow)
        XCTAssert(liveRow.waitForExistence(timeout: patience), "Live voice row missing for probed model")
        liveRow.tap()
        seen("Checked by Caboose")
        seen("Talk 2B")
        shot("ios-picker-probed-\(theme)-normal")
        app.terminate()
    }

    func testLightNormal() { corner(theme: "light", size: "normal") }
    func testDarkNormal() { corner(theme: "dark", size: "normal") }
    func testLightLargest() { corner(theme: "light", size: "largest") }
    func testDarkLargest() { corner(theme: "dark", size: "largest") }
    func testProbedPickerLight() { probedPicker(theme: "light") }
    func testProbedPickerDark() { probedPicker(theme: "dark") }
}
