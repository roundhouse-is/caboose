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
        tap("Documents")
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

    // MARK: A chat on a health folder

    private func unlock() {
        let b = app.buttons.matching(NSPredicate(format: "label == 'Unlock'")).allElementsBoundByIndex.last { $0.isHittable }
        XCTAssertNotNil(b, "nothing asks for the lock"); b?.tap()
    }
    /// The server of the seed does not answer, so the message waits.
    func testTheNewWordsOfAWaitingMessageAreThereAfterTheUnlock() async throws {
        launch("locked-chat", away: 6)
        tap("Unlock"); seen("bulging disc")
        say("What does it mean?"); seen("Waiting")
        app.buttons.matching(identifier: "Edit").firstMatch.tap()
        XCTAssert(app.descendants(matching: .any)["Message that waits"].firstMatch.waitForExistence(timeout: patience))
        write(" For the summer.")
        try await leaveAndReturn("ios-waiting-back-after-six", without: "summer")
        unlock()
        let kept = app.descendants(matching: .any).matching(NSPredicate(format: "value CONTAINS 'For the summer.'")).firstMatch
        XCTAssert(kept.waitForExistence(timeout: patience), "the new words are gone")
    }
    func testTheMenuOfALockedReportChatDoesNotNameTheReport() {
        launch("locked-explain-list", away: 6)
        tapFirst(app.buttons["More for Explain: locked report"], until: button("Delete chat")); shot("ios-menu-of-a-locked-report-chat")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Explain: ' AND NOT label BEGINSWITH 'Explain: locked report'")).firstMatch.exists, "the menu names the report")
    }
    func testLiveOverALockedChatHidesItsWordsAndGoesOn() async throws {
        launch("locked-chat", away: 6)
        tap("Unlock"); seen("bulging disc")
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        // On a phone that was never asked, the question of the app comes before the one of iOS.
        if app.buttons["Allow"].waitForExistence(timeout: 3) { app.buttons["Allow"].tap() }
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        seen("In the chat: ")
        try await leaveAndReturn("ios-live-back-after-six", without: "In the chat: ")
        seen("The words of this talk are hidden.")
        XCTAssert(app.buttons["End Live"].isHittable && app.switches["Mute microphone"].isHittable, "the controls of Live need the unlock")
        unlock(); seen("In the chat: ")
        XCTAssertFalse(text("The words of this talk are hidden.").exists)
    }

    // MARK: A medical bill

    private func bill(_ name: String) {
        seen("To pay next")
        let row = button(name), more = app.buttons.matching(NSPredicate(format: "label MATCHES '[0-9]+ more.*'")).firstMatch
        // To pay next shows three, the rest are one tap away.
        if !row.exists { find(more).tap() }
        for _ in 0..<12 where !(row.exists && row.isHittable) { app.swipeUp() }
        row.tap(); XCTAssert(app.staticTexts["Papers"].waitForExistence(timeout: patience), "the page of \(name) has no papers")
        for _ in 0..<6 where !(app.staticTexts["Papers"].isHittable && app.staticTexts["Papers"].frame.maxY < app.frame.height - 150) { app.swipeUp() }
    }
    /// Words of the scan that the page of the bill does not have.
    private let scan = "Verwendungszweck"
    func testThePaperOfAMedicalBillIsGoneWhenTheLockShut() async throws {
        launchBills("medical", away: 6)
        bill("Zahnarztpraxis Beispiel"); tap("Unlock to open the papers")
        paper.tap()
        let opened = try await comes(scan, within: patience)
        XCTAssert(opened, "the paper did not open"); shot("ios-bill-1-open")
        try await leaveAndReturn("ios-bill-2-back-after-six", without: scan)
        seen("Unlock to open the papers")
    }
    func testAPaperOfAMedicalBillInSeveralStepsAsksForTheLock() async throws {
        launchBills("join", away: 0, ["CABOOSE_LOCK_PROMPT": "no"])
        bill("Praxis Dr. Muster")
        tap("Unlock to open the papers")
        XCTAssertFalse(paper.waitForExistence(timeout: 4), "a paper is offered without the lock")
        let opened = try await comes(scan, within: 4)
        shot("ios-bill-steps"); XCTAssertFalse(opened, "the paper opened without the lock")
    }

    /// The card of version 0.19.0 does not say that its bill is a medical one. Your bills does.
    func testAnOldCardOfAMedicalBillShowsNoPieceOfItWithoutTheLock() {
        let row = button("Unlock to see the paper")
        launchBills("medical-card", away: 0, ["CABOOSE_LOCK_PROMPT": "no"])
        XCTAssert(row.waitForExistence(timeout: patience), "the pieces of the bill are seen"); XCTAssert(text("Zahnarztpraxis Beispiel").exists, "the fact is gone")
        find(row).tap(); XCTAssertFalse(row.waitForNonExistence(timeout: 2), "they show without the lock")
        launchBills("medical-card", away: 0, ["CABOOSE_LOCK_PROMPT": "yes"])
        find(row).tap(); XCTAssert(row.waitForNonExistence(timeout: patience), "one unlock was not enough")
    }
    /// Also while Your bills is closed, and neither the pages nor the file go out by a button.
    func testAnOldCardAsksForTheLockWhileYourBillsIsClosed() {
        launchBills("medical-card-closed", away: 0, ["CABOOSE_LOCK_PROMPT": "no"])
        XCTAssert(button("Unlock to see the paper").waitForExistence(timeout: patience), "the pieces of the bill are seen")
        tap("They match"); tap("More for this bill"); tap("Show the bill")
        XCTAssertFalse(app.navigationBars["Bill"].waitForExistence(timeout: 3), "the pages of the bill are open without the lock")
        tap("More for this bill"); tap("Other ways"); tap("Send the original bill")
        XCTAssertFalse(app.otherElements["ActivityListView"].waitForExistence(timeout: 3), "the bill goes out without the lock")
    }

    // MARK: The other ways to a paper of a medical bill

    private func find(_ e: XCUIElement) -> XCUIElement {
        for _ in 0..<14 where !(e.exists && e.isHittable) { app.swipeUp() }
        return e
    }
    /// The row of a paper or of the mail on the page of a bill. It is there only while the lock is open.
    private var paper: XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bill of' OR label BEGINSWITH 'Mail of'")).firstMatch }
    func testAMedicalPaperInTheListOfPapersIsGoneWhenTheLockShut() async throws {
        launchBills("medical", away: 6)
        bill("Zahnarztpraxis"); tap("Unlock to open the papers"); find(paper).tap()
        let opened = try await comes(scan, within: patience)
        XCTAssert(opened, "the paper did not open")
        try await leaveAndReturn("ios-list-paper-back-after-six", without: scan)
        seen("Unlock to open the papers")
        XCTAssertFalse(paper.exists, "the paper is offered after the lock shut")
    }
    func testAMedicalPaperInTheListOfPapersAsksForTheLock() async throws {
        launchBills("medical", away: 0, ["CABOOSE_LOCK_PROMPT": "no"])
        bill("Zahnarztpraxis"); XCTAssertFalse(paper.exists, "the paper is offered without the lock")
        tap("Unlock to open the papers")
        let opened = try await comes(scan, within: 4)
        shot("ios-list-paper-asks"); XCTAssertFalse(opened || paper.exists, "the paper opened without the lock")
    }
    func testAnOrdinaryPaperInYourBillsStaysOpenAndASwipeMeetsNoMedicalOne() async throws {
        launchBills("medical", away: 6, ["CABOOSE_LOCK_PROMPT": "no"])
        bill("Stromwerk"); find(paper).tap()
        let opened = try await comes("Stromwerk", within: patience), scanned = try await comes(scan, within: patience)
        XCTAssert(opened && scanned, "the paper did not open")
        app.swipeLeft()
        let other = try await comes("Zahnarztpraxis", within: 2)
        XCTAssertFalse(other, "a swipe goes on to a medical paper")
        try await leaveAndReturn()
        let stays = try await comes(scan, within: patience)
        XCTAssert(stays, "the paper of an ordinary bill closed")
    }
    func testTheMailOfAMedicalBillAsksForTheLock() {
        launchBills("medical-mail", away: 0, ["CABOOSE_LOCK_PROMPT": "no"])
        bill("Radiologie Beispiel"); tap("Unlock to open the papers"); shot("ios-bill-mail-asks")
        XCTAssertFalse(paper.waitForExistence(timeout: 4), "the mail is offered without the lock")
        XCTAssertFalse(text("hier ist die Rechnung").exists, "the mail is read without the lock")
    }
    func testTheMailOfAMedicalBillIsHiddenWhenTheLockShut() async throws {
        launchBills("medical-mail", away: 6)
        bill("Radiologie Beispiel"); tap("Unlock to open the papers"); find(paper).tap(); seen("hier ist die Rechnung")
        try await leaveAndReturn("ios-bill-mail-back-after-six", without: "hier ist die Rechnung")
        seen("Your health is locked")
    }
    func testThePdfOfYourBillsWithAMedicalBillAsksForTheLock() {
        launchBills("medical", away: 0, ["CABOOSE_LOCK_PROMPT": "no"])
        seen("To pay next"); tap("More for this folder"); tap("Share as PDF")
        seen("Your health is locked"); shot("ios-bill-pdf-asks")
        XCTAssertFalse(text("Look at it").exists && text("Look at it").isHittable, "what goes in the PDF is seen without the lock")
    }
    /// The rows and the page of a medical bill show the name, the amount and the day to pay by. What was done shows after the unlock.
    func testWhatAMedicalBillIsForShowsOnlyWhileTheLockIsOpen() async throws {
        launchBills("medical-mail", away: 6)
        func told() -> Bool { ["Treatment on", "Untersuchung", ", treatment"].contains { text($0).exists } }
        seen("To pay next"); XCTAssert(button("Zahnarztpraxis").waitForExistence(timeout: patience)); XCTAssertFalse(told(), "the page tells what was done")
        find(button("1 sender may have sent a bill")).tap(); seen("Are these bills?"); seen("Radiologie Beispiel")
        XCTAssertFalse(told(), "the question tells what was done"); shot("ios-bills-maybe-locked")
        app.navigationBars.buttons.firstMatch.tap(); seen("1 sender may have sent a bill"); for _ in 0..<4 { app.swipeDown() }
        bill("Zahnarztpraxis Beispiel"); XCTAssertFalse(told(), "the page of the bill tells what was done"); shot("ios-bill-about-locked")
        tap("Unlock to open the papers"); XCTAssert(text("Treatment on").waitForExistence(timeout: patience), "nothing tells what was done after the unlock"); shot("ios-bill-about-unlocked")
        try await leaveAndReturn("ios-bill-about-back-after-six", without: "Treatment on")
    }
    /// The page that asks for the missing sum shows the paper itself.
    func testARowOfAMedicalBillHasNoPictureAndOnlyTheNameOfItsBillWhileTheLockIsShut() async throws {
        launchBills("medical-gap", away: 6)
        seen("Have a look"); find(button("Zahnarztpraxis")).tap(); seen("What is the total?")
        let page = app.buttons["The paper of Zahnarztpraxis Beispiel"]
        XCTAssertFalse(page.exists, "the paper is seen without the lock"); shot("ios-bills-papers-locked")
        tap("Unlock to see the paper"); XCTAssert(page.waitForExistence(timeout: patience), "the paper is not shown after the unlock")
        let end = Date.now + patience
        while try !pictured(page), Date.now < end {}
        XCTAssert(try pictured(page), "the paper has no picture after the unlock"); shot("ios-bills-papers-unlocked")
        try await leaveAndReturn("ios-bills-papers-back-after-six", without: scan)
        XCTAssertFalse(page.exists, "the paper is seen after the lock shut"); XCTAssert(button("Unlock to see the paper").exists)
    }
    /// Whether the row has the white of a page. The ground of the app is not white.
    private func pictured(_ e: XCUIElement) throws -> Bool {
        let i = try XCTUnwrap(e.screenshot().image.cgImage), w = i.width, h = i.height
        var px = [UInt8](repeating: 0, count: w * h * 4)
        let c = try XCTUnwrap(CGContext(data: &px, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue))
        c.draw(i, in: CGRect(x: 0, y: 0, width: w, height: h))
        var white = 0
        for n in stride(from: 0, to: px.count, by: 4) where px[n] > 243 && px[n + 1] > 243 && px[n + 2] > 243 { white += 1 }
        return white > w * h / 50
    }
}
