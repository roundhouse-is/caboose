import XCTest

/// Questions fold into Work: the box opens a sheet, Close folds the question into a row of Work, and Show all finds it. See
/// docs/design/folder-work.md.
final class FolderWorkUITests: ScreenTest {
    private var look = ""

    private func launch(_ seed: String, theme: String = "light", largest: Bool = false) {
        look = "\(theme)-\(largest ? "largest" : "normal")"
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", largest ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment["CABOOSE_SEED_WORK"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launch()
        if question("Allow").waitForExistence(timeout: 3) { allow("Allow") }
    }

    /// Saves what is on the screen as `<state>-<theme>-<size>.png` on the Mac, for the review of every state.
    private func shot(_ state: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = "\(state)-\(look)"; a.lifetime = .keepAlways; add(a)
        guard let home = ProcessInfo.processInfo.environment["SIMULATOR_HOST_HOME"] else { return }
        let folder = URL(filePath: home).appending(path: "caboose-folder-work/work-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(state)-\(look).png"))
    }

    /// Scrolls the page until `e` can be tapped.
    private func reveal(_ e: XCUIElement) {
        // Down the page first, then back up, for what was passed.
        for step in 0..<16 where !(e.exists && e.isHittable) { if step < 8 { app.swipeUp(velocity: .slow) } else { app.swipeDown(velocity: .slow) } }
        XCTAssert(e.waitForExistence(timeout: patience) && e.isHittable, "\(e) is not on the screen")
        settled(e)
    }

    /// Brings Work to the top of the screen, under the bar.
    private func toWork() {
        let work = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Work")).firstMatch
        reveal(work)
        let top = app.navigationBars.firstMatch.frame.maxY + 16
        work.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0)).press(forDuration: 0.3, thenDragTo: app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: 200, dy: top)), withVelocity: .slow, thenHoldForDuration: 0.5)
        settled(work)
    }

    private var box: XCUIElement { app.buttons["folder-message"] }
    private var showAll: XCUIElement { app.buttons["work-show-all"] }

    func testTheBoxOpensASheetAndCloseFoldsItIntoWork() {
        launch("empty")
        seen("Trip to Lyon")
        XCTAssertFalse(app.staticTexts["WORK"].exists, "a folder with no question has no Work")
        server.hold("/v1/chat/completions")
        server.add(.words("Hotel Rivage takes guests until midnight. Ring the bell at the door after that."))
        tapFirst(box, until: app.buttons["exchange-close"])
        seen("New question")
        seen("Ask about Trip to Lyon.")
        say("Can we check in late?")
        tap("Close")
        // The answer goes on after the sheet is closed.
        seen("Working · 1")
        seen("Writing the answer")
        server.release("/v1/chat/completions")
        seen("Hotel Rivage takes guests until midnight.")
        XCTAssertFalse(app.staticTexts["Working · 1"].exists, "a finished question leaves Working")
        // A tap on the row opens the whole question again, and a message goes on with it.
        tap("Can we check in late")
        seen("Closed today")
        seen("A message goes on with it.")
        XCTAssertFalse(app.buttons["Reopen"].exists, "typing goes on with a closed question")
        tap("Close")
        XCTAssert(box.waitForExistence(timeout: patience))
    }

    func testShowAllListsAndSearchesEveryQuestion() {
        launch("work")
        seen("Trip to Lyon")
        reveal(showAll)
        XCTAssert(showAll.label.hasPrefix("3 earlier questions"), showAll.label)
        showAll.tap()
        seen("Work · Trip to Lyon")
        seen("This week")
        seen("Earlier")
        let search = app.searchFields["Search this folder"].firstMatch
        XCTAssert(search.waitForExistence(timeout: patience))
        search.tap(); write("museum")
        seen("Museum tickets")
        XCTAssert(app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Rain in March")).firstMatch.waitForNonExistence(timeout: patience), "search keeps only what matches")
        write(" zeppelin")
        seen("No question has these words.")
    }

    /// The words the model writes before a call are not the answer: they stand in the steps. While the answer is written the sheet says once that
    /// closing it is fine. Shots at normal text in light and at the largest in dark.
    func testTheAnswerIsTheLastWordsAndTheStepsKeepTheRest() {
        for (theme, largest) in [("light", false), ("dark", true)] {
            launch("empty", theme: theme, largest: largest)
            seen("Trip to Lyon")
            server.hold("/v1/chat/completions")
            server.add(.tokens(["I will look in the folder first."], call: "folder", finish: "tool_calls"), .words("Hotel Rivage takes guests until midnight."))
            tapFirst(box, until: app.buttons["exchange-close"])
            say("Can we check in late?")
            seen(Self.keepsGoing)
            shot("steps-going")
            server.release("/v1/chat/completions")
            seen("Hotel Rivage takes guests until midnight.")
            XCTAssert(app.staticTexts[Self.keepsGoing].waitForNonExistence(timeout: patience), "done, so nothing keeps going")
            XCTAssertFalse(app.staticTexts["I will look in the folder first."].exists, "words before a call are not the answer")
            shot("steps-done")
            tap("Use a folder")
            seen("I will look in the folder first.")
            shot("steps-done-open")
        }
    }
    private static let keepsGoing = "Keeps going if you close this."

    /// The card of a pasted plan noted on both days, with Undo, light and dark, normal and largest text.
    func testPastedPlanShots() {
        let raw = #"{"entries":[{"mail":"1","kind":"appointment","words":"IT training","value":"2027-02-05T09:00","quote":"9.00 to 12.00 IT with A and B"},{"mail":"1","kind":"appointment","words":"Software training","value":"2027-02-05T13:30","quote":"13.30 to 14.30 software training"},{"mail":"1","kind":"appointment","words":"Safety talk","value":"2027-02-05T15:00","quote":"15.00 to 16.00 safety talk"},{"mail":"1","kind":"appointment","words":"Onboarding","value":"2027-02-06T08:30","quote":"8.30 to 11.00 onboarding"}]}"#
        server.on("/v1/chat/completions") { r in r.body.contains("You read what") ? .words(raw) : .words("Noted.") }
        for theme in ["light", "dark"] {
            for largest in [false, true] {
                let before = server.chats.count { $0.body.contains("You read what") }
                launch("pasted", theme: theme, largest: largest)
                let asked = expectation(for: NSPredicate { _, _ in self.server.chats.count { $0.body.contains("You read what") } > before }, evaluatedWith: nil)
                wait(for: [asked], timeout: patience)
                let row = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Pasted plan for the new job")).firstMatch
                if !row.waitForExistence(timeout: 2) {
                    let all = app.buttons["work-show-all"]
                    reveal(all)
                    all.tap()
                }
                seen("Pasted plan for the new job")
                tap("Pasted plan for the new job")
                let fold = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Noted 4 things")).firstMatch
                if fold.waitForExistence(timeout: 3) { reveal(fold); fold.tap() }
                let trained = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "IT training")).firstMatch
                reveal(trained)
                seen("Onboarding")
                let box = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
                let undo = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Undo")).firstMatch
                if !largest {
                    XCTAssertTrue(undo.waitForExistence(timeout: patience) && undo.isHittable && undo.frame.maxY <= box.frame.minY - 8, "Undo is not fully on the screen: \(undo.frame)")
                }
                shot("pasted")
                if largest {
                    let onb = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Onboarding")).firstMatch
                    reveal(onb)
                    shot("pasted-middle")
                    for _ in 0..<16 where !(undo.exists && undo.isHittable && undo.frame.minY > 80 && undo.frame.maxY <= box.frame.minY - 8) { app.swipeUp(velocity: .slow) }
                    XCTAssertTrue(undo.waitForExistence(timeout: patience) && undo.isHittable && undo.frame.minY > 80 && undo.frame.maxY <= box.frame.minY - 8, "Undo is not fully on the screen: \(undo.frame)")
                    shot("pasted-bottom")
                }
            }
        }
    }

    func testShotsOfEveryState() {
        for theme in ["light", "dark"] {
            for largest in [false, true] {
                launch("work", theme: theme, largest: largest)
                seen("Trip to Lyon")
                toWork()
                shot("work")
                seen("Try again")
                reveal(app.buttons["Try again: Taxi from the station"])
                shot("failed")

                launch("empty", theme: theme, largest: largest)
                XCTAssert(box.waitForExistence(timeout: patience))
                shot("empty")

                launch("receipt", theme: theme, largest: largest)
                seen("Changed in the folder")
                shot("receipt-top")
                app.swipeDown(velocity: .slow)
                shot("receipt")

                launch("reopen", theme: theme, largest: largest)
                seen("A message goes on with it.")
                shot("reopen")

                launch("all", theme: theme, largest: largest)
                seen("Search this folder")
                shot("all")

                launch("working", theme: theme, largest: largest)
                seen("Trip to Lyon")
                toWork()
                seen("Reading 3 of 5 hotel pages")
                shot("working")
            }
        }
    }
}
