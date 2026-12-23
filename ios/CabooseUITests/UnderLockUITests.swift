import Vision
import XCTest

/// Whatever shows something of a locked health folder over a page: left open and come back to after six minutes it is not seen before the
/// lock, after four minutes it is still there, and what was typed is kept.
final class UnderLockUITests: ScreenTest {
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot(), env = ProcessInfo.processInfo.environment
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        guard let path = env["SHOTS_DIR"] ?? env["SIMULATOR_HOST_HOME"].map({ "\($0)/under-lock-shots" }) else { return }
        let folder = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }
    private func launch(_ seed: String, away: Int, _ more: [String: String] = [:]) {
        app.launchEnvironment.merge(["CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_REGION": "DE", "CABOOSE_SEED_THEME": "light", "CABOOSE_LOCK": "on", "CABOOSE_LOCK_AWAY": "\(away)"].merging(more) { $1 }) { $1 }
        app.launch()
    }
    private func launchBills(_ seed: String, away: Int, _ more: [String: String] = [:]) {
        app.launchEnvironment.merge(["CABOOSE_SEED_BILL": seed, "CABOOSE_SERVER_URL": server.url, "CABOOSE_SEED_THEME": "light", "CABOOSE_LOCK": "on", "CABOOSE_LOCK_AWAY": "\(away)"].merging(more) { $1 }) { $1 }
        app.launch()
    }
    /// Leaves the app and comes back. With a name every picture of the way back is read, from the first one until the app is open for use, and
    /// none may show `secret`. The last one is kept.
    private func leaveAndReturn(_ name: String? = nil, without secret: String = "") async throws {
        XCUIDevice.shared.press(.home)
        XCTAssert(app.wait(for: .runningBackground, timeout: patience) || app.state == .runningBackgroundSuspended)
        app.activate()
        var seen: [CGImage] = []
        let cover = app.otherElements["lock-cover"], end = Date.now + patience
        repeat { if name != nil, let i = XCUIScreen.main.screenshot().image.cgImage { seen.append(i) } } while (cover.exists || app.state != .runningForeground) && Date.now < end
        XCTAssertFalse(cover.exists, "the cover stays over the active app")
        guard let name else { return }
        shot(name)
        for (n, i) in seen.enumerated() {
            let words = try await read(i)
            XCTAssertFalse(words.contains(secret), "picture \(n + 1) of \(seen.count) on the way back shows it: \(words)")
        }
    }
    private func read(_ i: CGImage) async throws -> String { try await RecognizeTextRequest().perform(on: i).compactMap { $0.topCandidates(1).first?.string }.joined(separator: "\n") }
    /// Whether these words come on the screen. A picture in the viewer of iOS has no title bar and no words in the tree, so the screen is read.
    private func comes(_ words: String, within time: TimeInterval) async throws -> Bool {
        let end = Date.now + time
        repeat { if let i = XCUIScreen.main.screenshot().image.cgImage, try await read(i).contains(words) { return true } } while Date.now < end
        return false
    }
    /// The viewer of iOS with a paper of that name.
    private func viewer(_ name: String) -> XCUIElement { app.navigationBars.matching(NSPredicate(format: "identifier BEGINSWITH %@", name)).firstMatch }
    private func text(_ words: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch }

    // MARK: A health folder

    private func openPaperOfTheMail() {
        seen("im Anhang finden Sie"); app.buttons.matching(NSPredicate(format: "label CONTAINS 'PDF'")).firstMatch.tap()
        XCTAssert(viewer("Arztbrief").waitForExistence(timeout: patience), "the paper did not open")
    }
    func testAPaperFromTheMailPageIsGoneWhenTheLockShut() async throws {
        launch("locked-mail", away: 6)
        if button("Unlock").waitForExistence(timeout: 3) { tap("Unlock") }
        openPaperOfTheMail(); shot("ios-mail-paper-1-open")
        try await leaveAndReturn("ios-mail-paper-2-back-after-six", without: "Fragebogen")
        XCTAssert(viewer("Arztbrief").waitForNonExistence(timeout: patience), "the paper stayed open after the lock shut")
        XCTAssertFalse(text("im Anhang finden Sie").exists && text("im Anhang finden Sie").isHittable, "the mail is read without the lock")
        tap("Unlock"); seen("im Anhang finden Sie")
    }
    func testAPaperFromTheMailPageStaysWithinTheFiveMinutes() async throws {
        launch("locked-mail", away: 4)
        if button("Unlock").waitForExistence(timeout: 3) { tap("Unlock") }
        openPaperOfTheMail()
        try await leaveAndReturn()
        XCTAssertFalse(viewer("Arztbrief").waitForNonExistence(timeout: 3), "the paper closed too early")
    }
    func testAPaperOfTheFolderPageIsGoneWhenTheLockShut() async throws {
        launch("locked-papers", away: 6)
        tap("Arztbrief"); seen("1 of 1"); shot("ios-paper-1-open")
        try await leaveAndReturn("ios-paper-2-back-after-six", without: "Fragebogen")
        seen("Your health is locked")
        XCTAssertFalse(text("1 of 1").exists, "the paper stayed open after the lock shut")
        shot("ios-paper-3-locked")
    }
    func testThePdfOfTheFolderIsGoneWhenTheLockShut() async throws {
        launch("locked-papers", away: 6)
        tap("More for this folder"); tap("Share as PDF"); tap("Look at it"); seen("It is still only on this iPhone.")
        try await leaveAndReturn("ios-share-back-after-six", without: "Arztbrief")
        XCTAssert(text("It is still only on this iPhone.").waitForNonExistence(timeout: patience), "the PDF stayed open after the lock shut")
        seen("Your health is locked")
    }
    func testWhatWasTypedIsThereAfterTheUnlock() async throws {
        launch("person-add", away: 6)
        write("Erika Muster", into: app.textFields["Name"].firstMatch)
        try await leaveAndReturn("ios-typed-back-after-six", without: "Muster")
        XCTAssertFalse(app.textFields["Name"].firstMatch.exists && app.textFields["Name"].firstMatch.isHittable, "the sheet is used without the lock")
        let unlock = app.buttons.matching(NSPredicate(format: "label == 'Unlock'")).allElementsBoundByIndex.last { $0.isHittable }
        XCTAssertNotNil(unlock, "nothing asks for the lock"); unlock?.tap()
        let kept = app.textFields.matching(NSPredicate(format: "value == 'Erika Muster'")).firstMatch
        XCTAssert(kept.waitForExistence(timeout: patience), "what was typed is gone")
    }

    // MARK: A medical bill

    private func bill(_ name: String) {
        seen("To pay next")
        let row = button(name)
        for _ in 0..<12 where !(row.exists && row.isHittable) { app.swipeUp() }
        row.tap(); seen("Amount now")
        for _ in 0..<6 where !(app.staticTexts["Steps"].exists && app.staticTexts["Steps"].isHittable) { app.swipeUp() }
    }
    /// Words of the scan that the page of the bill does not have.
    private let scan = "Verwendungszweck"
    func testThePaperOfAMedicalBillIsGoneWhenTheLockShut() async throws {
        launchBills("medical", away: 6)
        bill("Zahnarztpraxis Beispiel"); tap("Unlock to open the paper")
        tap("A bill from Zahnarztpraxis Beispiel")
        let opened = try await comes(scan, within: patience)
        XCTAssert(opened, "the paper did not open"); shot("ios-bill-1-open")
        try await leaveAndReturn("ios-bill-2-back-after-six", without: scan)
        seen("Unlock to open the paper")
    }
    func testAPaperOfAMedicalBillInSeveralStepsAsksForTheLock() async throws {
        launchBills("join", away: 0, ["CABOOSE_LOCK_PROMPT": "no"])
        bill("Praxis Dr. Muster")
        tap("Open the")
        let opened = try await comes(scan, within: 4)
        shot("ios-bill-steps"); XCTAssertFalse(opened, "the paper opened without the lock")
    }
}
