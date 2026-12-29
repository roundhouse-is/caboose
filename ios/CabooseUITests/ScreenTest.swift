import XCTest

/// The app as after an install, and a stand-in for the server.
@MainActor class ScreenTest: XCTestCase {
    private(set) var app: XCUIApplication!
    private(set) var server: StandIn!
    /// How long a test waits for what has to come, in seconds. A wait ends as soon as it is there, so the bound only matters when it fails.
    /// The stand-in server answers at once, so a screen that has not come in 10 s is not coming.
    let patience = 10.0
    /// The bound of a wait with real work of the phone in the path, such as Vision reading a page or the speech engine. Each use says which.
    let slowPatience = 60.0

    /// Not `async`: after a test with an async set-up that fails, XCTest ends the process of the tests, and `-retry-tests-on-failure` then never
    /// gives it its second try. The same holds for the set-up of every class below this one.
    override func setUpWithError() throws {
        continueAfterFailure = false
        server = try StandIn()
        app = XCUIApplication()
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        // Long enough for a slow machine to find Undo, and not so long that its end is missed.
        app.launchEnvironment["CABOOSE_UNDO_SECONDS"] = "15"
    }

    /// Waits until `e` is at rest: it exists and has the same frame as at the poll before, so a tap does not land on what still moves. Reduce
    /// Motion is on in the simulator, so this is only the little that a list or a calendar needs to settle. It replaces every fixed pause.
    func settled(_ e: XCUIElement, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let watch = Frames()
        let still = XCTNSPredicateExpectation(predicate: NSPredicate { [watch] _, _ in
            MainActor.assumeIsolated { e.exists && watch.still(e.frame) }
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [still], timeout: patience), .completed, "\(e) does not come to rest", file: file, line: line)
    }
    /// The last frame that `settled` saw.
    private final class Frames: @unchecked Sendable {
        private var last = CGRect.null
        func still(_ f: CGRect) -> Bool { defer { last = f }; return f == last }
    }

    /// A photo of a page with these words, for `CABOOSE_CAMERA`. It stands in for the camera, which a simulator does not have.
    func paper(_ words: String) throws -> String {
        let box = CGRect(x: 0, y: 0, width: 900, height: 1200), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg")
        try UIGraphicsImageRenderer(size: box.size).jpegData(withCompressionQuality: 0.9) { c in
            UIColor.white.setFill(); c.fill(box)
            (words as NSString).draw(in: box.insetBy(dx: 60, dy: 120), withAttributes: [.font: UIFont.systemFont(ofSize: 46)])
        }.write(to: file)
        return file.path()
    }
    /// The simulator can miss a change of its look, and then a picture would have the wrong name.
    private func isDark() -> Bool {
        var p = [UInt8](repeating: 0, count: 4)
        guard let image = XCUIScreen.main.screenshot().image.cgImage,
              let c = CGContext(data: &p, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue) else { return false }
        c.interpolationQuality = .medium
        c.draw(image, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return p[0] < 128
    }
    /// Waits until the screen is dark, or light, once the app is open. A change that was missed is made again: in one run all six tests of a class
    /// got light pictures for dark ones.
    func looks(dark: Bool, _ what: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        if isDark() == dark { return }
        XCUIDevice.shared.appearance = dark ? .light : .dark; XCUIDevice.shared.appearance = dark ? .dark : .light
        let changed = XCTNSPredicateExpectation(predicate: NSPredicate { [weak self] _, _ in MainActor.assumeIsolated { self?.isDark() == dark } }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [changed], timeout: patience), .completed, "\(what): the look does not change", file: file, line: line)
    }

