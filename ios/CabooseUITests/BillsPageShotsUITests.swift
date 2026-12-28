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
        seen("240.90 EUR saved")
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
        open("page", "To pay next"); app.navigationBars.buttons["Add"].firstMatch.tap(); XCTAssert(any("Add to Your bills").waitForExistence(timeout: patience)); shot("17-add")
        open("page", "To pay next"); tap("Mail checked", then: "Where to look"); shot("16-where"); tap("Read, but no bill", then: "Read, but no bill"); shot("18-no-bill")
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
        app.buttons["I paid it"].firstMatch.tap(); seen("Paid 12 Dec"); shot("20-asked-paid")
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
            yes.tap(); seen("joined to the bill"); app.buttons["Undo"].firstMatch.tap(); seen(says)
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
        seen("joined to the bill"); seen("New account. Last time it ended in 000."); seen("Open in my bank app"); shot("33-account-same")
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
    /// A part of a bill is paid: by a receipt, and by the word of the person.
    private func parts(_ size: String) {
        tag = size
        // At the largest text Save stands on the keys. The bar there does not name its button to a test, so the place is tapped.
        func keep() {
            let save = app.buttons["Save"].firstMatch
            if size == "large" { app.toolbars.element(boundBy: app.toolbars.count - 1).coordinate(withNormalizedOffset: CGVector(dx: 0.86, dy: 0.5)).tap() }
            else { XCTAssert(save.isHittable && save.frame.maxY <= app.keyboards.keys["1"].firstMatch.frame.minY, "Save is under the keys"); save.tap() }
        }
        open("page-part", "Have a look"); tap("May be the same bill", then: "Is this the same bill?"); shot("60-receipt")
        let yes = app.buttons["These papers are the same bill"]; bring(yes); shot("60-receipt-2"); yes.tap()
        seen("joined to the bill"); seen("20.00 of 48.50 paid"); shot("60-receipt-joined")
        open("page-same", "Have a look"); tap("Fennel Dental", then: "Is this the same bill?"); let no = app.buttons["These papers are not the same bill"]; bring(no); no.tap(); back(); bill("Fennel Dental", then: "I paid a part")
        bring(with("I paid a part")); shot("61-ways"); tap("I paid a part", then: "How much did you pay?")
        let field = app.textFields["The part you paid"]; XCTAssert(field.waitForExistence(timeout: patience)); field.tap(); field.typeText("90"); seen("That is more than"); shot("61-more")
        field.typeText(XCUIKeyboardKey.delete.rawValue + XCUIKeyboardKey.delete.rawValue + "20"); keep()
        seen("20.00 of 48.50 paid"); app.buttons["Undo"].firstMatch.tap(); XCTAssert(any("20.00 of 48.50 paid").waitForNonExistence(timeout: patience), "Undo left the part")
        tap("I paid a part", then: "How much did you pay?"); field.tap(); field.typeText("20"); keep(); seen("20.00 of 48.50 paid"); shot("61-part"); app.swipeUp(); shot("61-part-2")
        app.swipeDown(); app.buttons["More for this bill"].firstMatch.tap(); seen("Take back the part you paid"); shot("61-menu", page: false); with("Take back the part you paid").tap()
        XCTAssert(any("20.00 of 48.50 paid").waitForNonExistence(timeout: patience), "the part is still there"); app.buttons["Undo"].firstMatch.tap(); seen("20.00 of 48.50 paid"); back(); bring(any("20.00 of 48.50 paid")); shot("61-page")
        open("page-part-card", "20.00 of 48.50 paid"); XCTAssert(!any("Open in my bank app").exists, "the whole sum can still be paid"); shot("61-card"); tap("Pay what is left", then: "Open in my bank app"); XCTAssert(any("28.50").exists || any("28,50").exists, "the card does not ask for the rest"); XCTAssert(!any("Typed by you").exists, "nobody typed the rest"); shot("61-card-left")
        open("page-part-back", "was taken back"); for way in ["Open in my bank app", "I paid it"] { XCTAssert(!any(way).exists, "\(way) for a part of the whole bill") }; shot("61-card-back"); tap("Pay the whole sum", then: "Open in my bank app"); XCTAssert(any("48.50").exists || any("48,50").exists, "the card does not ask for the whole sum")
        open("page-part-dollars", "Fennel Dental"); bill("Fennel Dental", then: "nothing is taken off"); shot("63-dollars")
    }
    /// A card in a chat waits for this answer, so a closed folder takes it too.
    private func closed(_ size: String) {
        tag = size
        open("page-closed", "Fennel Dental"); bill("Fennel Dental", then: "Is this the same bill?"); shot("62-closed")
        let yes = app.buttons["These papers are the same bill"]; bring(yes); shot("62-closed-2"); yes.tap(); seen("joined to the bill"); shot("62-closed-joined")
        app.buttons["Undo"].firstMatch.tap(); seen("Is this the same bill?")
        for way in ["I paid it", "Open in my bank app", "Copy details"] { XCTAssert(!any(way).exists, "\(way) in a closed folder") }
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
        open("page-medical", "Have a look", shut); bring(any("1 invoice, nothing to pay")); tap("Invoices you sent", then: "Others pay these to you"); seen("187.40"); XCTAssert(!any("Ann Muster").exists && !any("Alder").exists, "the invoice that was sent names somebody"); shot("35-medical-sent")
        open("page-medical", "Have a look", ["CABOOSE_LOCK": "on"]); tap("May be the same bill", then: "Is this the same bill?"); bring(unlock); unlock.tap()
        bring(with("Bill of")); for _ in 0..<4 where !any("Is this about the same treatment?").exists { app.swipeDown() }; seen("Is this about the same treatment?")
        // The person answers, and the letter is a bill of its own section.
        open("page-medical", "Have a look", shut); tap("May be the same bill", then: "Is this the same bill?")
        let no = app.buttons.matching(NSPredicate(format: "label CONTAINS 'not the same bill'")).firstMatch; bring(no); no.tap(); bring(with("Bill of")); XCTAssertFalse(unlock.exists, "it is still under the lock")
    }
    /// An invoice that the person may have sent: the question, both answers and the way back, and a bill that names nobody.
    private func sent(_ size: String) {
        tag = size
        open("page-sent", "To pay next"); XCTAssert(any("12,450.00").exists); shot("36-page"); bring(any("not counted")); shot("36-page-2"); bring(any("1 invoice, nothing to pay")); shot("36-page-3")
        open("page-sent", "To pay next"); bring(any("Did you send this invoice?")); tap("Did you send this invoice?", then: "Yes, I sent it"); XCTAssert(!any("Open in my bank app").exists && !any("I paid it").exists, "a way to pay before the answer"); shot("37-question")
        let yes = app.buttons["Yes, I sent it"].firstMatch, no = app.buttons["No, I have to pay it"].firstMatch
        bring(no); shot("37-question-2"); no.tap(); seen("Open in my bank app"); shot("37-no"); app.buttons["Undo"].firstMatch.tap(); seen("Did you send this invoice?")
        bring(yes); yes.tap(); seen("kept under Invoices you sent"); shot("38-kept")
        // At the largest text the line with Undo covers the middle of the list, and a swipe on it moves nothing.
        XCTAssert(app.buttons["Undo"].firstMatch.waitForNonExistence(timeout: 40)); bring(any("2 invoices, nothing to pay")); tap("Invoices you sent", then: "From Beispiel Studio OU"); shot("38-sent")
        app.buttons["The invoice to Muster GmbH is a bill I have to pay"].firstMatch.tap(); seen("it is a bill to pay"); shot("38-sent-back")
        open("page-sent", "To pay next"); bring(any("Caboose could not read who it is from")); tap("Caboose could not read who it is from", then: "Papers"); shot("39-nameless"); app.swipeUp(); shot("39-nameless-2")
        open("page-sent", "To pay next"); bring(any("There may be nothing to pay")); tap("There may be nothing to pay", then: "Do you have to pay this?"); seen("This may be paid already."); XCTAssert(!any("Open in my bank app").exists, "a way to pay before the answer"); shot("41-paid-already")
        let paid = app.buttons["It is paid"].firstMatch; bring(paid); shot("41-paid-already-2"); paid.tap(); seen("marked paid")
        open("page-sent", "To pay next"); tap("Gable Roofing", then: "Papers"); shot("40-large"); app.buttons["More for this bill"].firstMatch.tap(); seen("I sent this invoice"); shot("40-menu")
        let mine = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'I sent this invoice'")).firstMatch; bring(mine); mine.tap(); seen("kept under Invoices you sent"); app.buttons["Undo"].firstMatch.tap(); bring(any("Gable Roofing"))
    }
    /// An answer about one bill counts for the others of the company: the receipt, the bill that follows, its menu and the way back.
    private func answers(_ size: String) {
        tag = size
        let more = app.buttons["More for this bill"].firstMatch, take = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Take back your answer'")).firstMatch
        func answer(_ word: String) { let b = app.buttons[word].firstMatch; bring(b); b.tap() }
        open("page-answers", "Have a look"); bill("Riverside Energy", then: "There is no day"); answer("There is no day"); seen("Also for 2 other bills of Riverside Energy"); shot("50-receipt")
        back(); bill("91.20", then: "as you said for another bill of Riverside Energy"); shot("51-follows"); more.tap(); XCTAssert(take.waitForExistence(timeout: patience)); shot("51-menu")
        take.tap(); seen("your answer is taken back"); seen("There is no day"); shot("51-back"); app.buttons["Undo"].firstMatch.tap(); seen("as you said for another bill of Riverside Energy")
        open("page-answers", "Have a look"); bill("Moor Gym", then: "It is taken by itself"); answer("It is taken by itself"); seen("Also for 1 other bill of Moor Gym"); shot("52-taken")
        open("page-answers", "Have a look"); bill("Dune Books", then: "Nothing to pay"); answer("Nothing to pay"); seen("Also for 1 other bill of Dune Books"); shot("53-nothing")
        back(); for _ in 0..<4 where !with("Mail checked").isHittable { app.swipeDown() }; tap("Mail checked", then: "Where to look"); tap("Read, but no bill", then: "Read, but no bill"); seen("Nothing to pay, as you said"); shot("53-no-bill")
        with("Nothing to pay, as you said").press(forDuration: 1.2); XCTAssert(take.waitForExistence(timeout: patience)); shot("53-menu", page: false); take.tap(); seen("your answer is taken back"); shot("53-back")
    }
    /// The older bill is named on its card, and a sum without a currency stands by itself and opens the bill where it is typed.
    private func names(_ size: String) {
        tag = size
        open("page-names", "To pay next"); bring(any("Nordlicht Strom")); shot("60-older"); bring(app.buttons["It is paid"].firstMatch); shot("60-older-2"); bring(any("currency not read")); shot("61-coinless")
        tap("currency not read", then: "Add the currency"); shot("62-coinless-bill"); bring(app.buttons["Add the currency"].firstMatch); app.buttons["Add the currency"].firstMatch.tap(); seen("Which currency is it?"); app.textFields["The currency, three letters"].firstMatch.typeText("eur"); shot("62-currency")
        app.buttons["Save"].firstMatch.tap()
        seen("currency EUR saved"); seen("The currency: you typed it."); seen("Paid 11 Dec"); shot("62-saved")
    }
    /// A bill that names nobody gets a name, is called no bill and stands where it can come back, and two ways of writing one company are asked about.
    private func noBill(_ size: String) {
        tag = size
        open("page-names", "To pay next"); bring(any("currency not read")); tap("currency not read", then: "Nobody could read whom this bill is from."); shot("63-nameless"); app.buttons["Add the name"].firstMatch.tap(); seen("Whom is this bill from?")
        app.textFields["The name of the bill"].firstMatch.typeText("Harbour Works"); shot("64-name")
        app.buttons["Save"].firstMatch.tap()
        seen("named Harbour Works"); seen("You typed the name."); shot("64-named")
        let none = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Not a bill'")).firstMatch
        app.buttons["More for this bill"].firstMatch.tap(); XCTAssert(none.waitForExistence(timeout: patience)); shot("65-menu"); none.tap(); seen("It is under Read, but no bill"); XCTAssert(app.buttons["Undo"].exists && any("Your bills").exists && !any("no longer in the folder").exists); shot("65-gone")
        for _ in 0..<4 where !with("Mail checked").exists { app.swipeDown() }; XCTAssert(!any("currency not read").exists); tap("Mail checked", then: "Where to look"); tap("Read, but no bill", then: "Read, but no bill"); seen("Not a bill, as you said."); shot("66-no-bill")
        open("page-names", "To pay next"); bring(any("May be the same bill as another one")); tap("May be the same bill as another one", then: "Is this the same bill?"); shot("67-twice")
        let same = app.buttons["These papers are the same bill"].firstMatch; bring(same); shot("67-twice-2"); same.tap(); seen("joined to the bill"); shot("67-joined")
    }
    func testNoBillNormal() { noBill("normal") }
    func testNoBillLargest() { noBill("large") }
    func testNamesNormal() { names("normal") }
    func testNamesLargest() { names("large") }
    func testAnswersNormal() { answers("normal") }
    func testAnswersLargest() { answers("large") }
    func testSentNormal() { sent("normal") }
    func testSentLargest() { sent("large") }
    func testMedicalNormal() { medical("normal") }
    func testMedicalLargest() { medical("large") }
    func testPartsNormal() { parts("normal") }
    func testPartsLargest() { parts("large") }
    func testClosedNormal() { closed("normal") }
    func testClosedLargest() { closed("large") }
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
