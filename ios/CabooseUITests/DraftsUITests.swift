import XCTest

/// Unsent text, attached photos and which photo is changed survive an app restart and clear on send.
final class DraftsUITests: ScreenTest {
    private nonisolated static let models = #"{"object":"list","data":[{"id":"auto","owned_by":"roundhouse-alias","modality":"text","context_length":131072,"supported_parameters":["max_tokens","tools"],"architecture":{"input_modalities":["text","image"]},"roundhouse":{"kind":"alias"}},{"id":"small-9b","owned_by":"roundhouse","modality":"text","context_length":32768,"supported_parameters":["tools"],"roundhouse":{"kind":"model"}},{"id":"image","owned_by":"roundhouse-alias","modality":"image_generation","architecture":{"input_modalities":["text","image"]}},{"id":"image-edit","owned_by":"roundhouse-alias","modality":"image_generation","architecture":{"input_modalities":["text","image"]}},{"id":"transcribe","owned_by":"roundhouse-alias","modality":"audio"},{"id":"tts","owned_by":"roundhouse-alias","modality":"speech"}]}"#
    private nonisolated static let edited = #"{"data":[{"b64_json":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="}]}"#

    private var messageBox: XCUIElement {
        app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
    }

    private func relaunch() {
        XCUIDevice.shared.press(.home)
        XCTAssert(app.wait(for: .runningBackground, timeout: patience) || app.state == .runningBackgroundSuspended)
        app.terminate()
        app.launchEnvironment.removeValue(forKey: "CABOOSE_FRESH")
        app.launch()
        XCTAssert(messageBox.waitForExistence(timeout: patience))
    }

    func testUnsentDraftSurvivesRelaunchAndClearsOnSend() {
        server.on("/v1/models") { _ in .json(200, Self.models) }
        server.on("/v1/images/edits") { _ in .json(200, Self.edited) }
        open()

        write("Unsent train note", into: messageBox)
        turnOn("Photo")
        let photos = app.images.matching(NSPredicate(format: "label BEGINSWITH 'Photo, '"))
        XCTAssert(photos.element(boundBy: 1).waitForExistence(timeout: slowPatience))
        for i in 0...1 { photos.element(boundBy: i).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
        app.buttons["Add"].tap()
        XCTAssert(app.images["Attached photo"].firstMatch.waitForExistence(timeout: patience))
        XCTAssertEqual(app.images.matching(identifier: "Attached photo").count, 2)

        turnOn("Make a picture")
        let second = app.buttons["Your photo 2"]
        XCTAssert(second.waitForExistence(timeout: patience))
        second.tap()
        XCTAssertEqual(second.value as? String, "Is changed")
        XCTAssertEqual(app.buttons["Your photo 1"].value as? String, "Is used")

        relaunch()
        XCTAssertEqual(messageBox.value as? String, "Unsent train note")
        let restoredSecond = app.buttons["Your photo 2"]
        XCTAssert(restoredSecond.waitForExistence(timeout: patience))
        XCTAssertEqual(restoredSecond.value as? String, "Is changed")
        XCTAssertEqual(app.buttons["Your photo 1"].value as? String, "Is used")

        app.buttons["Send"].tap()
        XCTAssert(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Picture' OR label CONTAINS 'Unsent train note'")).firstMatch.waitForExistence(timeout: patience))
        XCTAssertFalse(app.buttons["Your photo 2"].exists)

        relaunch()
        let after = messageBox.value as? String ?? ""
        XCTAssertFalse(after.contains("Unsent train note"), "sent draft came back: \(after)")
        XCTAssertFalse(app.images["Attached photo"].exists)
        XCTAssertFalse(app.buttons["Your photo 2"].exists)
    }
}
