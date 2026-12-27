import XCTest

/// The trip with two invented tickets, at a day and a time.
class TicketDayTest: ScreenTest {
    let wayOut = "Show the ticket for the 13:14 train to Nordhafen Hbf"
    let wayBack = "Show the ticket for the 11:03 train to Ammerfeld Hbf"
    /// As the page writes a date, with a no-break space.
    let other = "Way back, Sun 14\u{00A0}Feb"
    let step = "I have one: Get a ticket for the 18:09 train to Tindvik"
    let line = "This ticket does not cover the 18:09 train to Tindvik."

    func launch(_ day: String, _ time: String, _ size: String = "normal", seed: String = "ticketday") {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = seed
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = day
        app.launchEnvironment["CABOOSE_SEED_TIME"] = time
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(size)
        app.launch()
    }
    func holding(_ s: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", s)).firstMatch }
    /// Vision reads the codes of both papers first, so this wait is for real work of the phone.
    func ready(_ s: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        XCTAssert(holding(s).waitForExistence(timeout: slowPatience), "\(s) is not there", file: file, line: line)
    }
    func reach(_ e: XCUIElement, _ file: StaticString = #filePath, _ line: UInt = #line) {
        for _ in 0..<24 where !(e.exists && e.isHittable) {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4)))
        }
        XCTAssert(e.exists && e.isHittable, "\(e) is not reachable", file: file, line: line)
    }
    func turn(_ way: UIDeviceOrientation) {
        addTeardownBlock { @MainActor in XCUIDevice.shared.orientation = .portrait }
        XCUIDevice.shared.orientation = way
        let turned = expectation(for: NSPredicate { [app] _, _ in (app.frame.width > app.frame.height) == way.isLandscape }, evaluatedWith: nil)
        wait(for: [turned], timeout: patience)
        screenAtRest()
    }
    func openTicket(_ name: String) {
        let b = app.buttons[name]
        reach(b); b.tap()
        XCTAssert(app.buttons["Close"].waitForExistence(timeout: patience), "the full screen did not open")
    }
}

/// The ticket of the next booking, from the stored folder to the open full screen.
final class TicketDayUITests: TicketDayTest {
    func testShowTicketOpensTheFullScreenAtTheCodeOfTheTrain() {
        launch("2027-02-09", "10:00")
        ready(wayOut)
        XCTAssertFalse(holding("Way out, today").exists, "the ticket of the next train stands only on its card")
        openTicket(wayOut)
        for s in ["The code to scan", "Way out, today", "Train ICE 9903 to Nordhafen Hbf", "Mara Beispiel, 2 people, coach 23, seats 51 and 53", "Also have ready", "Photo ID", "Order number 700100200300", "Pass 1 of 2"] {
            XCTAssert(holding(s).waitForExistence(timeout: patience), "\(s) is not on the full screen")
        }
        app.buttons["Next pass"].tap()
        XCTAssert(holding("Pass 2 of 2").waitForExistence(timeout: patience))
        XCTAssert(holding("Train ICE 9598 to Ammerfeld Hbf").waitForExistence(timeout: patience))
    }

    func testShowTicketOfTheNoticeOpensTheFullScreenAtItsTicket() {
        launch("2027-02-09", "10:00", seed: "ticketdaynotice")
        ready("Pass 2 of 2")
        XCTAssert(holding("Train ICE 9598 to Ammerfeld Hbf").waitForExistence(timeout: patience))
        app.buttons["Close"].tap()
        XCTAssert(holding("Pass 2 of 2").waitForNonExistence(timeout: patience), "it opens once")
        XCTAssert(app.buttons[wayOut].waitForExistence(timeout: patience))
    }

    func testOnTheWayBackTheFullScreenOpensAtTheWayBack() {
        launch("2027-02-14", "11:30")
        ready(wayBack)
        openTicket(wayBack)
        XCTAssert(holding("Pass 2 of 2").waitForExistence(timeout: patience))
        XCTAssert(holding("Way back, today").waitForExistence(timeout: patience))
    }

