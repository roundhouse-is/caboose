import XCTest

/// Pictures of the browser panel from Write to cancel on a subscription, light and dark, normal and largest text.
final class CancelSubShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "cancel-browser-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func noAlert() {
        let board = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let deny = board.buttons["Don't Allow"].firstMatch
        if deny.waitForExistence(timeout: 1) { deny.tap() }
        let allow = board.buttons["Allow"].firstMatch
        if allow.waitForExistence(timeout: 1) { allow.tap() }
        XCTAssertFalse(allow.exists || deny.exists, "a system alert covers the page")
    }

    private func shot(_ name: String) {
        noAlert()
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func clear(_ tag: String) {
        for f in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where f.lastPathComponent.hasSuffix("-\(tag).png") { try? FileManager.default.removeItem(at: f) }
    }

    private func bring(_ e: XCUIElement) {
        let origin = app.coordinate(withNormalizedOffset: .zero)
        for _ in 0..<24 where !(e.exists && e.isHittable && e.frame.maxY < app.frame.height - 80) {
            origin.withOffset(CGVector(dx: app.frame.midX, dy: app.frame.height * 0.72))
                .press(forDuration: 0.05, thenDragTo: origin.withOffset(CGVector(dx: app.frame.midX, dy: app.frame.height * 0.32)), withVelocity: .slow, thenHoldForDuration: 0.4)
        }
        XCTAssert(e.exists && e.isHittable, "\(e) is not on the screen")
    }

    private func run(size: String) throws {
        let tag = size == "large" ? "largest" : size
        for look in ["light", "dark"] { clear("\(look)-\(tag)") }
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size == "large" ? "largest" : "normal")
        app.launchEnvironment["CABOOSE_FRESH"] = "1"; app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_BILL"] = "subscriptions"; app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launch()
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience), "the page is drawn by its recipe")
        let stream = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "StreamBox, streaming.")).firstMatch
        bring(stream)
        stream.tap()
        let write = app.buttons["Write to cancel StreamBox"]
        XCTAssertTrue(write.waitForExistence(timeout: patience), "the subscription case opens")
        bring(write)
        write.tap()
        XCTAssertTrue(app.staticTexts["Do what the page asks, then go back to the bill."].waitForExistence(timeout: patience), "the browser panel says what to do on the bill")
        XCTAssertTrue(app.buttons["Back to the bill"].waitForExistence(timeout: patience), "the browser panel leads back to the bill")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'in the chat' OR label == 'Back to the chat'")).firstMatch.exists, "the chat words are not shown")
        lightAndDark { shot("iphone-cancel-panel-\($0)-\(tag)") }
        app.buttons["Back to the bill"].tap()
        XCTAssertTrue(write.waitForExistence(timeout: patience), "the subscription case is back")
    }

    func testNormal() throws { try run(size: "normal") }
    func testLargest() throws { try run(size: "large") }
}
