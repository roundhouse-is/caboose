import XCTest

/// The question whether the login of a mailbox may go to another host, on the page of the mailbox. Invented data, light and dark, normal and largest.
final class CalendarLoginShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let folder = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "caldav-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: folder.appending(path: "calendar-login-ios-\(name).png"))
    }
    private func open(_ seed: String, large: Bool) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_CALENDARS"] = seed
        app.launchArguments = textSize(large ? "largest" : "normal")
        app.launch()
        let settings = app.buttons["Settings"].firstMatch
        XCTAssert(settings.waitForExistence(timeout: patience), "Chats did not open")
        settings.tap()
        tap("Connections")
        let row = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "alex@example.com")).firstMatch
        for _ in 0..<8 where !(row.exists && row.isHittable) { app.swipeUp() }
        row.tap()
        let no = app.buttons["No"].firstMatch
        for _ in 0..<8 where !(no.exists && no.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssert(no.isHittable && app.buttons["Send password"].firstMatch.exists, "The question is not on the page")
    }
    private func run(large: Bool) {
        for seed in ["ask", "ask-stored"] {
            open(seed, large: large)
            lightAndDark { shot("\(seed)-\($0)\(large ? "-large" : "")") }
            app.buttons["No"].firstMatch.tap()
            XCTAssert(app.buttons["Send password"].firstMatch.waitForNonExistence(timeout: 10), "The question stays after a no")
            app.terminate()
        }
    }

    /// The last page after a mailbox was added asks too.
    private func added(large: Bool) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_CALENDARS"] = "ask"
        app.launchEnvironment["CABOOSE_MAIL_ADD_SEED"] = "allow:alex@example.com"
        app.launchArguments = textSize(large ? "largest" : "normal")
        app.launch()
        let send = app.buttons["Send password"].firstMatch
        XCTAssert(send.waitForExistence(timeout: patience), "The question is not on the last page")
        // The pinned bar with Done covers what is under it.
        let no = app.buttons["No"].firstMatch, done = app.buttons["Done"].firstMatch
        for _ in 0..<8 where no.frame.maxY > done.frame.minY { app.swipeUp(velocity: .slow) }
        lightAndDark { shot("added-\($0)\(large ? "-large" : "")") }
        app.buttons["No"].firstMatch.tap()
        XCTAssert(send.waitForNonExistence(timeout: 10), "The question stays after a no")
        app.terminate()
    }

    /// The row in Connections and the card of a trip that reads the calendar.
    private func marks(large: Bool) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_CALENDARS"] = "ask-stored"
        app.launchArguments = textSize(large ? "largest" : "normal")
        app.launch()
        func find(_ words: String) {
            let e = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch
            XCTAssert(e.waitForExistence(timeout: patience) || { for _ in 0..<8 where !e.exists { app.swipeUp() }; return e.exists }(), "\(words) is not on the screen")
            for _ in 0..<8 where !e.isHittable { app.swipeUp(velocity: .slow) }
        }
        app.buttons["Settings"].firstMatch.tap()
        tap("Connections")
        find("A calendar needs your answer.")
        lightAndDark { shot("row-\($0)\(large ? "-large" : "")") }
        app.terminate()
        app.launchEnvironment["CABOOSE_SEED_CALENDARS"] = nil
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "tripcalendarasks"
        app.launch()
        find("Work was not read")
        lightAndDark { shot("trip-\($0)\(large ? "-large" : "")") }
        app.terminate()
    }

    func testMarksNormal() { marks(large: false) }
    func testMarksLargest() { marks(large: true) }
    func testAddedNormal() { added(large: false) }
    func testAddedLargest() { added(large: true) }
    func testNormal() { run(large: false) }
    func testLargest() { run(large: true) }
}
