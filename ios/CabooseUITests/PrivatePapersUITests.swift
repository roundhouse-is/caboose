import XCTest

private extension ScreenTest {
    /// Opens the letter of the card. A button under the box for the message counts as hittable, so the card is moved above the box first.
    func openLetter(_ file: StaticString = #filePath, _ line: UInt = #line) {
        let b = button("Show the letter"), box = app.textFields["Message"].firstMatch
        XCTAssert(b.waitForExistence(timeout: patience) && box.exists, "no card of a letter", file: file, line: line)
        for _ in 0..<12 where b.frame.maxY > box.frame.minY - 16 {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3)))
        }
        settled(b, file, line)
        XCTAssertLessThan(b.frame.maxY, box.frame.minY, "the button is under the box", file: file, line: line)
        b.tap()
    }
}

/// A paper that the person made private, on every page that shows one: shut it has its name, a lock and one word, and opening asks for the screen
/// lock. Every name is invented. See docs/design/private-papers.md.
final class PrivatePapersUITests: ScreenTest {
    private let contract = "Work contract, Nordlicht Werke", inner = "Probezeit"
    private func launch(_ seed: String, lock: String = "on", refuses: Bool = false, away: Int = 0, size: String = "normal") {
        app.terminate()
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_PRIVATE": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_LOCK": lock, "CABOOSE_LOCK_AWAY": "\(away)", "CABOOSE_LOCK_PROMPT": refuses ? "no" : "yes"]
        app.launch()
    }
    private func text(_ words: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch }
    private func locked(_ name: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@ AND value == 'Private, locked'", name)).firstMatch }
    private func reach(_ e: XCUIElement, _ file: StaticString = #filePath, _ line: UInt = #line) {
        // A page that is still being laid out has no point to tap, and asking for one then fails the test.
        _ = e.waitForExistence(timeout: patience)
        var moved = false
        for _ in 0..<12 where !(e.exists && !e.frame.isEmpty && e.isHittable) { app.swipeUp(); moved = true }
        XCTAssert(e.waitForExistence(timeout: patience), "\(e) is not on the screen", file: file, line: line)
        if moved { settled(e, file, line) }
    }
    private func leaveAndReturn() {
        XCUIDevice.shared.press(.home)
        XCTAssert(app.wait(for: .runningBackground, timeout: patience) || app.state == .runningBackgroundSuspended)
        app.activate()
        XCTAssert(app.otherElements["lock-cover"].waitForNonExistence(timeout: patience))
    }
    /// A tap that has to stay without an answer, as nobody unlocked.
    private func refused(_ e: XCUIElement, _ opens: XCUIElement, _ file: StaticString = #filePath, _ line: UInt = #line) {
        reach(e, file, line); e.tap()
        XCTAssertFalse(opens.waitForExistence(timeout: 2), "it opened without the lock", file: file, line: line)
    }

    func testAPaperIsMadePrivateOpensAfterTheLockAndClosesAgain() {
        launch("folder", away: 6)
        reach(button("More for the paper \(contract)")); tap("More for the paper \(contract)"); tap("Make private")
        seen("Private. It opens with your screen lock."); XCTAssert(locked(contract).waitForExistence(timeout: patience), "the row is not locked")
        XCTAssert(text("Trial period ends").exists, "its date is gone")
        tap("Undo"); XCTAssert(locked(contract).waitForNonExistence(timeout: patience), "Undo did nothing")
        tap("More for the paper \(contract)"); tap("Make private"); XCTAssert(locked(contract).waitForExistence(timeout: patience))
        // The stand-in for the prompt says yes.
        reach(locked(contract)); locked(contract).tap(); seen("Private, PDF, 2 pages"); seen("1 of 2")
        leaveAndReturn()
        XCTAssert(text("Private, PDF, 2 pages").waitForNonExistence(timeout: patience), "the paper is open without the lock")
        XCTAssert(locked(contract).waitForExistence(timeout: patience), "the row shows it")
        tap("More for the paper \(contract)"); tap("Not private any more")
        seen("Not private any more."); XCTAssert(locked(contract).waitForNonExistence(timeout: patience), "it is still private")
    }
    func testAFolderOpensNothingWhenTheLockIsRefused() {
        launch("folder-on", refuses: true)
        refused(locked(contract), text("1 of 2"))
        tap("More for the paper \(contract)"); tap("What it says"); XCTAssertFalse(text(inner).waitForExistence(timeout: 2), "its words are read without the lock")
        // Its words are on a page with a way back of its own.
        seen("Private papers are locked"); app.navigationBars.buttons.firstMatch.tap()
        tap("More for the paper \(contract)"); tap("Not private any more"); XCTAssertFalse(text("Not private any more.").waitForExistence(timeout: 2) && !locked(contract).exists, "taken back without the lock")
        // A swipe from the open paper meets no private one.
        reach(button("Welcome letter")); tap("Welcome letter"); seen("1 of 1"); tap("Close")
        tap("More for this folder"); tap("Share as PDF"); seen("Private papers are locked")
        XCTAssertFalse(text("Look at it").exists && text("Look at it").isHittable, "what goes in the PDF is seen without the lock")
    }
    func testAChatOpensNothingWhenTheLockIsRefusedAndStillAnswers() {
        launch("chat-on", refuses: true)
        XCTAssert(locked("Photo").waitForExistence(timeout: patience), "the photo is seen"); seen("It is four weeks to the end of a month.")
        refused(app.buttons.matching(NSPredicate(format: "label CONTAINS 'Photo'")).firstMatch, button("Close"))
        refused(app.buttons.matching(NSPredicate(format: "label CONTAINS 'Contract.pdf'")).firstMatch, text(inner))
        openLetter(); XCTAssertFalse(app.navigationBars["Letter"].waitForExistence(timeout: 2), "the letter opened without the lock")
    }
    func testOneUnlockOpensThePhotoTheFileAndTheLetterOfAChat() {
        launch("chat-on")
        reach(app.buttons.matching(NSPredicate(format: "label CONTAINS 'Contract.pdf'")).firstMatch)
        app.buttons.matching(NSPredicate(format: "label CONTAINS 'Contract.pdf'")).firstMatch.tap(); seen(inner); seen("Not private any more"); tap("Close")
        XCTAssert(locked("Photo").waitForNonExistence(timeout: patience), "one unlock was not enough")
        openLetter(); XCTAssert(app.navigationBars["Letter"].waitForExistence(timeout: patience)); seen("Private, PDF, 1 page")
        app.navigationBars["Letter"].buttons.firstMatch.tap(); XCTAssert(app.navigationBars["Letter"].waitForNonExistence(timeout: patience))
    }
    func testLibraryAndSearchShowTheNameAndNothingOfWhatIsInside() {
        launch("files-on", refuses: true)
        XCTAssert(locked("Contract.pdf").waitForExistence(timeout: patience), "the file is not locked")
        refused(locked("Contract.pdf"), text(inner))
        tap("More for Contract.pdf"); tap("Share"); XCTAssertFalse(app.otherElements["ActivityListView"].waitForExistence(timeout: 2), "the file goes out without the lock")
        app.navigationBars.buttons.firstMatch.tap()
        write(inner, into: app.searchFields["Search chats, files, About me"].firstMatch)
        XCTAssertFalse(text("Contract.pdf").waitForExistence(timeout: 3), "found by a word that is in it")
    }
    func testSeveralFilesWithAPrivateOneAskBeforeTheyGoOut() {
        let several = app.otherElements["ActivityListView"]
        func share() { tap("Select"); tap("Select all"); reach(button("Share")); tap("Share") }
        launch("files-on", refuses: true); XCTAssert(locked("Contract.pdf").waitForExistence(timeout: patience))
        share(); XCTAssertFalse(several.waitForExistence(timeout: 3), "they go out without the lock")
        launch("files-on"); XCTAssert(locked("Contract.pdf").waitForExistence(timeout: patience))
        share(); XCTAssert(several.waitForExistence(timeout: patience), "they do not go out after the unlock")
    }
    /// The facts stay. The sentence that they were read from asks, and the claim with the paper in it too.
    func testTheSentenceOfAFactAndAClaimAsk() {
        launch("folder-facts-on", refuses: true)
        let term = button("Trial period, Six months"), paid = button("Moving van")
        refused(term, text(inner))
        refused(button("Share for an expense claim"), button("Prepare CSV"))
        reach(paid); paid.tap(); seen("What is right?"); XCTAssertFalse(text(inner).waitForExistence(timeout: 2), "the sentence is read without the lock")
        launch("folder-facts-on", away: 6)
        reach(term); term.tap(); seen(inner); leaveAndReturn(); XCTAssert(text(inner).waitForNonExistence(timeout: patience), "the sentence stays without the lock")
        reach(paid); paid.tap(); seen("What is right?"); XCTAssertFalse(text(inner).waitForExistence(timeout: 2), "the sentence is read after the lock shut"); tap("Close")
        // One unlock opens the sentence as it opens the paper.
        reach(button("Share for an expense claim")); tap("Share for an expense claim"); seen("Prepare CSV"); tap("Close")
        for _ in 0..<12 where !paid.isHittable { app.swipeDown() }
        paid.tap(); seen(inner)
    }
    /// The page of `name` in the bills of the seed `mode`.
    private func bill(_ mode: String, _ name: String, refuses: Bool = false, then: String = "Papers") {
        app.terminate()
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_BILL": mode, "CABOOSE_SERVER_URL": server.url, "CABOOSE_SEED_THEME": "light", "CABOOSE_LOCK": "on", "CABOOSE_LOCK_PROMPT": refuses ? "no" : "yes"]
        app.launch(); seen("To pay next")
        let row = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", name)).firstMatch, more = app.buttons.matching(NSPredicate(format: "label MATCHES '[0-9]+ more.*'")).firstMatch
        for _ in 0..<12 where !row.exists { if more.exists, more.isHittable { more.tap() } else { app.swipeUp() } }
        reach(row); row.tap(); XCTAssert(text(then).waitForExistence(timeout: patience), "the page of \(name) is not there")
    }
    private var paperOfBill: XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bill of'")).firstMatch }
    /// A private paper of a bill that is not medical: its sum stays and the paper asks. That of a medical one asks until it is taken back.
    func testAPrivatePaperOfAnyBillAsksOnThePageOfTheBill() {
        bill("medical", "Stromwerk", refuses: true); reach(paperOfBill)
        tap("More for this bill"); tap("Make private"); seen("Private. It opens with your screen lock.")
        reach(button("Unlock to open the papers")); XCTAssertFalse(paperOfBill.exists, "its paper is offered without the lock"); XCTAssert(text("84.00").exists, "its sum is gone")
        tap("Unlock to open the papers"); XCTAssertFalse(paperOfBill.waitForExistence(timeout: 2), "it opened without the lock")
        tap("More for this bill"); tap("Not private any more"); XCTAssertFalse(paperOfBill.waitForExistence(timeout: 2), "taken back without the lock")
        bill("medical", "Zahnarztpraxis"); reach(button("Unlock to open the papers")); tap("More for this bill"); tap("Not private any more"); seen("Not private any more.")
        reach(paperOfBill); XCTAssertFalse(button("Unlock to open the papers").exists, "it is still private")
    }
    /// The page that asks for a sum shows the paper beside the question. A private one is not seen there.
    func testAPrivatePaperIsNotSeenWhereItsSumIsAskedFor() {
        bill("page", "Fern Street Garage", refuses: true, then: "What is the total?"); XCTAssertFalse(text("Unlock to see the paper").exists)
        tap("More for this bill"); tap("Make private"); reach(button("Unlock to see the paper")); XCTAssert(text("What is the total?").exists, "the question is gone")
        tap("Unlock to see the paper"); XCTAssertFalse(button("Unlock to see the paper").waitForNonExistence(timeout: 2), "it is seen without the lock")
    }
    func testTheLockIsTurnedOnFirst() {
        launch("folder", lock: "off")
        reach(button("More for the paper \(contract)")); tap("More for the paper \(contract)"); tap("Make private")
        seen("The lock is off"); tap("Not now"); XCTAssert(text("The lock is off").waitForNonExistence(timeout: patience)); XCTAssertFalse(locked(contract).exists, "marked without a lock")
        tap("More for the paper \(contract)"); tap("Make private"); tap("Turn it on")
        XCTAssert(locked(contract).waitForExistence(timeout: patience), "not made private after the lock was turned on")
    }
}

