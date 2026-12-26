import Vision
import XCTest

/// What the app switcher of iOS shows while a page under the lock is open. The words are read from the picture of the screen.
final class AppSwitcherUITests: ScreenTest {
    private let page = "Beispielweg"

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot(), env = ProcessInfo.processInfo.environment
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        guard let path = env["SHOTS_DIR"] ?? env["SIMULATOR_HOST_HOME"].map({ "\($0)/bill-answer-shots" }) else { return }
        let folder = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }
    private func words() async throws -> String {
        let image = try XCTUnwrap(XCUIScreen.main.screenshot().image.cgImage)
        return try await RecognizeTextRequest().perform(on: image).compactMap { $0.topCandidates(1).first?.string }.joined(separator: "\n")
    }
    /// Reads the screen until it shows `text`, for a page that the system draws.
    private func reads(_ text: String) async throws {
        let end = Date.now.addingTimeInterval(slowPatience)
        while try await !words().contains(text) { guard Date.now < end else { return XCTFail("\(text) is not on the screen") } }
    }
    private func launch(_ more: [String: String] = [:]) {
        app.launchEnvironment.merge(["CABOOSE_SEED_HEALTH": "locked-letter", "CABOOSE_SEED_REGION": "DE", "CABOOSE_SEED_THEME": "light", "CABOOSE_LOCK": "on"].merging(more) { $1 }) { $1 }
        app.launch()
        seen("Show the letter")
    }
    /// Opens the app switcher with the finger from the lower edge, and holds it there.
    private func switcher() {
        let spring = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let start = spring.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.995)), end = spring.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55))
        start.press(forDuration: 0.1, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.6)
        let card = spring.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'card:is.roundhouse.caboose'")).firstMatch
        XCTAssert(card.waitForExistence(timeout: patience), "the app switcher did not open"); settled(card)
    }
    private func home() {
        XCUIDevice.shared.press(.home)
        XCTAssert(app.wait(for: .runningBackground, timeout: patience) || app.state == .runningBackgroundSuspended)
    }

    func testTheAppSwitcherShowsNothingOfPrivateNotes() async throws {
        app.launchEnvironment.merge(["CABOOSE_SEED_PEOPLE": "private", "CABOOSE_SEED_THEME": "light", "CABOOSE_LOCK": "on"]) { $1 }
        app.launch(); tap("Sam Okafor"); tap("Private notes")
        try await reads("live apart")
        switcher(); shot("ios-switcher-private-notes")
        let words = try await words()
        XCTAssertFalse(words.contains("live apart") || words.contains("scan"), "the app switcher shows a private note: \(words)")
    }

    func testTheAppSwitcherShowsNothingOfAnOpenLetter() async throws {
        // Both pictures are taken, also when the first one shows the letter.
        continueAfterFailure = true
        launch()
        tap("Show the letter")
        try await reads(page)
        // From the open app, and then from the home screen, where iOS shows the picture that it took of the app.
        switcher(); shot("ios-switcher-from-app")
        let live = try await words()
        XCTAssertFalse(live.contains(page), "the app switcher shows the letter: \(live)")
        app.activate(); try await reads(page)
        home(); switcher(); shot("ios-switcher-from-home")
        let kept = try await words()
        XCTAssertFalse(kept.contains(page), "the app switcher shows the letter: \(kept)")
        // Back within the five minutes the letter is there again and the cover is gone.
        app.activate(); try await reads(page)
        XCTAssert(app.otherElements["lock-cover"].waitForNonExistence(timeout: patience))
    }

    func testNothingIsCoveredWithoutAPageUnderTheLock() {
        launch()
        home()
        XCTAssertFalse(app.otherElements["lock-cover"].exists, "the cover is over an ordinary chat")
        app.activate()
        tap("Show the letter")
        let pages = app.navigationBars["Letter"].firstMatch
        XCTAssert(pages.waitForExistence(timeout: patience))
        pages.buttons.firstMatch.tap()
        XCTAssert(pages.waitForNonExistence(timeout: patience))
        home()
        XCTAssertFalse(app.otherElements["lock-cover"].exists, "the cover stays after the letter was closed")
    }
}
