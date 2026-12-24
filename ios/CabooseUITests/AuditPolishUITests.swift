import XCTest

/// Verifies the iPhone screen audit fixes across normal and AccessibilityXXXL text sizes.
final class AuditPolishUITests: ScreenTest {
    private func relaunch(size: String, env: [String: String]) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = [
            "-UIPreferredContentSizeCategoryName",
            size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL",
        ]
        var next: [String: String] = [
            "CABOOSE_FRESH": "1",
            "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_THEME": "light",
        ]
        for (k, v) in env { next[k] = v }
        app.launchEnvironment = next
        app.launch()
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func button(containing text: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func drag(fromY: CGFloat, toY: CGFloat) {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: fromY))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: toY))
        start.press(forDuration: 0.05, thenDragTo: end)
    }

    private func scrollTo(_ target: XCUIElement, name: String, maxSwipes: Int = 30, file: StaticString = #filePath, line: UInt = #line) {
        let nav = app.navigationBars.firstMatch
        let topBound: CGFloat = nav.exists && nav.frame.maxY > 0 ? nav.frame.maxY + 4 : 110
        let bottomBound: CGFloat = app.frame.height - 90
        func visible() -> Bool {
            target.exists && target.isHittable && target.frame.minY >= topBound && target.frame.maxY <= bottomBound
        }
        if visible() { return }
        if target.exists && target.frame.minY < topBound {
            for _ in 0..<maxSwipes {
                if visible() { return }
                drag(fromY: 0.35, toY: 0.65)
            }
        }
        for _ in 0..<maxSwipes {
            if visible() { return }
            drag(fromY: 0.65, toY: 0.35)
        }
        XCTAssert(target.waitForExistence(timeout: patience), "\(name) is not on the screen", file: file, line: line)
    }

    func testSecondOpinionMemoryAndYourTurnNormal() {
        relaunch(size: "normal", env: ["CABOOSE_SERVER_URL": server.url])
        seen("What are we working on?")
        openSettings()
        tap("Server")
        seen("Models")
        XCTAssert(app.buttons["Second opinion, Off"].waitForExistence(timeout: patience), "Second opinion row should show Off")

        relaunch(size: "normal", env: ["CABOOSE_SEED_ACTIONS": "demo", "CABOOSE_SEED_SCREEN": "chats"])
        seen("Your turn")
        XCTAssert(app.buttons["See all"].waitForExistence(timeout: patience), "Chats Your turn link should read See all")
        XCTAssertFalse(app.buttons["See all 6"].exists, "Chats Your turn link should not show a conflicting count")

        tap("Memory")
        seen("Remembered")
        XCTAssert(element(containing: "Nothing remembered yet.").waitForExistence(timeout: patience), "Memory empty-state help missing")
        let addBtn = app.buttons["Add"].firstMatch
        XCTAssert(addBtn.waitForExistence(timeout: patience))
        XCTAssertFalse(addBtn.isEnabled, "Add button should be disabled when input is empty")
    }

    func testApprovalHeadingAndLetterButtonsAtLargestText() {
        relaunch(size: "largest", env: ["CABOOSE_SEED_SELFHELP": "change"])
        seen("Allow once")
        let navBar = app.navigationBars.firstMatch
        let heading = app.staticTexts["Needs your OK"].firstMatch
        XCTAssert(heading.waitForExistence(timeout: patience), "NEEDS YOUR OK heading should exist")
        XCTAssertGreaterThanOrEqual(heading.frame.minY, navBar.frame.maxY - 2, "NEEDS YOUR OK heading clipped under nav bar")
        XCTAssertLessThanOrEqual(heading.frame.maxY, app.frame.height, "NEEDS YOUR OK heading below screen")

        relaunch(size: "largest", env: ["CABOOSE_SEED_ACTIONS": "demo", "CABOOSE_SEED_SCREEN": "chats"])
        seen("Your turn")
        let billsChat = button(containing: "Oakridge & Streamly")
        scrollTo(billsChat, name: "Oakridge & Streamly")
        billsChat.tap()
        seen("Elm Power")

        let remind = app.buttons["Remind me"].firstMatch
        let done = app.buttons["Done"].firstMatch
        let how = app.buttons["How this was read"].firstMatch
        scrollTo(how, name: "How this was read")
        XCTAssert(remind.exists && done.exists && how.exists, "All three letter action buttons should exist")
        XCTAssertGreaterThanOrEqual(done.frame.minY, remind.frame.maxY - 2, "Done should stack below Remind me")
        XCTAssertGreaterThanOrEqual(how.frame.minY, done.frame.maxY - 2, "How this was read should stack below Done")
        XCTAssertLessThan(abs(done.frame.minX - remind.frame.minX), 6, "Done should align with Remind me")
        XCTAssertLessThan(abs(how.frame.minX - remind.frame.minX), 6, "How this was read should align with Remind me")
        XCTAssertGreaterThan(done.frame.width, app.frame.width * 0.6, "Letter action buttons should be full width")
    }

    func testApprovalButtonsInViewAtLargestText() {
        relaunch(size: "largest", env: ["CABOOSE_SEED_SELFHELP": "change"])
        seen("Allow once")
        let notNow = app.buttons["Not now"].firstMatch
        let once = app.buttons["Allow once"].firstMatch
        let always = app.buttons["Always for this tool"].firstMatch
        for (name, b) in [("Not now", notNow), ("Allow once", once), ("Always for this tool", always)] {
            XCTAssertTrue(b.waitForExistence(timeout: patience), "\(name) is not on the card")
            XCTAssertTrue(b.isHittable, "\(name) is out of view")
        }
        let composer = app.buttons["Add to your message"].firstMatch
        XCTAssertTrue(composer.waitForExistence(timeout: patience), "the composer is not on the screen")
        XCTAssertLessThanOrEqual(once.frame.maxY, composer.frame.minY, "Allow once is behind the composer")
        XCTAssertLessThanOrEqual(always.frame.maxY, composer.frame.minY, "Always for this tool is behind the composer")
        let more = app.buttons["Show more"].firstMatch
        XCTAssertTrue(more.exists, "the long body is not folded with Show more")
        more.tap()
        XCTAssertTrue(app.buttons["Show less"].waitForExistence(timeout: patience), "the folded body cannot be opened")
    }

    func testNewFolderFooterScrollsAtLargestText() {
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        server.add(.words("Hello."))
        open()
        app.navigationBars.buttons.firstMatch.tap()
        tap("New folder")
        seen("What is it about?")
        let field = app.textFields["What it is about"].exists ? app.textFields["What it is about"] : app.textViews["What it is about"]
        XCTAssertTrue(field.waitForExistence(timeout: patience), "the field is not on the page")
        XCTAssertTrue(field.isHittable, "the field is behind the footer")
        let start = app.buttons["Start empty"].firstMatch
        XCTAssertTrue(start.waitForExistence(timeout: patience), "Start empty is not on the page")
        XCTAssertLessThanOrEqual(field.frame.maxY, start.frame.minY + 1, "the footer overlaps the field")
    }

    private func chatsInset(size: String) {
        relaunch(size: size, env: ["CABOOSE_SEED_NAV": "chats"])
        let search = app.searchFields["Search chats, files, memory"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout: patience), "the search box is not on the screen")
        let last = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Dentist appointment'")).firstMatch
        for _ in 0..<16 { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(last.waitForExistence(timeout: patience), "the last chat is not on the screen")
        settled(last)
        XCTAssertGreaterThanOrEqual(search.frame.minY - last.frame.maxY, search.frame.height - 2, "the list is not inset by the search bar at \(size)")
    }
    func testChatsListIsInsetByTheSearchBar() { chatsInset(size: "normal") }
    func testChatsListIsInsetByTheSearchBarLargest() { chatsInset(size: "largest") }

    /// The words are in the second message of the chat, and the search is typed letter by letter.
    func testTheSearchFindsWhatWasSaidAndKeepsUpWithTheTyping() {
        relaunch(size: "normal", env: ["CABOOSE_SEED_SHELL": "home18"])
        let search = app.searchFields["Search chats, files, memory"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout: patience), "the search box is not on the screen")
        write("quotes in", into: search)
        seen("Chats · 1")
        search.typeText("zz")
        seen("Nothing found for \"quotes inzz\"")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Chats · 1'")).firstMatch.exists)
    }

    func testToolsStackAndEmailAccessibleAtLargestText() {
        relaunch(size: "largest", env: ["CABOOSE_SEED_CONNECTIONS": "demo", "CABOOSE_SEED_SCREEN": "settings"])
        let alexRow = button(containing: "alex@example.com")
        scrollTo(alexRow, name: "alex@example.com")
        XCTAssert(alexRow.exists && alexRow.isHittable)

        relaunch(size: "largest", env: ["CABOOSE_SERVER_URL": server.url])
        seen("What are we working on?")
        openSettings()
        tap("What Caboose may do")
        seen("Auto mode")
        let auto = app.staticTexts["Auto mode"].firstMatch
        XCTAssert(auto.waitForExistence(timeout: patience))
    }
}
