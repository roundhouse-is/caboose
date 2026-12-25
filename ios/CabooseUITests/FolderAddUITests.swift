import XCTest

/// **Add** at the top of each kind of folder: its rows, where they go, and Undo. The same as `FolderAddUiTest` of the Android app.
/// All folders are invented, see `Debug.seedTidy`.
final class FolderAddUITests: ScreenTest {
    private func launch(_ seeds: [String: String], size: String = "normal") {
        app.terminate(); XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        for k in ["CABOOSE_SEED_TIDY", "CABOOSE_SEED_SHOP", "CABOOSE_SEED_BILL", "CABOOSE_SEED_HEALTH", "CABOOSE_SEED_NAV"] { app.launchEnvironment[k] = seeds[k] }
        app.launchEnvironment.merge(["CABOOSE_FRESH": "1", "CABOOSE_LOCK": "off", "CABOOSE_SEED_THEME": "light", "CABOOSE_UNDO_SECONDS": "15"]) { $1 }
        app.launch()
    }
    private var addButton: XCUIElement { app.navigationBars.buttons["Add"].firstMatch }
    private func row(_ r: String) -> XCUIElement { app.buttons["add-\(r)"].firstMatch }
    private func openAdd() {
        XCTAssert(addButton.waitForExistence(timeout: patience), "no Add in the bar"); addButton.tap()
        XCTAssert(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'add-'")).firstMatch.waitForExistence(timeout: patience), "the sheet did not open")
    }
    private func reachRow(_ r: String) { for _ in 0..<8 where !(row(r).exists && row(r).isHittable) { app.swipeUp() }; XCTAssert(row(r).isHittable, "no row \(r)") }
    /// The words are on some pages too, so the bar of the sheet is what counts.
    private func opened(_ title: String) { XCTAssert(app.navigationBars[title].waitForExistence(timeout: patience), "\(title) did not open") }
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "ios-\(name)"; a.lifetime = .keepAlways; add(a) }

    func testAnOrdinaryFolderAndATripOfferPapersAndTypedThings() {
        for seed in ["new", "new-trip"] {
            launch(["CABOOSE_SEED_TIDY": seed]); openAdd()
            // The simulator has no camera, so that row is not offered there.
            for r in ["photos", "file", "event", "place", "expense", "note"] { reachRow(r) }
            XCTAssertFalse(row("statement").exists || row("medicine").exists || row("mail").exists)
        }
    }
    /// Two quick taps make one note: Undo takes out the last one, and none is left.
    func testANoteGoesInOnceAndUndoTakesItOut() {
        launch(["CABOOSE_SEED_TIDY": "new"]); openAdd(); reachRow("note"); row("note").tap()
        let field = app.textViews.firstMatch.waitForExistence(timeout: patience) ? app.textViews.firstMatch : app.textFields.firstMatch
        write("The tap was changed", into: field)
        let save = app.buttons["Save"].firstMatch; XCTAssert(save.waitForExistence(timeout: patience)); save.doubleTap(); seen("The tap was changed")
        tap("Undo"); XCTAssert(app.staticTexts["The tap was changed"].firstMatch.waitForNonExistence(timeout: patience))
    }
    func testTheRowsOfHealthOpenTheirSheets() {
        for (r, sees) in [("medicine", ""), ("doctor", "Add a doctor"), ("person", "Add a person")] {
            launch(["CABOOSE_SEED_TIDY": "new-health"]); openAdd(); reachRow("files"); reachRow(r); row(r).tap()
            if sees.isEmpty { seen("Fill in the name and the dose yourself") } else { opened(sees) }
        }
    }
    func testTheRowsOfShoppingOpenTheirSheets() {
        for (r, sees) in [("receipt", ""), ("watch", "Add a watch"), ("idea", "Add an idea")] {
            launch(["CABOOSE_SEED_SHOP": "empty"]); openAdd(); XCTAssertFalse(row("photos").exists)
            row(r).tap(); XCTAssert(row("watch").waitForNonExistence(timeout: patience))
            if sees.isEmpty { seen("It stays on your phone") } else { opened(sees) }
        }
    }
    func testAMailOfYourBillsIsFoundOnItsPage() {
        launch(["CABOOSE_SEED_BILL": "page"]); openAdd(); reachRow("statement"); app.swipeDown(); reachRow("mail"); row("mail").tap()
        seen("Which mail is it?")
    }
    func testAClosedOrLockedFolderHasNoAdd() {
        launch(["CABOOSE_SEED_TIDY": "new-closed"]); XCTAssert(button("Open again").waitForExistence(timeout: patience)); XCTAssertFalse(addButton.exists)
    }

    /// The camera of a poor paper is not one of the ways to add, and still opens from its page.
    func testAPoorPaperIsTakenAgain() throws {
        let box = CGRect(x: 0, y: 0, width: 800, height: 1_100), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg")
        try UIGraphicsImageRenderer(size: box.size).jpegData(withCompressionQuality: 0.9) { c in
            UIColor.white.setFill(); c.fill(box); ("Kestrel Laptops, receipt 5512" as NSString).draw(at: CGPoint(x: 60, y: 90), withAttributes: [.font: UIFont.systemFont(ofSize: 34)])
        }.write(to: file)
        app.launchEnvironment["CABOOSE_CAMERA"] = file.path()
        launch(["CABOOSE_SEED_SHOP": "paper_poor"]); tap("Take it again")
        seen("The new picture is in, and the poor one is out")
    }

    private func walk(_ size: String) {
        let looks: [(String, [String: String])] = [
            ("ordinary-empty", ["CABOOSE_SEED_TIDY": "new"]), ("ordinary-full", ["CABOOSE_SEED_TIDY": "move"]),
            ("trip-empty", ["CABOOSE_SEED_TIDY": "new-trip"]), ("trip-full", ["CABOOSE_SEED_NAV": "trip"]),
            ("health-empty", ["CABOOSE_SEED_TIDY": "new-health"]), ("health-full", ["CABOOSE_SEED_HEALTH": "page"]),
            ("shopping-empty", ["CABOOSE_SEED_SHOP": "empty"]), ("shopping-full", ["CABOOSE_SEED_SHOP": "folder"]),
            ("bills-empty", ["CABOOSE_SEED_BILL": "page-nothing"]), ("bills-full", ["CABOOSE_SEED_BILL": "page"]),
        ]
        for (name, seeds) in looks {
            launch(seeds, size: size); XCTAssert(addButton.waitForExistence(timeout: patience), name)
            lightAndDark { shot("\(name)-page-\($0)-\(size)") }
            openAdd(); lightAndDark { shot("\(name)-add-\($0)-\(size)") }
            app.swipeUp(); app.swipeUp(); switchLook("light"); shot("\(name)-add-end-light-\(size)")
        }
    }
    func testPicturesNormal() { walk("normal") }
    func testPicturesLargest() { walk("largest") }
}
