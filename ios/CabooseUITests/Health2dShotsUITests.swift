import XCTest

/// Pictures of round 2d People and Find a doctor, light and dark, normal and largest text.
final class Health2dShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2d-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ seed: String, size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_REGION": "DE",
            "CABOOSE_LOCK": "off",
        ]
        app.launch()
    }

    private func waitForScroll() {
        let list = app.collectionViews.firstMatch
        let scroll = app.scrollViews.firstMatch
        let ready = XCTNSPredicateExpectation(
            predicate: NSPredicate { _, _ in list.exists || scroll.exists },
            object: nil
        )
        _ = XCTWaiter.wait(for: [ready], timeout: patience)
    }

    private func reach(_ predicate: NSPredicate, _ max: Int = 24) -> XCUIElement {
        waitForScroll()
        let e = app.descendants(matching: .any).matching(predicate).firstMatch
        let half = max / 2
        for step in 0..<max {
            if e.exists && e.frame.height > 0 {
                if e.frame.minY > 90 && e.frame.maxY < app.frame.height - 60 { return e }
                if e.frame.minY <= 90 {
                    let stepAmt = Swift.min(0.40, Swift.max(0.12, (110 - e.frame.minY) / app.frame.height))
                    drag(up: false, amount: stepAmt)
                } else {
                    let stepAmt = Swift.min(0.40, Swift.max(0.12, (e.frame.maxY - (app.frame.height - 90)) / app.frame.height))
                    drag(up: true, amount: stepAmt)
                }
            } else {
                drag(up: step < half, amount: 0.40)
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
                    let stepAmt = Swift.min(0.40, Swift.max(0.12, (110 - e.frame.minY) / app.frame.height))
                    drag(up: false, amount: stepAmt)
                } else {
                    let stepAmt = Swift.min(0.40, Swift.max(0.12, (e.frame.maxY - (app.frame.height - 90)) / app.frame.height))
                    drag(up: true, amount: stepAmt)
                }
            } else {
                drag(up: step < half, amount: 0.38)
            }
        }
        return e
    }

    private func drag(up: Bool, amount: CGFloat) {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.72 : 0.32))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: up ? 0.72 - amount : 0.32 + amount))
        start.press(forDuration: 0.05, thenDragTo: end)
    }

    private func placeNearTop(_ e: XCUIElement, minY: CGFloat = 100, maxY: CGFloat = 240, max: Int = 28) -> XCUIElement {
        waitForScroll()
        let half = max / 2
        for step in 0..<max {
            if e.exists && e.frame.height > 0 && e.frame.minY >= minY && e.frame.minY <= maxY { return e }
            if e.exists && e.frame.height > 0 {
                if e.frame.minY > maxY {
                    let delta = e.frame.minY - minY
                    let stepAmt = Swift.min(0.42, Swift.max(0.12, delta / app.frame.height))
                    drag(up: true, amount: stepAmt)
                } else {
                    let delta = minY - e.frame.minY
                    let stepAmt = Swift.min(0.42, Swift.max(0.12, delta / app.frame.height))
                    drag(up: false, amount: stepAmt)
                }
            } else {
                drag(up: step < half, amount: 0.38)
            }
        }
        return e
    }

    private func contains(_ text: String) -> NSPredicate { NSPredicate(format: "label CONTAINS[c] %@", text) }
    private func equals(_ text: String) -> NSPredicate { NSPredicate(format: "label == %@", text) }

    private func runAppearance(size: String) {
        launch("people", size: size)
        let gp = reach(contains("Dr Lena Beispiel"))
        XCTAssertTrue(gp.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-people-\($0)-\(size)") }
        let away = size == "largest"
            ? placeNearTop(app.descendants(matching: .any).matching(contains("Away 4 to 15 Jan, the practice's page says")).firstMatch, minY: 110, maxY: 260)
            : reach(contains("Away 4 to 15 Jan, the practice's page says"))
        XCTAssertTrue(away.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-people-away-\($0)-\(size)") }

        launch("people-empty", size: size)
        let find = reach(contains("Find a doctor"))
        XCTAssertTrue(find.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-people-empty-\($0)-\(size)") }

        launch("person-add", size: size)
        XCTAssertTrue(app.staticTexts["Add a person"].waitForExistence(timeout: patience) || app.navigationBars["Add a person"].waitForExistence(timeout: 2))
        lightAndDark { shot("ios-person-add-\($0)-\(size)") }
        if size == "largest" {
            app.swipeUp()
            let save = reachElement(app.buttons["Save"])
            XCTAssertTrue(save.waitForExistence(timeout: 2))
            lightAndDark { shot("ios-person-add-\($0)-\(size)-end") }
        }

        launch("role", size: size)
        XCTAssertTrue(app.buttons["Your GP"].waitForExistence(timeout: patience) || app.staticTexts["Set role"].waitForExistence(timeout: 2))
        lightAndDark { shot("ios-role-\($0)-\(size)") }
        if size == "largest" {
            let none = reachElement(app.buttons["No role"])
            XCTAssertTrue(none.waitForExistence(timeout: 2))
            lightAndDark { shot("ios-role-\($0)-\(size)-end") }
        }

        launch("find-start", size: size)
        XCTAssertTrue(app.staticTexts["What kind of doctor?"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-find-start-\($0)-\(size)") }
        if size == "largest" {
            let go = reachElement(app.buttons["Find doctors"])
            XCTAssertTrue(go.waitForExistence(timeout: 2))
            lightAndDark { shot("ios-find-start-\($0)-\(size)-end") }
        }

        launch("find-referral", size: size)
        XCTAssertTrue(app.staticTexts["What kind of doctor?"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-find-referral-\($0)-\(size)") }
        if size == "largest" {
            let go = reachElement(app.buttons["Find doctors"])
            XCTAssertTrue(go.waitForExistence(timeout: 2))
            lightAndDark { shot("ios-find-referral-\($0)-\(size)-end") }
        }

        launch("find-running", size: size)
        let run = reach(contains("Reading hautsite.example"))
        XCTAssertTrue(run.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-find-running-\($0)-\(size)") }

        launch("cards", size: size)
        let heading = reach(contains("3 doctors found"))
        XCTAssertTrue(heading.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-cards-sort-\($0)-\(size)") }
        let lena = reach(contains("Dr Lena Haut, Dermatologin"))
        XCTAssertTrue(lena.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-cards-\($0)-\(size)") }
        if size == "largest" {
            let keep = reachElement(app.buttons.matching(contains("Keep Dr Lena Haut")).firstMatch)
            XCTAssertTrue(keep.waitForExistence(timeout: 2))
            lightAndDark { shot("ios-cards-\($0)-\(size)-end") }
        }
        let max = reach(contains("Musterweg 2, 12345 Musterstadt"))
        XCTAssertTrue(max.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-cards-unknown-\($0)-\(size)") }
        if size == "largest" {
            let noRev = reachElement(app.staticTexts.matching(contains("Identity unclear")).firstMatch)
            XCTAssertTrue(noRev.waitForExistence(timeout: 2))
            let keepMax = reachElement(app.buttons.matching(contains("Keep Dr Max Muster")).firstMatch)
            XCTAssertTrue(keepMax.waitForExistence(timeout: 2))
            lightAndDark { shot("ios-cards-unknown-\($0)-\(size)-end") }
        }
        let erika = placeNearTop(app.staticTexts.matching(contains("Dr Erika Muster, Dermatologin")).firstMatch, minY: 105, maxY: 230)
        XCTAssertTrue(erika.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-cards-closed-\($0)-\(size)") }
        if size == "largest" {
            let otherFlag = placeNearTop(app.staticTexts.matching(contains("Not for your insurance")).firstMatch, minY: 160, maxY: 320)
            XCTAssertTrue(otherFlag.waitForExistence(timeout: patience))
            lightAndDark { shot("ios-cards-closed-\($0)-\(size)-end") }
        }

        launch("no-results", size: size)
        let none = reach(contains("No dermatologists found"))
        XCTAssertTrue(none.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-no-results-\($0)-\(size)") }
        if size == "largest" {
            let any = placeNearTop(app.buttons["Try any insurance"], minY: 110, maxY: 260)
            XCTAssertTrue(any.waitForExistence(timeout: patience))
            lightAndDark { shot("ios-no-results-\($0)-\(size)-end") }
        }

        launch("referral-paper", size: size)
        let title = reach(contains("Arztbrief Praxis Beispiel"))
        XCTAssertTrue(title.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-referral-paper-\($0)-\(size)") }
        var found = false
        for _ in 0..<16 {
            let all = app.buttons.matching(contains("Find a dermatologist")).allElementsBoundByIndex
            if all.contains(where: { $0.exists && $0.frame.minY > 120 && $0.frame.maxY < app.frame.height - 40 }) { found = true; break }
            app.swipeUp()
        }
        XCTAssertTrue(found)
        lightAndDark { shot("ios-referral-paper-\($0)-\(size)-find") }
    }

    func test2dNormal() { runAppearance(size: "normal") }
    func test2dLargest() { runAppearance(size: "largest") }
}