    func testATrainThatIsNotCoveredHasNoTicketAndIHaveOneIsUndone() {
        launch("2027-02-09", "18:00")
        ready("Way out, today")
        XCTAssertFalse(holding("Show the ticket").exists, "a train that is not covered has no Show ticket")
        XCTAssert(holding(line).exists)
        let have = app.buttons[step]
        reach(have); have.tap()
        XCTAssert(have.waitForNonExistence(timeout: patience))
        let undo = app.buttons["Undo"].firstMatch
        XCTAssert(undo.waitForExistence(timeout: patience)); undo.tap()
        XCTAssert(have.waitForExistence(timeout: patience), "Undo brings the step back")
    }

    /// A row of the page once kept its height from before the code was read, and the code shrank into it.
    func testTheCodesKeepTheirSize() {
        for size in ["normal", "largest"] {
            launch("2027-02-09", "10:00", size)
            ready(wayOut)
            let codes = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "The code to scan"))
            XCTAssert(codes.firstMatch.waitForExistence(timeout: patience))
            // The code on the card has at most 220 points and 12 around it, that of the other ticket the whole width.
            func sizes() -> [CGSize] { screenAtRest(); return codes.allElementsBoundByIndex.map(\.frame.size) }
            for s in sizes() { XCTAssertGreaterThan(s.height, 235, "a code on the first screen, \(size)") }
            reach(holding(other))
            let all = sizes()
            for s in all { XCTAssertGreaterThan(s.height, 235, "a code further down, \(size)") }
            XCTAssert(all.contains { $0.height > $0.width * 0.9 }, "the code of the other ticket, \(size): \(all)")
            app.terminate()
        }
    }

    /// A mail cancels the tickets of the order, and the person said that this one stands.
    func testATicketThatThePersonSaidStandsIsThere() {
        launch("2027-02-09", "10:00", seed: "ticketdaystands")
        ready(wayOut)
    }

    /// Nobody has to scroll at the inspector: the code with its white margin lies between the bars, upright and on the side.
    func testTheFullScreenOpensWithTheWholeCode() {
        for size in ["normal", "largest"] {
            launch("2027-02-09", "10:00", size)
            ready(wayOut); openTicket(wayOut)
            for way in [UIDeviceOrientation.portrait, .landscapeLeft] {
                turn(way)
                let at = "\(size), way \(way.rawValue)", f = app.images["The code to scan"].firstMatch.frame, screen = app.frame
                XCTAssertGreaterThan(min(f.width, f.height), 119, at)
                XCTAssertGreaterThanOrEqual(f.minY - 12, app.buttons["Close"].frame.maxY, at)
                XCTAssertLessThanOrEqual(f.maxY + 12, app.buttons["Open paper"].frame.minY, at)
                XCTAssert(f.minX - 12 >= screen.minX && f.maxX + 12 <= screen.maxX, at)
            }
            turn(.portrait)
            app.terminate()
        }
    }

    func testWithoutItsFileTheCardKeepsTheButtonOfThePaper() {
        launch("2027-02-09", "10:00", seed: "ticketdaylost")
        ready(other)
        XCTAssertFalse(holding("Show the ticket").exists)
        XCTAssert(holding("Open the paper").exists)
    }
}

