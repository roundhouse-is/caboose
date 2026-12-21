import XCTest

/// The trip receipts picker with some rows ticked and some not, and the receipt details page, on the invented Lisbon trip.
final class ReceiptPickerShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "receipt-picker-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }

    private func run(large: Bool) {
        let size = large ? "largest" : "normal"
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripreceipts"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(size)
        app.launch()
        tap("Pick")
        XCTAssert(app.staticTexts["Tick the receipts that belong to this trip."].waitForExistence(timeout: patience), "picker sheet did not open")
        let checks = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Counts for this trip"))
        XCTAssert(checks.element(boundBy: 4).waitForExistence(timeout: patience), "checkboxes missing")
        let tickedChecks = checks.matching(NSPredicate(format: "value == %@", "ticked"))
        let untickedChecks = checks.matching(NSPredicate(format: "value == %@", "not ticked"))
        XCTAssertEqual(tickedChecks.count, 5, "expected five ticked receipts by default")
        XCTAssertEqual(untickedChecks.count, 1, "expected newsletter unticked by default")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label == %@ OR label BEGINSWITH %@", "Your ride receipt", "Your ride receipt,")).firstMatch.exists, "subject should stay off the picker list")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Unknown sender")).firstMatch.exists, "placeholder should never title a row")
        let newsletter = NSPredicate(format: "label == %@", "Your newsletter receipt, Newsletter, 8.40 EUR, Friday 19 March, 09:10")
        XCTAssert(app.descendants(matching: .any).matching(newsletter).firstMatch.waitForExistence(timeout: patience), "unknown merchant row should use its mail subject and keep kind and time")
        let taxi = NSPredicate(format: "label BEGINSWITH %@", "Taxis Lisboa, Ride, 14.20 EUR")
        func taxiRow() -> XCUIElement { app.descendants(matching: .any).matching(taxi).firstMatch }
        XCTAssert(taxiRow().waitForExistence(timeout: patience), "taxi row label missing")
        if !large {
            let expectedOrder = [
                "Kornhaus",
                "Harbour Ferry",
                "Pastelaria Sol",
                "Taxis Lisboa",
                "Nordlys Kafe",
                "Your newsletter receipt",
            ]
            let tops = expectedOrder.map { app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "\($0),")).firstMatch.frame.minY }
            for i in 0..<(tops.count - 1) {
                XCTAssertLessThan(tops[i], tops[i + 1], "\(expectedOrder[i]) must come before \(expectedOrder[i + 1])")
            }
        }
        lightAndDark { shot("sheet-\($0)-\(size)") }
        let add = app.buttons["Add selected"].firstMatch
        let height = app.windows.firstMatch.frame.height
        for _ in 0..<12 where !(add.exists && add.isHittable && add.frame.maxY < height - 12) { app.swipeUp() }
        XCTAssert(add.exists && add.isHittable, "Add selected missing")
        XCTAssert(app.staticTexts["5 receipts, 126.64 EUR"].exists, "running total missing")
        lightAndDark { shot("sheet-\($0)-\(size)-end") }
        let row = taxiRow()
        for _ in 0..<16 where !(row.exists && row.isHittable && row.frame.minY > 120) { app.swipeDown() }
        XCTAssert(row.exists && row.isHittable, "first row missing after scroll")
        row.tap()
        XCTAssert(app.staticTexts["Date and time"].waitForExistence(timeout: patience), "details did not open")
        XCTAssert(app.staticTexts["Place"].exists, "place missing")
        XCTAssert(app.staticTexts["Your ride receipt"].exists, "subject missing on details")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Taxis Lisboa Place:")).firstMatch.exists, "squashed snippet should be gone")
        lightAndDark { shot("details-\($0)-\(size)") }
        let open = app.buttons["Open the mail"].firstMatch
        let choiceLabel = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Counts for this trip")).firstMatch
        for _ in 0..<12 where !(open.exists && open.isHittable && open.frame.maxY < height - 12) { app.swipeUp() }
        XCTAssert(open.exists && open.isHittable, "Open the mail missing")
        lightAndDark { shot("details-\($0)-\(size)-end") }
        for _ in 0..<8 where !(choiceLabel.exists && choiceLabel.frame.maxY < height - 12) {
            app.swipeUp()
            RunLoop.current.run(until: .now + 0.3)
        }
        XCTAssert(choiceLabel.exists && choiceLabel.frame.maxY < height - 12, "choice missing")
        app.swipeUp()
        RunLoop.current.run(until: .now + 1)
        lightAndDark { shot("details-\($0)-\(size)-choice") }
        for _ in 0..<12 where !(open.exists && open.isHittable) { app.swipeDown() }
        XCTAssert(open.exists && open.isHittable, "Open the mail missing after scroll")
        open.tap()
        XCTAssert(app.buttons["Back to the receipt"].waitForExistence(timeout: patience), "mail did not open")
        XCTAssert(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Thank you.")).firstMatch.waitForExistence(timeout: patience), "mail text missing")
        lightAndDark { shot("mail-\($0)-\(size)") }
    }

    func testNormal() { run(large: false) }
    func testLargest() { run(large: true) }
}
