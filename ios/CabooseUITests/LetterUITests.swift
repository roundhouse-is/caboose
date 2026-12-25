import XCTest

/// A letter from the camera to a card, its notice and an answer. A drawn page stands in for the camera, which a simulator does not have.
final class LetterUITests: ScreenTest {
    override func setUpWithError() throws {
        try super.setUpWithError()
        // Text-only models, so the phone reads the drawn letter and its picture stays on the phone, as the tests check.
        server.models(StandIn.models.replacing(#","image""#, with: ""))
    }
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    private func day(_ days: Int, _ format: String) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "de_DE"); f.dateFormat = format
        return f.string(from: Calendar.current.date(byAdding: .day, value: days, to: .now)!)
    }
    private var page: [String] {
        ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Datum: \(day(-3, "dd.MM.yyyy"))", "Aktenzeichen 35502-0012345", "Ihr Antrag ist nicht vollständig.",
         "Bitte senden Sie uns Ihren Einkommensnachweis bis zum \(day(26, "dd.MM.yyyy")).", "Gegen diesen Bescheid können Sie innerhalb von zwei Wochen Widerspruch erheben.", "Sie erreichen uns unter 030 555 0142."]
    }
    private var said: String {
        func item(_ kind: String, _ label: String, _ words: String, _ more: [String: String], _ quote: String) -> [String: String] { ["kind": kind, "label": label, "words": words, "quote": quote].merging(more) { $1 } }
        let all: [String: Any] = ["sender": page[0], "date": day(-3, "yyyy-MM-dd"), "date_quote": page[2], "country": "DE", "country_quote": page[1], "about": "Your application is not complete. The office needs proof of your income.", "items": [
            item("do", "send", "Send proof of income", ["last_day": day(26, "yyyy-MM-dd")], page[5]), item("may", "answer", "Object to the decision", ["last_day": "", "period": "2 weeks", "from": "letter"], page[6]),
            item("contact", "phone", "", ["value": "030 555 0142"], page[7]),
        ]]
        return String(decoding: try! JSONSerialization.data(withJSONObject: all), as: UTF8.self)
    }
    /// Scans the letter and waits for its card.
    private func scan() throws {
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor(white: 0.94, alpha: 1).setFill(); c.fill(box)
            c.cgContext.rotate(by: 0.015)
            for (i, l) in page.enumerated() { (l as NSString).draw(at: CGPoint(x: 100, y: 150 + i * 56), withAttributes: [.font: UIFont.systemFont(ofSize: 23)]) }
        }.write(to: file)
        app.launchEnvironment["CABOOSE_CAMERA"] = file.path()
        server.add(.words(said))
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("You can: Object to the decision")
    }

    func testALetterSaysWhatItWantsAndReminds() throws {
        app.launchEnvironment["CABOOSE_NOTICE_SECONDS"] = "5"
        try scan()
        seen("Counted for Germany: 2 weeks from the date of the letter"); shot("card")
        XCTAssertFalse(server.chats[0].body.contains("data:image"), "the server gets no picture")
        tap("Another date"); seen("The date of the letter"); shot("another-date")
        button("Close").tap()
        tap("Done: Object to the decision"); seen("Not done after all")
        XCTAssert(app.staticTexts["Send proof of income"].waitForExistence(timeout: patience), "the next step stands on top"); shot("one-done")
        tap("How this was read"); seen("The words were read on this phone."); shot("card-end")
        tap("Remind me")
        // iOS asks about notices once for each install, and another test may have been first.
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        seen("Reminders: ")
        XCUIDevice.shared.press(.home)
        let home = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let notice = home.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Last day today: something in a letter.'")).firstMatch
        XCTAssert(notice.waitForExistence(timeout: patience), "no notice came"); shot("reminder")
        notice.press(forDuration: 1.5)
        let done = home.buttons["Done"].firstMatch
        XCTAssert(done.waitForExistence(timeout: patience)); shot("reminder-open"); done.tap()
        app.activate()
        seen("Nothing more reminds you of it."); seen("Send proof of income"); shot("all-done")
    }
    func testAnAnswerIsWrittenAndTheCalendarAsks() throws {
        try scan()
        // The button is under the edge of the text box first, where a tap would not reach it.
        app.swipeUp(); tap("Put 2 days into the calendar"); seen("Last day: Send proof of income"); shot("calendar"); tap("Not now")
        server.add(.words("Sehr geehrte Damen und Herren, anbei mein Nachweis."))
        tap("Write an answer"); seen("Sehr geehrte Damen und Herren"); shot("answer")
        XCTAssert(server.chats[1].body.contains("35502-0012345"), "the letter goes along as a file")
    }
    func testInTheLargestTextTheCardStartsWithWhatAndWhen() throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        try scan()
        XCTAssert(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'You can: Object'")).firstMatch.isHittable, "the top of the card is on the screen")
        shot("largest-1")
        for i in 2...8 { app.swipeUp(velocity: .slow); shot("largest-\(i)") }
    }
}