/// Pictures of every state, light and dark, normal and largest text.
final class PrivatePapersShotsUITests: ScreenTest {
    private let contract = "Work contract, Nordlicht Werke"
    private func shot(_ name: String) {
        screenAtRest()
        let image = XCUIScreen.main.screenshot(), env = ProcessInfo.processInfo.environment
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        guard let path = env["SHOTS_DIR"] ?? env["SIMULATOR_HOST_HOME"].map({ "\($0)/caboose-private-build/shots" }) else { return }
        let folder = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }
    private func launch(_ seed: String, lock: String = "on", size: String, bills: Bool = false, look: String = "light") {
        app.terminate()
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "60", bills ? "CABOOSE_SEED_BILL" : "CABOOSE_SEED_PRIVATE": seed, "CABOOSE_SEED_THEME": look, "CABOOSE_LOCK": lock]
        if bills { app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url }
        app.launch()
    }
    private func reach(_ e: XCUIElement) {
        for _ in 0..<30 where !(e.exists && e.isHittable && e.frame.minY > 90 && e.frame.maxY < app.frame.height - 60) { drag(0.25) }
        XCTAssert(e.exists, "\(e) is not on the screen")
    }
    private func drag(_ by: CGFloat) {
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5 + by / 2)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5 - by / 2)))
    }
    private func tour(_ size: String) {
        func both(_ n: String) { lightAndDark { shot("iphone-\(n)-\($0)-\(size)") } }
        let more = button("More for the paper \(contract)")
        launch("folder", size: size)
        reach(more); more.tap(); seen("Make private"); both("1-menu"); tap("Make private"); seen("Private. It opens with your screen lock."); both("2-made-private")
        // A viewer is opened in each look and the look is not switched under it, as nobody can do that and the clock then keeps its old colour.
        for look in ["light", "dark"] {
            func one(_ n: String) { shot("iphone-\(n)-\(look)-\(size)") }
            launch("folder-on", size: size, look: look)
            let row = app.buttons.matching(NSPredicate(format: "label == %@ AND value == 'Private, locked'", contract)).firstMatch
            reach(row); one("3-row-locked"); row.tap(); seen("Private, PDF, 2 pages"); one("6-viewer")
            tap("More for the paper \(contract)"); seen("Not private any more"); one("7-viewer-menu")
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.92)).tap(); tap("Close"); reach(button(contract)); one("5-row-open")
            launch("chat-on", size: size, look: look)
            // The chat opens at its end, and the photo is above.
            let photo = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Photo'")).firstMatch
            XCTAssert(photo.waitForExistence(timeout: patience))
            for _ in 0..<20 where photo.frame.minY < 120 { app.swipeDown() }
            XCTAssertGreaterThan(photo.frame.minY, 0, "the photo is not on the screen")
            one("8-chat-locked"); photo.tap(); seen("Not private any more"); one("9-photo-open"); tap("Close")
            openLetter(); seen("Private, PDF, 1 page"); one("15-letter")
        }
        launch("files-on", size: size); seen("Contract.pdf"); both("10-library-locked")
        app.navigationBars.buttons.firstMatch.tap()
        write("Contract", into: app.searchFields["Search chats, files, About me"].firstMatch); seen("Contract.pdf"); both("11-search")
        launch("folder", lock: "off", size: size); reach(more); more.tap(); tap("Make private"); seen("The lock is off"); both("12-lock-off")
        launch("folder", lock: "none", size: size); reach(more); more.tap(); tap("Make private"); seen("Set a screen lock on this phone first"); both("13-no-lock")
    }
    /// The page of a bill in Your bills with private papers, its menu, and the question for a sum beside one.
    private func billTour(_ size: String) {
        func one(_ n: String) { lightAndDark { shot("iphone-\(n)-\($0)-\(size)") } }
        func page(_ mode: String, _ name: String, _ then: String) {
            launch(mode, size: size, bills: true); seen("To pay next")
            let row = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", name)).firstMatch; reach(row); row.tap()
            XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", then)).firstMatch.waitForExistence(timeout: patience))
        }
        launch("medical-card", size: size, bills: true); reach(button("Unlock to see the paper")); one("18-old-card")
        page("medical", "Zahnarztpraxis", "Papers"); one("14-bill-top"); reach(button("Unlock to open the papers")); one("14-bill")
        tap("More for this bill"); seen("Not private any more"); one("16-bill-menu")
        page("page", "Fern Street Garage", "What is the total?"); tap("More for this bill"); tap("Make private"); reach(button("Unlock to see the paper")); one("17-sum")
    }
    func testBillNormal() { billTour("normal") }
    func testBillLargest() { billTour("largest") }
    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
}
