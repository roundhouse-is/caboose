import XCTest

/// Pictures of round 2e Book, I booked and the doctors card in a chat, light and dark, normal and largest text.
final class Health2eShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2e-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ seed: String, size: String, region: String = "DE") {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_REGION": region,
            "CABOOSE_LOCK": "off",
        ]
        app.launch()
    }

    private func toBottom() {
        waitForScroll()
        for _ in 0..<14 { drag(up: true, amount: 0.55) }
    }

    private func waitForScroll() {
        let list = app.collectionViews.firstMatch
        let scroll = app.scrollViews.firstMatch
        let ready = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in list.exists || scroll.exists }, object: nil)
        _ = XCTWaiter.wait(for: [ready], timeout: patience)
    }

    private func drag(up: Bool, amount: CGFloat) {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.72 : 0.32))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.72 - amount : 0.32 + amount))
        start.press(forDuration: 0.05, thenDragTo: end)
    }

    private func reach(_ predicate: NSPredicate, _ max: Int = 28) -> XCUIElement {
        waitForScroll()
        let e = app.descendants(matching: .any).matching(predicate).firstMatch
        let half = max / 2
        for step in 0..<max {
            if e.exists && e.frame.height > 0 {
                if e.frame.minY > 90 && e.frame.maxY < app.frame.height - 60 { return e }
                if e.frame.minY <= 90 {
                    drag(up: false, amount: Swift.min(0.40, Swift.max(0.12, (110 - e.frame.minY) / app.frame.height)))
                } else {
                    drag(up: true, amount: Swift.min(0.40, Swift.max(0.12, (e.frame.maxY - (app.frame.height - 90)) / app.frame.height)))
                }
            } else {
                drag(up: step < half, amount: 0.38)
            }
        }
        return e
    }

    private func reachElement(_ e: XCUIElement, _ max: Int = 28) -> XCUIElement {
        waitForScroll()
        let half = max / 2
        for step in 0..<max {
            if e.exists && e.frame.height > 0 {
                if e.frame.minY > 90 && e.frame.maxY < app.frame.height - 30 { return e }
                if e.frame.minY <= 90 {
                    drag(up: false, amount: Swift.min(0.40, Swift.max(0.12, (110 - e.frame.minY) / app.frame.height)))
                } else {
                    drag(up: true, amount: Swift.min(0.40, Swift.max(0.12, (e.frame.maxY - (app.frame.height - 90)) / app.frame.height)))
                }
            } else {
                drag(up: step < half, amount: 0.38)
            }
        }
        return e
    }

    private func placeNearTop(_ e: XCUIElement, minY: CGFloat = 100, maxY: CGFloat = 240, max: Int = 28) -> XCUIElement {
        waitForScroll()
        let half = max / 2
        for step in 0..<max {
            if e.exists && e.frame.height > 0 && e.frame.minY >= minY && e.frame.minY <= maxY { return e }
            if e.exists && e.frame.height > 0 {
                if e.frame.minY > maxY {
                    drag(up: true, amount: Swift.min(0.42, Swift.max(0.12, (e.frame.minY - minY) / app.frame.height)))
                } else {
                    drag(up: false, amount: Swift.min(0.42, Swift.max(0.12, (minY - e.frame.minY) / app.frame.height)))
                }
            } else {
                drag(up: step < half, amount: 0.38)
            }
        }
        return e
    }

    private func contains(_ text: String) -> NSPredicate { NSPredicate(format: "label CONTAINS[c] %@", text) }

    private func scrollToTop(_ marker: String) {
        let top = app.descendants(matching: .any).matching(contains(marker)).firstMatch
        for _ in 0..<24 {
            if top.exists && top.frame.minY > 70 && top.frame.maxY < app.frame.height - 140 { return }
            let list = app.collectionViews.firstMatch
            if list.exists { list.swipeDown(velocity: .slow) } else { app.swipeDown(velocity: .slow) }
        }
    }

    private func placeNearBottom(_ e: XCUIElement, max: Int = 28) -> XCUIElement {
        waitForScroll()
        let bottom = app.frame.height - 140
        for _ in 0..<max {
            if e.exists && e.frame.height > 0 {
                if e.frame.minY > 90 && e.frame.maxY < bottom { return e }
                if e.frame.maxY >= bottom {
                    drag(up: true, amount: Swift.min(0.40, Swift.max(0.12, (e.frame.maxY - bottom + 24) / app.frame.height)))
                } else {
                    drag(up: false, amount: Swift.min(0.40, Swift.max(0.12, (110 - e.frame.minY) / app.frame.height)))
                }
            } else {
                drag(up: false, amount: 0.32)
            }
        }
        return e
    }

    private func runAppearance(size: String) {
        for (region, name) in [("DE", "de"), ("GB", "gb")] {
            launch("book", size: size, region: region)
            let title = app.descendants(matching: .any).matching(contains("Book with Dr Lena Beispiel")).firstMatch
            XCTAssertTrue(title.waitForExistence(timeout: patience))
            XCTAssertTrue(app.buttons["Copy"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-book-\(name)-\($0)-\(size)") }
            if size == "largest" {
                if name == "de" {
                    let phone = placeNearTop(app.descendants(matching: .any).matching(contains("By phone")).firstMatch, minY: 100, maxY: 220)
                    XCTAssertTrue(phone.waitForExistence(timeout: patience))
                    lightAndDark { shot("ios-book-\(name)-\($0)-\(size)-mid") }
                    let web = placeNearTop(app.descendants(matching: .any).matching(contains("Web form")).firstMatch, minY: 100, maxY: 220)
                    XCTAssertTrue(web.waitForExistence(timeout: patience))
                    lightAndDark { shot("ios-book-\(name)-\($0)-\(size)-mid2") }
                }
                toBottom()
                XCTAssertTrue(app.buttons["Cancel"].waitForExistence(timeout: patience))
                lightAndDark { shot("ios-book-\(name)-\($0)-\(size)-end") }
            } else if name == "de" {
                let phone = placeNearTop(app.descendants(matching: .any).matching(contains("By phone")).firstMatch, minY: 110, maxY: 230)
                XCTAssertTrue(phone.waitForExistence(timeout: patience))
                lightAndDark { shot("ios-book-\(name)-\($0)-\(size)-mid") }
                toBottom()
                XCTAssertTrue(app.buttons["Cancel"].waitForExistence(timeout: patience))
                lightAndDark { shot("ios-book-\(name)-\($0)-\(size)-end") }
            } else {
                let mail = placeNearTop(app.descendants(matching: .any).matching(contains("By mail")).firstMatch, minY: 110, maxY: 230)
                XCTAssertTrue(mail.waitForExistence(timeout: patience))
                lightAndDark { shot("ios-book-\(name)-\($0)-\(size)-end") }
            }
        }

        launch("book-when", size: size, region: "DE")
        let save = app.buttons["Save"]
        XCTAssertTrue(save.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-book-when-\($0)-\(size)") }

        launch("book-when-time", size: size, region: "DE")
        let toggle = app.switches.firstMatch
        XCTAssertTrue(toggle.waitForExistence(timeout: patience))
        if size == "largest" {
            _ = placeNearTop(toggle, minY: 300, maxY: 460)
        }
        lightAndDark { shot("ios-book-when-time-\($0)-\(size)") }

        launch("book-mail", size: size, region: "DE")
        let mailDraft = app.descendants(matching: .any).matching(contains("Mail draft")).firstMatch
        XCTAssertTrue(mailDraft.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-book-mail-\($0)-\(size)") }
        if size == "largest" {
            toBottom()
            XCTAssertTrue(app.buttons["Not now"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-book-mail-\($0)-\(size)-end") }
        }

        launch("book-reason", size: size, region: "DE")
        let reason = app.descendants(matching: .any).matching(contains("Remove the reason from the referral")).firstMatch
        XCTAssertTrue(reason.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-book-reason-\($0)-\(size)") }
        if size == "largest" {
            drag(up: true, amount: 0.45)
            let grund = app.descendants(matching: .any).matching(contains("Grund:")).firstMatch
            XCTAssertTrue(grund.waitForExistence(timeout: patience))
            lightAndDark { shot("ios-book-reason-\($0)-\(size)-mid") }
            toBottom()
            XCTAssertTrue(app.buttons["Remove the reason from the referral"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-book-reason-\($0)-\(size)-end") }
        }

        launch("booked", size: size)
        waitForScroll()
        let reminder = app.descendants(matching: .any).matching(contains("Appointment with Dr Lena Beispiel")).firstMatch
        XCTAssertTrue(reminder.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-booked-\($0)-\(size)") }
        let timeline = placeNearTop(app.descendants(matching: .any).matching(contains("Timeline")).firstMatch, minY: 100, maxY: 190)
        XCTAssertTrue(timeline.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-booked-\($0)-\(size)-timeline") }
        let person = placeNearTop(app.descendants(matching: .any).matching(contains("Dermatologin, Hautpraxis")).firstMatch, minY: 100, maxY: 240)
        XCTAssertTrue(person.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-booked-\($0)-\(size)-people") }

        launch("doctor-chat", size: size)
        waitForScroll()
        let anyCard = app.descendants(matching: .any).matching(contains("Dr Erika Muster")).firstMatch
        XCTAssertTrue(anyCard.waitForExistence(timeout: patience))
        scrollToTop("Find an English-speaking dermatologist near me")
        let heading = app.descendants(matching: .any).matching(contains("3 doctors found")).firstMatch
        XCTAssertTrue(heading.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-chat-\($0)-\(size)") }

        let erika = placeNearTop(app.descendants(matching: .any).matching(contains("Dr Erika Muster, Dermatologin")).firstMatch, minY: 110, maxY: 220)
        XCTAssertTrue(erika.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-chat-\($0)-\(size)-cards") }

        let open = placeNearTop(app.descendants(matching: .any).matching(contains("Closed 21 Dec to 3 Jan")).firstMatch, minY: 160, maxY: 280)
        XCTAssertTrue(open.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-chat-\($0)-\(size)-open") }

        let flags = placeNearTop(app.descendants(matching: .any).matching(contains("Not for your insurance")).firstMatch, minY: 150, maxY: 280)
        XCTAssertTrue(flags.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-chat-\($0)-\(size)-flags") }

        let keep = placeNearBottom(app.buttons.matching(contains("Keep Dr Erika Muster")).firstMatch)
        XCTAssertTrue(keep.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-chat-\($0)-\(size)-end") }

        launch("doctor-running", size: size)
        let running = reach(contains("Reading hautsite"))
        XCTAssertTrue(running.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-running-\($0)-\(size)") }

        launch("doctor-nothing", size: size)
        let none = reach(contains("No dermatologists found"))
        XCTAssertTrue(none.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-nothing-\($0)-\(size)") }

        launch("doctor-plan", size: size)
        let start = app.buttons["Start"]
        XCTAssertTrue(start.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-plan-\($0)-\(size)") }
    }

    func test2eNormal() { runAppearance(size: "normal") }
    func test2eLargest() { runAppearance(size: "largest") }
}
