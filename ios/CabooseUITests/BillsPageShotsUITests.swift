import XCTest

/// Pictures of every screen of the page of Your bills, in the order of its design, light and dark, at the normal and the largest text. All
/// companies, sums and mails are invented, see `Debug.seedBillsPage`. The same as `BillsPageShotsUiTest` of the Android app.
final class BillsPageShotsUITests: BillsWalk {
    // Five walks for each text size, so that each stays in the time of one test also on a busy Mac.
    private func bills(_ size: String) {
        tag = size
        open("page", "To pay next"); shot("01-page")
        for (n, s) in ["not counted", "All bills", "Mail checked"].enumerated() { bring(any(s)); shot("01-page-\(n + 2)") }
        tap("All bills", then: "Medical"); shot("02-all"); bring(with("Taxes")); shot("02-all-2"); back()
        open("page", "To pay next"); tap("3 senders", then: "Tap a mail to read it first"); shot("06-ask")
        tap("It is a bill: Willow Vet", then: "Willow Vet is a bill"); tap("Not a bill: Harbour Choir", then: "Harbour Choir: not a bill"); app.swipeDown(); app.swipeDown(); shot("07-asked")
        tap("Add the day", then: "Until when"); shot("09-day")
    }
    private func amount(_ size: String) {
        tag = size
        open("page", "To pay next"); tap("Fern Street Garage", then: "What is the total?"); app.textFields["The total"].firstMatch.typeText("240.90")
        shot("08-amount")
        // Save can be reached over the keys. The bar on the keys does not name its button to a test, so there the place is tapped.
        if size == "large" { app.toolbars.element(boundBy: app.toolbars.count - 1).coordinate(withNormalizedOffset: CGVector(dx: 0.86, dy: 0.5)).tap() } else {
            let save = app.buttons["Save"].firstMatch
            XCTAssert(save.isHittable && save.frame.maxY <= app.keyboards.keys["1"].firstMatch.frame.minY, "Save is under the keys"); save.tap()
        }
        seen("Saved: 240.90 EUR")
    }
    private func one(_ size: String) {
        tag = size
        for (name, bill) in [("12-reminder", "Alder Dental"), ("13-taken", "Tidewater Internet"), ("10-upi", "Bluebird Mobile"), ("11-link", "Lakeside Storage")] {
            open("page", "To pay next")
            if name == "13-taken" { bring(any("Mail checked")); app.buttons.matching(NSPredicate(format: "label BEGINSWITH '3 more'")).firstMatch.tap() }
            if name == "10-upi" || name == "11-link" { tap("2 more", then: "Bluebird Mobile") }
            tap(bill, then: "Papers"); shot(name); app.swipeUp(); shot("\(name)-2")
        }
    }
    private func looks(_ size: String) {
        tag = size
        open("page", "To pay next"); tap("Add a bill", then: "Photo"); shot("17-add")
        open("page", "To pay next"); tap("Mail checked", then: "Where to look"); shot("16-where"); tap("Read, but no bill", then: "Which mail is it?"); shot("18-find-before")
        let field = app.searchFields["Sender or subject"].firstMatch
        field.tap(); field.typeText("roof"); app.buttons["Search"].firstMatch.tap(); XCTAssert(any("Work done").waitForExistence(timeout: patience)); shot("18-find")
        open("page", "To pay next"); tap("Mail checked", then: "Where to look"); for _ in 0..<3 { app.swipeUp() }; shot("16-where-2")
    }
    private func mails(_ size: String) {
        tag = size
        open("page-started", "Looking through your mail"); shot("03-started"); app.swipeUp(); shot("03-started-2")
        open("page-halfway", "Looking through your mail"); shot("04-halfway"); app.swipeUp(); shot("04-halfway-2")
        open("page-done", "All read"); shot("05-done"); app.swipeUp(); shot("05-done-2"); app.swipeDown(); app.swipeDown(); tap("Look at them", then: "Older bills"); shot("05-old")
        tap("Birch Joinery", then: "Not paid yet"); shot("05-old-bill")
        open("page-nothing", "No bills in your mail"); shot("14-nothing"); app.swipeUp(); shot("14-nothing-2")
        open("page-no-mail", "Find your bills"); wordsAbove("lena@harbour.example"); shot("15-no-mail"); app.swipeUp(); shot("15-no-mail-2")
    }
    /// The bills of a mail that the person said is paid: the page asks which, and the page of each one has no way to pay before the answer.
    private func asked(_ size: String) {
        tag = size
        open("page-asked", "To pay next"); bring(any("84.00")); shot("19-asked"); bring(any("not counted")); shot("19-asked-2")
        // The pictures left the page below that row, and a row above the screen is not drawn.
        for _ in 0..<4 where !with("84.00").exists { app.swipeDown() }
        tap("84.00", then: "Not paid yet"); XCTAssert(!any("bank app").exists && !any("Other ways").exists, "a way to pay before the answer"); shot("20-asked-bill")
        app.buttons["I paid it"].firstMatch.tap(); seen("Paid 12 Dec, you said"); shot("20-asked-paid")
    }
    /// A plain bill is to pay next, and each reason to look at a sum has its own sentence.
    private func checks(_ size: String) {
        tag = size
        open("page-checks", "To pay next"); shot("21-page"); bring(any("not counted")); shot("21-page-2")
        for (name, bill, says) in [("21-plain", "Fennel Dental", "Papers"),
                                   ("22-readings", "Marsh Energy", "two different totals"),
                                   ("23-currency", "Cliff Telecom", "two different currencies"),
                                   ("24-totals", "Stone Builders", "more than one total"),
                                   ("29-sums", "Oak Kennels", "more than one sum"), ("25-several", "Vale Water", "more than one payment"),
                                   ("26-account", "Reed Insurance", "two different accounts"),
                                   ("27-credit", "Dune Books", "credit note"),
                                   ("28-collected", "Moor Gym", "taken from your account")] {
            open("page-checks", "To pay next"); self.bill(bill, then: says); shot(name)
        }
    }
    /// The receipt of a bill, and a bill with the same number and another sum or day: is it the same bill? The answer joins them, and Undo parts them.
    private func same(_ size: String) {
        tag = size
        for (name, seed, says) in [("31-receipt", "page-same", "for the same amount."), ("33-sum", "page-sum", "but another amount."), ("33-day", "page-day", "but another day to pay by.")] {
            open(seed, "Have a look"); shot("\(name)-page"); tap("May be the same bill", then: says); shot(name)
            let yes = app.buttons["These papers are the same bill"]; bring(yes); shot("\(name)-2")
            yes.tap(); seen("Joined to the bill"); app.buttons["Undo"].firstMatch.tap(); seen(says)
        }
    }
    /// With another account the page says so, and neither bill, its row or its card can be paid before the answer. Then the page says that the account is new.
    private func account(_ size: String) {
        tag = size
        func unpaid(_ place: String) { for way in ["Open in my bank app", "Show the code", "Copy details"] { XCTAssert(!any(way).exists, "\(way) on \(place) before the answer") } }
        open("page-account", "Have a look"); XCTAssert(!any("Pay Fennel Dental").exists); shot("33-account-row")
        tap("Look at the bill of Fennel Dental", then: "Is this the same bill?"); shot("33-account-other"); bring(app.buttons["I paid it"].firstMatch); unpaid("the page of the older bill"); back()
        tap("May be the same bill", then: "Check it before you pay."); shot("33-account"); bring(app.buttons["I paid it"].firstMatch); unpaid("the page"); shot("33-account-2")
        let yes = app.buttons["These papers are the same bill"]; bring(yes); yes.tap()
        seen("Joined to the bill"); seen("New account. Last time it ended in 000."); seen("Open in my bank app"); shot("33-account-same")
        // Where the account is copied or shown as a code, the same warning stands beside it.
        let warning = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "New account. Last time it ended in 000."))
        for (way, says, title, name) in [("Copy details", "Copy one", "Copy details", "35-copy"), ("Show the code", "Scan it with", "Payment code", "35-code")] {
            bring(any(way)); tap(way, then: says)
            XCTAssert(warning.allElementsBoundByIndex.contains { $0.isHittable }, "\(way) without the warning"); shot(name)
            let sheet = app.navigationBars[title]; sheet.buttons["Close"].tap(); XCTAssert(sheet.waitForNonExistence(timeout: patience), "\(title) is still there")
        }
        open("page-card", "Another paper may be about this bill"); unpaid("the card"); shot("33-card")
        tap("Look at the bill in Your bills", then: "Is this the same bill?")
        // The older bill is paid. Its receipt names no account, and still nothing is paid into the new one before the answer.
        open("page-paid", "Have a look"); XCTAssert(!any("Pay Fennel Dental").exists); shot("34-paid-row")
        tap("May be the same bill", then: "Check it before you pay."); shot("34-paid"); bring(app.buttons["I paid it"].firstMatch); unpaid("the page beside a paid bill"); shot("34-paid-2")
        open("page-paid-card", "Another paper may be about this bill"); unpaid("the card beside a paid bill"); shot("34-paid-card"); bring(app.buttons["Look at the bill in Your bills"].firstMatch); shot("34-paid-card-2")
        // The question is about the sum, and a third paper names another account.
        open("page-waits", "Have a look"); tap("May be the same bill", then: "but another amount."); bring(any("You can pay after your answer.")); unpaid("the page that asks about the sum"); shot("34-waits")
        // The first account is back after another one: it is not called new.
        open("page-back", "Fennel Dental"); bill("Fennel Dental", then: "Another paper of this bill names another account."); XCTAssert(!any("New account.").exists); shot("34-back")
    }
    /// Is it the same bill as a medical one? While the lock is shut neither page names the treatment or opens a paper.
    private func medical(_ size: String) {
        tag = size
        let shut = ["CABOOSE_LOCK": "on", "CABOOSE_LOCK_PROMPT": "no"], unlock = with("Unlock to open the papers")
        func closed(_ place: String) {
            XCTAssert(!any("treatment").exists, "\(place) names the treatment"); bring(unlock); XCTAssert(!any("treatment").exists, "\(place) names the treatment")
            unlock.tap(); XCTAssertFalse(with("Bill of").waitForExistence(timeout: 2), "\(place) opens a paper without the lock")
        }
        open("page-medical", "Have a look", shut); tap("May be the same bill", then: "The account is another one. Check it before you pay."); shot("35-medical-letter")
        let yes = app.buttons["These papers are the same bill"]; bring(yes); shot("35-medical-letter-2"); closed("the letter"); shot("35-medical-letter-3")
        open("page-medical", "Have a look", shut); tap("Look at the bill of Alder Dental", then: "Is this the same bill?"); shot("35-medical-bill"); closed("the bill")
        open("page-medical", "Have a look", ["CABOOSE_LOCK": "on"]); tap("May be the same bill", then: "Is this the same bill?"); bring(unlock); unlock.tap()
        bring(with("Bill of")); for _ in 0..<4 where !any("Is this about the same treatment?").exists { app.swipeDown() }; seen("Is this about the same treatment?")
        // The person answers, and the letter is a bill of its own section.
        open("page-medical", "Have a look", shut); tap("May be the same bill", then: "Is this the same bill?")
        let no = app.buttons.matching(NSPredicate(format: "label CONTAINS 'not the same bill'")).firstMatch; bring(no); no.tap(); bring(with("Bill of")); XCTAssertFalse(unlock.exists, "it is still under the lock")
    }
    func testMedicalNormal() { medical("normal") }
    func testMedicalLargest() { medical("large") }
    func testAccountNormal() { account("normal") }
    func testAccountLargest() { account("large") }
    func testSameNormal() { same("normal") }
    func testSameLargest() { same("large") }
    func testChecksNormal() { checks("normal") }
    func testChecksLargest() { checks("large") }
    func testAskedNormal() { asked("normal") }
    func testAskedLargest() { asked("large") }
    func testBillsNormal() { bills("normal") }
    func testBillsLargest() { bills("large") }
    func testAmountNormal() { amount("normal") }
    func testAmountLargest() { amount("large") }
    func testOneBillNormal() { one("normal") }
    func testOneBillLargest() { one("large") }
    func testMailsNormal() { mails("normal") }
    func testMailsLargest() { mails("large") }
    func testLooksNormal() { looks("normal") }
    func testLooksLargest() { looks("large") }
}