    /// Starts the app on a new chat, past setup.
    func open() {
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launch()
        seen("What are we working on?")
    }
    /// A tap that can be the first of a test run, which the simulator can lose, so it is done again when `next` does not come. In a bare app
    /// with one button, 7 of 12 test runs lost their first tap and none of the 24 taps after later launches. Here 2 of 6 and 2 of 5 runs of
    /// the Live test lost it, with no touch at the window of the app. Beside this and `send` every tap in the app has to work the first time.
    func tapFirst(_ b: XCUIElement, until next: XCUIElement, _ file: StaticString = #filePath, _ line: UInt = #line) {
        twice(b, file, line) { next.waitForExistence(timeout: $0) }
    }
    /// Answers a question of the system. The button is found while the question still comes up, and iOS drops a tap that is so early. On the
    /// recording of a slow machine the question began to show 0.1 s before the tap and then stayed.
    func allow(_ name: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let b = question(name)
        twice(b, file, line) { b.waitForNonExistence(timeout: $0) }
    }
    /// Picks a row of the share list. The list is found while it still comes up, and iOS drops a tap that is so early.
    func share(_ name: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let cell = app.cells[name].firstMatch
        twice(cell, file, line) { cell.waitForNonExistence(timeout: $0) || self.question("Allow").exists }
    }
    /// The app says why it needs the microphone, and then iOS asks, where the simulator has not been asked before.
    func allowMicrophone() {
        let our = app.buttons["Allow"].firstMatch
        if our.waitForExistence(timeout: 3) { our.tap() }
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
    }
    /// Answers the question of iOS for the calendar or the reminders, which comes only on a simulator that was not asked before. It says "Allow"
    /// for reminders and for adding to the calendar, and "Allow Full Access" for reading it. `done` tells that the app went on without one.
    func allowAccess(until done: @escaping () -> Bool, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let names = ["Allow", "Allow Full Access"]
        let there = XCTNSPredicateExpectation(predicate: NSPredicate { [unowned self] _, _ in MainActor.assumeIsolated { done() || names.contains { self.question($0).exists } } }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [there], timeout: slowPatience), .completed, "iOS does not ask and the app does not go on", file: file, line: line)
        if let name = names.first(where: { question($0).exists }) { allow(name, file, line) }
    }
    func question(_ name: String) -> XCUIElement { XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons[name].firstMatch }
    private func twice(_ b: XCUIElement, _ file: StaticString, _ line: UInt, worked: (TimeInterval) -> Bool) {
        XCTAssert(b.waitForExistence(timeout: patience), "\(b) is not on the screen", file: file, line: line)
        b.tap()
        if worked(5) { return }
        XCTContext.runActivity(named: "The first tap on \(b) was lost") { _ in b.tap() }
        XCTAssert(worked(patience), "two taps on \(b) did nothing", file: file, line: line)
    }
    /// Leaves the first screen.
    func getStarted() { tapFirst(app.buttons["Get started"], until: button("Yes, on my computer")) }
    func seen(_ text: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let found = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        XCTAssert(found.waitForExistence(timeout: patience), "\(text) is not on the screen", file: file, line: line)
    }
    func say(_ text: String) {
        let box = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
        tapFirst(box, until: app.keyboards.firstMatch)
        send(text)
    }
    /// Puts the cursor in `field`. On a GitHub Mac a field that had just come with its page took a tap without the cursor, and 30 s later still
    /// had none, so it waits until the field can be tapped, and taps again when the cursor did not come.
    func focus(_ field: XCUIElement, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let ready = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == true AND hittable == true"), object: field)
        XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: patience), .completed, "\(field) cannot be tapped", file: file, line: line)
        twice(field, file, line) { XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: NSPredicate(format: "hasKeyboardFocus == true"), object: field)], timeout: $0) == .completed }
    }
    /// Types into `field`.
    func write(_ text: String, into field: XCUIElement, _ file: StaticString = #filePath, _ line: UInt = #line) {
        focus(field, file, line)
        write(text, file, line)
    }
    /// Types where the cursor is. On a slow machine the letters still come in when `typeText` is done, and a button that is tapped then takes
    /// only the first of them.
    func write(_ text: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let field = app.descendants(matching: .any).matching(NSPredicate(format: "hasKeyboardFocus == true")).firstMatch
        XCTAssert(field.waitForExistence(timeout: patience), "nothing to type into", file: file, line: line)
        field.typeText(text)
        let whole = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value CONTAINS %@", text), object: field)
        // The text of the failure asks the app for nothing: on a machine that has just stalled, one more question took four minutes.
        XCTAssertEqual(XCTWaiter.wait(for: [whole], timeout: patience), .completed, "the field did not take the whole text", file: file, line: line)
    }
    /// Types and sends. Each Send in the app first takes the cursor out of the field, also when it then sends nothing, so a field that keeps
    /// the cursor and the text means that the tap never got to the button. On GitHub 1 of 168 did not: the app was at rest 0.01 s after it, as
    /// after a tap on nothing, and 0.11 s or more after each of the others.
    func send(_ text: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        write(text, file, line)
        let kept = app.descendants(matching: .any).matching(NSPredicate(format: "hasKeyboardFocus == true AND value CONTAINS %@", text)).firstMatch
        twice(app.buttons["Send"], file, line) { kept.waitForNonExistence(timeout: $0) }
    }
    /// For what was found just before. `waitForExistence` looks for the first time after one second, also when it is there.
    private func still(_ e: XCUIElement) -> Bool { e.exists || e.waitForExistence(timeout: patience) }
    /// The middle of `e` can be tapped. A button that only shows its upper edge at the end of the screen counts as hittable too, but the tap then
    /// goes to the strip of the home bar and is lost.
    private func inReach(_ e: XCUIElement) -> Bool { e.isHittable && e.frame.midY < app.frame.maxY - 34 }
    /// A button by the start of its label, for rows that also read their value.
    func button(_ start: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }
    func tap(_ start: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let b = button(start)
        // A row further down is made only when the list gets there.
        // A list that came back scrolled to a row has its start above it, so it is searched upwards too.
        for step in 0..<16 { if b.waitForExistence(timeout: 2), inReach(b) { break }; if step < 8 { app.swipeUp() } else { app.swipeDown() } }
        XCTAssert(still(b), "\(start) is not on the screen", file: file, line: line)
        b.tap()
    }
    /// Opens About on the page More of Settings. The whole name counts: "About me" of the page behind the sheet begins with it too.
    func openAbout(_ file: StaticString = #filePath, _ line: UInt = #line) {
        let about = app.buttons["About"].firstMatch
        for _ in 0..<8 where !(about.waitForExistence(timeout: 2) && about.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssert(about.exists && about.isHittable, "About is not on the screen", file: file, line: line)
        about.tap()
    }
    /// Opens "Add mail" from Settings > Connections (works when Mail is empty or already has a mailbox).
    func openAddMail(_ file: StaticString = #filePath, _ line: UInt = #line) {
        let connections = button("Connections")
        if connections.waitForExistence(timeout: 2), connections.isHittable {
            connections.tap()
        }
        let b = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Add mail'")).firstMatch
        for _ in 0..<8 { if b.waitForExistence(timeout: 2), b.isHittable { break }; app.swipeUp() }
        XCTAssert(b.waitForExistence(timeout: patience), "Add mail is not on the screen", file: file, line: line)
        b.tap()
    }
    /// Taps "Done" on a presented sheet over Settings (ignoring Settings's own toolbar "Done" behind it) and waits for Settings to return.
    func tapSheetDone(_ file: StaticString = #filePath, _ line: UInt = #line) {
        let q = app.buttons.matching(NSPredicate(format: "label == 'Done'"))
        let deadline = Date.now + patience
        var b: XCUIElement?
        while Date.now < deadline {
            if let hit = q.allElementsBoundByIndex.last(where: { $0.exists && $0.frame.width > 1 && $0.frame.height > 1 && $0.isHittable }) {
                b = hit
                break
            }
            if q.count > 1 { app.swipeUp() }
            _ = q.firstMatch.waitForExistence(timeout: 0.5)
        }
        let target = b ?? q.allElementsBoundByIndex.last(where: { $0.exists && $0.frame.width > 1 && $0.frame.height > 1 }) ?? q.firstMatch
        XCTAssert(target.exists && target.frame.width > 1 && target.frame.height > 1 && target.isHittable, "Sheet Done is not on the screen", file: file, line: line)
        target.tap()
        let returned = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            MainActor.assumeIsolated {
                self.app.navigationBars.buttons.matching(NSPredicate(format: "label == 'Done'")).allElementsBoundByIndex.contains { $0.exists && $0.frame.width > 1 && $0.frame.height > 1 && $0.isHittable }
            }
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [returned], timeout: patience), .completed, "Settings did not return", file: file, line: line)
    }
    /// The address input on Add an account (matches either textView when vertical-wrapping or textField).
    var mailAddressField: XCUIElement {
        let tv = app.textViews["Mail address"]
        return tv.exists ? tv : app.textFields["Mail address"]
    }
    /// One of the ways folded under Other ways on the first question.
    func other(_ name: String, until next: XCUIElement, _ file: StaticString = #filePath, _ line: UInt = #line) {
        tap("Other ways", file, line)
        let b = button(name)
        var before: CGFloat?
        for _ in 0..<5 {
            if b.waitForExistence(timeout: 2) {
                let at = b.frame
                // The end of the page is reached when a swipe did not move it.
                if at.minY == before || b.isHittable && at.minY > 70 && at.maxY < app.frame.height - 90 { break }
                before = at.minY
            }
            app.swipeUp()
        }
        tapFirst(b, until: next, file, line)
    }
    /// Something behind the plus.
    func turnOn(_ name: String) { tapFirst(app.buttons["Add to your message"], until: button(name)); tap(name) }
    /// One of the switches in the chat menu.
    func chatMenu(_ name: String) { tapFirst(app.buttons["Chat menu"], until: button(name)); button(name).firstMatch.tap() }
    /// The system asks before it shows the page. The stand-in says yes on that page at once.
    func allowTheBrowser() { allow("Continue") }
    func openSettings(_ file: StaticString = #filePath, _ line: UInt = #line) {
        let gear = app.navigationBars.buttons["Settings"].firstMatch
        _ = app.navigationBars.buttons.firstMatch.waitForExistence(timeout: patience)
        for _ in 0..<4 where !gear.exists {
            let back = app.buttons["BackButton"].firstMatch
            let target = back.exists && back.isHittable ? back : app.navigationBars.buttons.firstMatch
            guard target.exists && target.label != "Settings" else { break }
            target.tap()
            _ = gear.waitForExistence(timeout: 5)
        }
        XCTAssert(still(gear), "Settings is not on the screen", file: file, line: line)
        tapFirst(gear, until: button("Server"), file, line)
    }
}
