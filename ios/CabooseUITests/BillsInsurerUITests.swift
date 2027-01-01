import XCTest

/// UI flows for insurer-shared bills, unstated-share gate, insurer-pays-all, later full-sum
/// reminders with unexpected fee, paid-full refund expected, medical lock gating, and
/// largest-text accessibility targets. Uses invented data from `Debug.seedBillsPage("page-insurer")`.
final class BillsInsurerUITests: BillsWalk {
    func testInsurerFlowsNormal() {
        tag = "normal"

        // Split share: card, owner payable, Who pays pill >= 44 pt, evidence sheet, and mark paid.
        open("page-insurer", "To pay next")
        XCTAssert(any("150.00").exists, "split share owner payable should appear")
        XCTAssert(any("Insurer rest (excluded)").exists || { bring(any("Insurer rest")); return any("Insurer rest").exists }())
        XCTAssert(any("Refunds waiting").exists)

        tap("Lantern Law", then: "Who pays this bill and source mail")
        XCTAssert(any("150.00\u{00A0}EUR of 1,840.00\u{00A0}EUR").exists)
        let pill = app.buttons["Who pays this bill and source mail"].firstMatch
        XCTAssert(pill.waitForExistence(timeout: patience))
        XCTAssertGreaterThanOrEqual(pill.frame.height, 44, "Who pays pill must be at least 44 pt tall")
        XCTAssertGreaterThanOrEqual(pill.frame.width, 44, "Who pays pill must be at least 44 pt wide")

        pill.tap()
        XCTAssert(any("Only stated sums count. Nothing is guessed.").waitForExistence(timeout: patience))
        XCTAssert(any("Your deductible for this matter is 150.00 EUR").exists)
        app.buttons["Close"].firstMatch.tap()

        let paidButton = with("I paid 150.00")
        bring(paidButton)
        paidButton.tap()
        XCTAssert(any("nothing left open.").waitForExistence(timeout: patience))

        // Unstated share: calm Have a look gate, Pay disabled until answered.
        open("page-insurer", "Have a look")
        tap("Roadway Cover", then: "Do you pay all of this bill?")
        XCTAssert(any("Not in spend totals until you answer.").exists)
        let disabledPay = app.buttons["Pay"].firstMatch
        XCTAssert(disabledPay.exists && !disabledPay.isEnabled, "Pay must stay disabled until answered")
        with("Nothing, the insurer pays").tap()
        app.buttons["Save answer"].firstMatch.tap()
        XCTAssert(any("0.00").waitForExistence(timeout: patience))
        XCTAssert(any("Insurer pays").exists)

        // Later full-sum reminder + unexpected fee: calm non-red card, mail approval sheet.
        open("page-insurer", "To pay next")
        tap("All bills", then: "One-off bills")
        bill("Bramwell Legal", then: "Sender asks for the rest: 1,690.00\u{00A0}EUR.")
        XCTAssert(any("Fee not assigned yet - check reminder").exists)
        XCTAssert(!any("Late,").exists, "Paid split-share bill must not reopen as Late")
        let write = with("Write to insurer")
        bring(write)
        write.tap()
        XCTAssert(app.buttons["Open in mail app"].waitForExistence(timeout: patience))
        let subjectField = app.textViews["Subject"].firstMatch.exists ? app.textViews["Subject"].firstMatch : app.textFields["Subject"].firstMatch
        let subject = subjectField.value as? String ?? ""
        XCTAssert(subject.contains("Remaining share for"), "Expected insurer draft subject, got: \(subject)")

        // Insurer pays all: 0.00 EUR yours, no payment button.
        open("page-insurer", "To pay next")
        tap("All bills", then: "One-off bills")
        bill("Northgate Glass", then: "Who pays this bill and source mail")
        XCTAssert(any("0.00").exists)
        XCTAssert(!any("Open in my bank app").exists)
        XCTAssert(!app.buttons["Pay"].exists)

        // Paid full - Refund expected: cash paid vs waiting refund, mark received.
        open("page-insurer", "To pay next")
        tap("All bills", then: "Medical")
        bill("Cedar Physio", then: "Waiting (separate)")
        XCTAssert(any("Paid full - Refund expected").exists)
        XCTAssert(any("Cash paid").exists)
        XCTAssert(any("336.00").exists)
        let gotRefund = with("Got the refund")
        bring(gotRefund)
        gotRefund.tap()
        XCTAssert(any("Refund received").waitForExistence(timeout: patience))

        // Locked medical bills hide treatment quotes in Who pays and refund views.
        let shut = ["CABOOSE_LOCK": "on", "CABOOSE_LOCK_PROMPT": "no"]
        open("page-insurer", "To pay next", shut)
        tap("All bills", then: "Medical")
        bill("Harbour Clinic", then: "Who pays this bill and source mail")
        let lockedPill = app.buttons["Who pays this bill and source mail"].firstMatch
        XCTAssert(lockedPill.waitForExistence(timeout: patience))
        lockedPill.tap()
        XCTAssert(any("Private medical paper").waitForExistence(timeout: patience))
        XCTAssert(!any("PT-44").exists && !any("physiotherapy").exists, "Medical quote must stay hidden while locked")
        app.buttons["Close"].firstMatch.tap()

        open("page-insurer", "To pay next", shut)
        tap("All bills", then: "Medical")
        bill("Cedar Physio", then: "Waiting (separate)")
        XCTAssert(any("Private medical paper").exists)
        XCTAssert(!any("knee rehabilitation").exists, "Refund treatment quote must stay hidden while locked")
    }

    func testInsurerLargestText() {
        tag = "large"
        open("page-insurer", "To pay next")
        tap("Lantern Law", then: "Who pays this bill and source mail")
        let pill = app.buttons["Who pays this bill and source mail"].firstMatch
        XCTAssert(pill.waitForExistence(timeout: patience))
        XCTAssertGreaterThanOrEqual(pill.frame.height, 44, "Who pays pill must stay at least 44 pt tall at largest text")
        XCTAssertGreaterThanOrEqual(pill.frame.width, 44, "Who pays pill must stay at least 44 pt wide at largest text")
        XCTAssert(any("150.00").exists)
    }
}
