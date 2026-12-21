import XCTest

/// Screenshots of a trip folder with one hand-added paper and no mailbox, and with a failing connected mailbox. All data is invented.
final class NoMailFolderShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = "ios-\(name)"
        a.lifetime = .keepAlways
        add(a)
    }

    private func swipeUntil(_ test: () -> Bool) {
        for _ in 0..<36 where !test() {
            let a = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72))
            let b = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55))
            a.press(forDuration: 0.1, thenDragTo: b)
        }
    }

    private func run(seed: String, state: String, large: Bool) {
        let size = large ? "largest" : "normal"
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchArguments += textSize(size)
        app.launch()
        seen("Bergen trip")
        let noMailYet = app.staticTexts.matching(NSPredicate(format: "label CONTAINS[c] %@", "No mail yet")).firstMatch
        let noMailsYet = app.staticTexts.matching(NSPredicate(format: "label CONTAINS[c] %@", "No mails yet")).firstMatch
        XCTAssertFalse(noMailYet.exists, "should not say No mail yet")
        XCTAssertFalse(noMailsYet.exists, "should not say No mails yet")
        let winH = app.windows.firstMatch.frame.height
        let bookingChip = app.buttons["Booking number QK4P2M"].firstMatch
        let orderChip = app.buttons["Order number 914-5521873306(2)"].firstMatch
        if state == "nomail" {
            XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS[c] %@", "Mail is not connected")).firstMatch.exists)
            XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS[c] %@", "Mail checked")).firstMatch.exists)
            XCTAssertFalse(app.buttons["Look now"].exists)
            XCTAssertFalse(app.buttons["Try again"].exists)
            lightAndDark { shot("\(state)-\($0)-\(size)-top") }
            if large {
                let stands = app.staticTexts["1 paper."].firstMatch
                swipeUntil { stands.exists && orderChip.exists && bookingChip.exists && stands.frame.maxY <= winH - 60 && orderChip.frame.minY >= 120 && bookingChip.frame.maxY <= winH - 60 }
                lightAndDark { shot("\(state)-\($0)-\(size)-mid") }
            }
            XCTAssertTrue(bookingChip.exists && orderChip.exists, "both key number chips should show")
            XCTAssertFalse(bookingChip.frame.intersects(orderChip.frame), "chips must not touch: \(bookingChip.frame) vs \(orderChip.frame)")
            let connect = app.buttons["Connect mail"].firstMatch
            swipeUntil { connect.exists && connect.isHittable }
            XCTAssertTrue(connect.exists, "Connect mail should be reachable")
            lightAndDark { shot("\(state)-\($0)-\(size)-bottom") }
        } else {
            let warn = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Your mailbox could not be reached. New mails may be missing here.")).firstMatch
            XCTAssertTrue(warn.waitForExistence(timeout: patience), "failing mailbox warning should show")
            lightAndDark { shot("\(state)-\($0)-\(size)-top") }
            if large {
                let stands = app.staticTexts["1 paper."].firstMatch
                swipeUntil { stands.exists && orderChip.exists && bookingChip.exists && stands.frame.maxY <= winH - 60 && orderChip.frame.minY >= 120 && bookingChip.frame.maxY <= winH - 60 }
                lightAndDark { shot("\(state)-\($0)-\(size)-mid") }
            }
            XCTAssertTrue(bookingChip.exists && orderChip.exists, "both key number chips should show")
            XCTAssertFalse(bookingChip.frame.intersects(orderChip.frame), "chips must not touch: \(bookingChip.frame) vs \(orderChip.frame)")
            let look = app.buttons["Look for new mails now"].firstMatch
            swipeUntil { look.exists && look.isHittable }
            XCTAssertTrue(look.exists, "Look now should be reachable")
            lightAndDark { shot("\(state)-\($0)-\(size)-bottom") }
        }
    }

    func testNoMailNormal() { run(seed: "tripnomail", state: "nomail", large: false) }
    func testNoMailLargest() { run(seed: "tripnomail", state: "nomail", large: true) }
    func testFailMailNormal() { run(seed: "tripfailmail", state: "failmail", large: false) }
    func testFailMailLargest() { run(seed: "tripfailmail", state: "failmail", large: true) }
}
