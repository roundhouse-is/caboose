import XCTest

/// A page shared from Safari waits in the message box and is not sent.
final class ShareUITests: ScreenTest {
    func testASharedPageIsADraft() {
        server.on("/page") { _ in .init(code: 200, type: "text/html", pieces: [Data("<!doctype html><title>How it turns</title><p>A turntable.</p>".utf8)]) }
        open()
        share("/page")
        let draft = app.descendants(matching: .any).matching(NSPredicate(format: "value CONTAINS 'How it turns' AND value CONTAINS '/page'")).firstMatch
        XCTAssert(draft.waitForExistence(timeout: patience))
        XCTAssert(app.buttons["Send"].exists && server.chats.isEmpty)
    }

    /// A PDF comes with its words. It is sent, opened and deleted.
    func testASharedFileGoesWithAQuestion() {
        let box = CGRect(x: 0, y: 0, width: 400, height: 600)
        let pdf = UIGraphicsPDFRenderer(bounds: box).pdfData { c in for t in ["The rent is due monthly.", "The deposit is two months of rent."] { c.beginPage(); (t as NSString).draw(in: box.insetBy(dx: 20, dy: 20), withAttributes: [.font: UIFont.systemFont(ofSize: 14)]) } }
        server.on("/Lease.pdf") { _ in .init(code: 200, type: "application/pdf", pieces: [pdf]) }
        server.add(.words("Two months of rent, on page 2."))
        open()
        share("/Lease.pdf")
        seen("All 2 pages read"); XCTAssert(server.chats.isEmpty)
        sleep(1); say("How much is the deposit?"); seen("Two months of rent, on page 2.")
        XCTAssert(server.chats[0].body.contains("The deposit is two months of rent."))
        tap("Lease.pdf, All 2 pages read"); seen("The deposit is two months of rent.")
        tap("Delete"); seen("File deleted"); tap("Undo"); seen("All 2 pages read")
        turnOn("File"); XCTAssert(app.buttons["Cancel"].firstMatch.waitForExistence(timeout: patience), "the phone's own list of files opens")
    }

    /// A long text that is pasted becomes a card. It can be changed, and goes as words of the user.
    func testALongPastedTextIsACard() {
        UIPasteboard.general.string = "The plan of the day\n" + (1...60).map { "Line \($0) of the plan." }.joined(separator: "\n")
        server.add(.words("A long day."))
        open()
        let box = app.textFields["Message"].exists ? app.textFields["Message"] : app.textViews["Message"]
        tapFirst(box, until: app.keyboards.firstMatch)
        write("Is this too much? "); box.press(forDuration: 1.2)
        let paste = app.menuItems["Paste"].firstMatch
        XCTAssert(paste.waitForExistence(timeout: patience)); paste.tap()
        tap("The plan of the day")
        let text = app.textViews["Pasted text"]
        XCTAssert(text.waitForExistence(timeout: patience)); sleep(1)
        // A tap on the element itself brings no keyboard, while one at any place in it does.
        text.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.2)).tap()
        XCTAssert(app.keyboards.firstMatch.waitForExistence(timeout: patience)); write("Changed. ")
        app.buttons["Done"].tap()
        app.buttons["Send"].tap(); seen("A long day.")
        XCTAssert(server.chats[0].body.contains("Changed. ") && server.chats[0].body.contains("Line 60 of the plan."))
    }

    /// Opens a page in Safari and adds it to Caboose.
    private func share(_ path: String) {
        let safari = XCUIApplication(bundleIdentifier: "com.apple.mobilesafari")
        safari.launch()
        safari.open(URL(string: server.url + path)!)
        let share = safari.buttons["ShareButton"].firstMatch
        // Safari has it in the bar or behind More, where a tip of its own can take the first tap.
        let inMenu = safari.buttons["Share"].firstMatch
        if !share.waitForExistence(timeout: 5) { tapFirst(safari.buttons["MoreMenuButton"].firstMatch, until: inMenu) }
        (share.exists ? share : inMenu).tap()
        let caboose = safari.cells.matching(NSPredicate(format: "label CONTAINS 'Caboose'")).firstMatch
        XCTAssert(caboose.waitForExistence(timeout: patience))
        caboose.tap()
        let add = safari.buttons["Add"].firstMatch
        XCTAssert(add.waitForExistence(timeout: patience))
        add.tap()
        XCTAssert(add.waitForNonExistence(timeout: 5))
        app.activate()
    }
}