/// Pictures of the ticket on its day, light and dark, normal and largest text.
final class TicketDayShotsUITests: TicketDayTest {
    private func both(_ name: String, _ size: String) {
        lightAndDark { look in
            // The full screen is white in both looks.
            if !name.hasPrefix("full") { ground(isDark: look == "dark"); screenAtRest() }
            let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "ticket-day-ios-\(name)-\(look)-\(size)"; a.lifetime = .keepAlways; add(a)
        }
    }
    private func before(_ size: String) {
        launch("2027-02-09", "10:00", size)
        ready(wayOut); XCTAssert(holding("The code to scan").waitForExistence(timeout: patience))
        both("before", size)
        openTicket(wayOut); both("full-two", size)
        reach(holding("Also have ready")); app.swipeUp(); both("full-ready", size)
        app.buttons["Close"].tap()
        reach(holding(other)); both("other-ticket", size)
        reach(app.buttons[step]); both("have-one", size)
    }
    private func onTheWay(_ size: String) {
        launch("2027-02-09", "15:00", size)
        ready(wayOut); XCTAssert(holding("17:52").waitForExistence(timeout: patience))
        both("on-the-way", size)
    }
    private func notCovered(_ size: String) {
        launch("2027-02-09", "18:00", size)
        ready("Way out, today")
        both("not-covered", size)
    }
    private func onePerson(_ size: String) {
        launch("2026-12-22", "10:00", size, seed: "tripboarding1")
        let pass = "Show the boarding pass for the 08:15 flight to Selvhaven"
        ready(pass); both("pass", size)
        openTicket(pass); both("full-one", size)
    }

    private func webLink(_ size: String) {
        launch("2027-02-09", "10:00", size, seed: "ticketdaylink")
        ready(wayOut); openTicket(wayOut)
        reach(holding("This paper also has a web link code.")); app.swipeUp(); both("full-link", size)
    }

    /// The full screen as it opens, upright and on its side.
    private func opened(_ size: String) {
        launch("2027-02-09", "10:00", size)
        ready(wayOut); openTicket(wayOut)
        for (way, name) in [(UIDeviceOrientation.portrait, "upright"), (.landscapeLeft, "side")] {
            turn(way)
            let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "ticket-day-ios-full-\(name)-\(size)"; a.lifetime = .keepAlways; add(a)
        }
    }

    /// Only a boarding pass with the time of boarding: the short card on Chats, the card of the day, and the pass.
    private func flight(_ size: String) {
        launch("2027-02-09", "07:00", size, seed: "flightdaychats")
        let short = app.buttons["Show boarding pass"]
        ready("Boarding 11:00"); reach(short); both("flight-chats", size)
        short.tap()
        XCTAssert(app.buttons["Close"].waitForExistence(timeout: slowPatience), "the pass did not open")
        app.terminate()
        launch("2027-02-09", "07:00", size, seed: "flightday")
        let pass = "Show the boarding pass for the flight to Lisbon, boarding 11:00"
        ready("Boarding 11:00"); ready("The code to scan"); both("flight", size)
        XCTAssert(holding("Counted from boarding at 11:00").exists == holding("Leave by").exists)
        reach(holding("Open PDF")); both("flight-below", size)
        XCTAssertEqual(app.buttons.matching(identifier: "Open the paper").count, 0, "one paper has one button")
        for _ in 0..<10 where !(app.buttons[pass].exists && app.buttons[pass].isHittable) { app.swipeDown() }
        openTicket(pass); both("full-flight", size)
    }
    /// The person wrote the departure: both times are on the card, and one before boarding asks to check.
    private func added(_ size: String) {
        launch("2027-02-09", "07:00", size, seed: "flightboth")
        ready("Leaves 11:30"); both("flight-both", size)
        app.terminate()
        launch("2027-02-09", "07:00", size, seed: "flightclash")
        ready("Boarding is at 11:00 and the flight leaves at 10:30. Check the times."); both("flight-clash", size)
    }
    func testFlightAddedNormal() { added("normal") }
    func testFlightAddedLargest() { added("largest") }
    func testFlightNormal() { flight("normal") }
    func testFlightLargest() { flight("largest") }

    func testOpenedNormal() { opened("normal") }
    func testOpenedLargest() { opened("largest") }
    func testWebLinkNormal() { webLink("normal") }
    func testWebLinkLargest() { webLink("largest") }
    func testBeforeNormal() { before("normal") }
    func testBeforeLargest() { before("largest") }
    func testOnTheWayNormal() { onTheWay("normal") }
    func testOnTheWayLargest() { onTheWay("largest") }
    func testNotCoveredNormal() { notCovered("normal") }
    func testNotCoveredLargest() { notCovered("largest") }
    func testOnePersonNormal() { onePerson("normal") }
    func testOnePersonLargest() { onePerson("largest") }
}
