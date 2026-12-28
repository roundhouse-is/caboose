import XCTest

/// Captures screenshots of every main iPhone screen in light and dark, normal and largest text.
final class AuditShotsUITests: ScreenTest {
    private var shotsFolder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "audit-iphone-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    private func shot(_ screen: String, theme: String, size: String) {
        let name = "\(screen)-\(theme)-\(size)"
        let image = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: image)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
        try? image.pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    private func relaunch(size: String, env: [String: String]) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        var next: [String: String] = [
            "CABOOSE_FRESH": "1",
            "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_THEME": "light",
        ]
        for (k, v) in env { next[k] = v }
        app.launchEnvironment = next
        app.launch()
    }

    private func back() {
        let b = app.buttons["BackButton"].firstMatch
        if b.exists && b.isHittable {
            b.tap()
        } else {
            app.navigationBars.buttons.firstMatch.tap()
        }
    }

    private func allowSystemIfAsked() {
        if question("Allow").waitForExistence(timeout: 2) {
            allow("Allow")
        }
    }

    private func allowMicIfAsked() {
        if app.buttons["Allow"].waitForExistence(timeout: 3) {
            app.buttons["Allow"].tap()
        }
        allowSystemIfAsked()
    }

    private func element(containing text: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func button(containing text: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    private func scrollTo(_ target: XCUIElement, name: String, maxSwipes: Int = 30, file: StaticString = #filePath, line: UInt = #line) {
        let nav = app.navigationBars.firstMatch
        let topBound: CGFloat = nav.exists && nav.frame.maxY > 0 ? nav.frame.maxY + 4 : 110
        let searchBox = app.descendants(matching: .any).matching(NSPredicate(format: "label == 'Search chats, files, About me'")).firstMatch
        let bottomBound: CGFloat = (searchBox.exists && searchBox.frame.minY > 200) ? searchBox.frame.minY - 6 : app.frame.height - 40
        func visible() -> Bool {
            target.exists && target.isHittable && target.frame.minY >= topBound && target.frame.midY <= bottomBound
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
        if target.exists && target.isHittable { return }
        for _ in 0..<maxSwipes {
            if visible() { return }
            drag(fromY: 0.35, toY: 0.65)
        }
        if target.exists && target.isHittable { return }
        XCTAssert(target.waitForExistence(timeout: patience), "\(name) is not on the screen", file: file, line: line)
    }

    private func scrollTap(_ start: String, file: StaticString = #filePath, line: UInt = #line) {
        let target = button(start)
        scrollTo(target, name: start, file: file, line: line)
        target.tap()
    }

    private func drag(fromY: CGFloat, toY: CGFloat) {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: fromY))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: toY))
        start.press(forDuration: 0.05, thenDragTo: end)
    }

    private func captureCorner(size: String) throws {
        // 1. Onboarding first screen and server choices.
        relaunch(size: size, env: [:])
        seen("Get started")
        lightAndDark { shot("onboarding", theme: $0, size: size) }
        getStarted()
        seen("Do you have an AI server?")
        lightAndDark { shot("onboarding-choose", theme: $0, size: size) }

        // 2. New chat, composer plus sheet, temporary chat, Settings top level, and Tools.
        relaunch(size: size, env: ["CABOOSE_SERVER_URL": server.url])
        seen("What are we working on?")
        lightAndDark { shot("chat-new", theme: $0, size: size) }

        tapFirst(app.buttons["Add to your message"], until: element(containing: "Your message"))
        seen("Connections")
        let sheetLast = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Connections")).firstMatch
        XCTAssert(sheetLast.waitForExistence(timeout: patience))
        if let sheetScroll = app.scrollViews.allElementsBoundByIndex.first(where: { $0.exists && $0.frame.minY > 0 }) {
            XCTAssertLessThanOrEqual(sheetScroll.frame.maxY, app.frame.maxY + 0.5, "The action sheet should stay within the screen")
            if sheetLast.frame.maxY <= sheetScroll.frame.maxY {
                XCTAssertLessThanOrEqual(sheetLast.frame.maxY, app.frame.maxY - 32, "The last action row should clear the home indicator")
            }
        } else {
            XCTFail("The action sheet is not on the screen")
        }
        lightAndDark { shot("chat-plus", theme: $0, size: size) }

        let closeSheet = app.buttons["Close"].firstMatch
        XCTAssert(closeSheet.waitForExistence(timeout: patience))
        closeSheet.tap()
        XCTAssert(closeSheet.waitForNonExistence(timeout: patience))

        let tempSwitch = app.switches["Temporary chat"].firstMatch
        let tempButton = app.buttons["Temporary chat"].firstMatch
        let tempToggle = tempSwitch.exists ? tempSwitch : tempButton
        XCTAssert(tempToggle.waitForExistence(timeout: patience))
        tempToggle.tap()
        seen("Nothing is saved")
        lightAndDark { shot("chat-temporary", theme: $0, size: size) }

        back()
        let settingsBtn = app.buttons["Settings"].firstMatch
        XCTAssert(settingsBtn.waitForExistence(timeout: patience))
        settingsBtn.tap()
        seen("Server")
        seen("Connections")
        seen("What Caboose may do")
        lightAndDark { shot("settings", theme: $0, size: size) }

        tap("What Caboose may do")
        seen("Auto mode")
        lightAndDark { shot("tools", theme: $0, size: size) }

        // 3. Chats list with temporary dashed row, marked row, unseen dot, and folder label.
        relaunch(size: size, env: ["CABOOSE_SEED_NAV": "chats"])
        let tempRow = app.buttons["temporary-chat-row"]
        let quoteRow = button("Boiler service quote")
        XCTAssert(tempRow.waitForExistence(timeout: patience) || quoteRow.waitForExistence(timeout: patience))
        let chatsTitle = app.staticTexts["chats-title"].firstMatch
        let navBar = app.navigationBars.firstMatch
        let viewportTop: CGFloat = navBar.exists && navBar.frame.maxY > 0 ? navBar.frame.maxY : 110
        let searchField = app.searchFields["Search chats, files, About me"].firstMatch
        let viewportBottom: CGFloat = searchField.exists && searchField.frame.minY > 0 ? searchField.frame.minY : app.frame.maxY - 100
        for _ in 0..<12 {
            if chatsTitle.exists && chatsTitle.frame.minY >= viewportTop - 4
                && tempRow.exists && tempRow.frame.minY >= chatsTitle.frame.maxY - 4
                && tempRow.frame.maxY <= viewportBottom {
                break
            }
            drag(fromY: 0.35, toY: 0.80)
        }
        XCTAssert(tempRow.waitForExistence(timeout: patience))
        let list = app.collectionViews.firstMatch
        XCTAssert(list.waitForExistence(timeout: patience))
        XCTAssertLessThanOrEqual(list.frame.maxY, searchField.frame.minY + 1, "The chats list must end above the search box")
        lightAndDark { shot("chats", theme: $0, size: size) }

        // 4. Your turn preview, About me, Timetable, Folder page, and Bills/Letter chat.
        relaunch(size: size, env: ["CABOOSE_SEED_ACTIONS": "demo", "CABOOSE_SEED_SCREEN": "chats"])
        seen("Today")
        lightAndDark { shot("chats-yourturn", theme: $0, size: size) }

        scrollTap("About me")
        // The list makes only the rows near the screen, and at the largest text the last part is below it.
        XCTAssert(app.buttons["More for About me"].waitForExistence(timeout: patience))
        lightAndDark { shot("memory", theme: $0, size: size) }
        scrollTo(app.staticTexts["Also here"].firstMatch, name: "Also here")
        back()

        scrollTap("Timetable")
        allowSystemIfAsked()
        seen("Morning mail digest")
        lightAndDark { shot("timetable", theme: $0, size: size) }
        back()

        // Its step is in Your turn, so the home shelf leaves the folder out and All folders leads to it.
        let allFolders = button(containing: "All folders")
        scrollTo(allFolders, name: "All folders")
        allFolders.tap()
        let folderBtn = button(containing: "Flat on Elm Street")
        scrollTo(folderBtn, name: "Flat on Elm Street")
        folderBtn.tap()
        seen("E-sign the flat contract")
        lightAndDark { shot("folder", theme: $0, size: size) }
        back()
        back()

        let billsChat = button(containing: "Oakridge & Streamly")
        scrollTo(billsChat, name: "Oakridge & Streamly")
        billsChat.tap()
        seen("Elm Power")
        lightAndDark { shot("chat-bills", theme: $0, size: size) }

        // 5. Timetable runs and Run detail.
        relaunch(size: size, env: ["CABOOSE_SEED_CALENDARS": "demo"])
        XCTAssert(app.buttons["Settings"].firstMatch.waitForExistence(timeout: patience))
        scrollTap("Timetable")
        allowSystemIfAsked()
        seen("Runs")
        let runBtn = button(containing: "What is on today?")
        scrollTo(runBtn, name: "What is on today?")
        lightAndDark { shot("timetable-runs", theme: $0, size: size) }
        runBtn.tap()
        seen("What is on today?")
        scrollTo(element(containing: "Standup"), name: "Standup")
        lightAndDark { shot("run-detail", theme: $0, size: size) }

        // 6. Research report, research chat, and populated Files (Library).
        relaunch(size: size, env: ["CABOOSE_RESEARCH_SEED": "report"])
        seen("Free euro checking accounts")
        let closeDoc = app.buttons["Close"].firstMatch
        XCTAssert(closeDoc.waitForExistence(timeout: patience))
        lightAndDark { shot("report", theme: $0, size: size) }
        closeDoc.tap()
        XCTAssert(closeDoc.waitForNonExistence(timeout: patience))
        seen("Free euro checking accounts")
        lightAndDark { shot("chat-research", theme: $0, size: size) }
        back()
        scrollTap("Files")
        seen("Documents")
        seen("Free euro checking accounts")
        lightAndDark { shot("files", theme: $0, size: size) }

        // 7. Chat with answer and web search tool card.
        relaunch(size: size, env: ["CABOOSE_SEARCH_SEED": "source"])
        seen("On Sundays the ferry leaves")
        lightAndDark { shot("chat-tools", theme: $0, size: size) }

        // 8. Chat with delegated parts tool card.
        relaunch(size: size, env: ["CABOOSE_SEED_PARTS": "done"])
        seen("Yes, it works.")
        lightAndDark { shot("chat-parts", theme: $0, size: size) }

        // 9. Chat with order answer and tracking links.
        relaunch(size: size, env: ["CABOOSE_SEED_ORDER": "order"])
        seen("2048")
        lightAndDark { shot("chat-order", theme: $0, size: size) }

        // 10. Approval card.
        relaunch(size: size, env: ["CABOOSE_SEED_SELFHELP": "change"])
        seen("Allow once")
        lightAndDark { shot("approval", theme: $0, size: size) }

        // 11. Settings Connections and Web search.
        // The seed opens Settings on its Connections page.
        relaunch(size: size, env: ["CABOOSE_SEED_CONNECTIONS": "demo", "CABOOSE_SEED_SCREEN": "settings"])
        let alexRow = button(containing: "alex@example.com")
        scrollTo(alexRow, name: "alex@example.com")
        lightAndDark { shot("settings-connections", theme: $0, size: size) }

        let searchRow = button(containing: "Kagi")
        scrollTo(searchRow, name: "Kagi")
        searchRow.tap()
        seen("Web search")
        seen("Kagi")
        lightAndDark { shot("search", theme: $0, size: size) }

        // 12. Live.
        let wav = URL.temporaryDirectory.appending(path: "audit-live-\(size).wav")
        try Data(count: 100).write(to: wav)
        server.add(.words("The next train leaves at 14:05 from platform 3."))
        relaunch(size: size, env: [
            "CABOOSE_SERVER_URL": server.url,
            "CABOOSE_MIC_WAV": wav.path(),
            "CABOOSE_SEED_NAV": "live",
        ])
        XCTAssert(app.buttons["End Live"].waitForExistence(timeout: patience))
        allowMicIfAsked()
        seen("The next train leaves at 14:05 from platform 3.")
        lightAndDark { shot("live", theme: $0, size: size) }
    }

    /// The words and the button stand at the end of the card, where the chat opens, so nobody has to look for them.
    private func refusedKey(size: String) {
        relaunch(size: size, env: ["CABOOSE_RESEARCH_SEED": "refused"])
        seen("The server refused this key. Check it in Settings.")
        let settings = app.buttons["Settings"].firstMatch
        XCTAssert(settings.waitForExistence(timeout: patience) && settings.isHittable, "Settings is on the screen as the chat opens")
        lightAndDark { shot("research-refused", theme: $0, size: size) }
        settings.tap()
        XCTAssert(button(containing: "Change address or key").waitForExistence(timeout: patience), "the page with the key opens")
        shot("research-refused-settings", theme: "dark", size: size)
    }
    func testRefusedKeyNormal() { refusedKey(size: "normal") }
    func testRefusedKeyLargest() { refusedKey(size: "largest") }

    func testNormal() throws { try captureCorner(size: "normal") }
    func testLargest() throws { try captureCorner(size: "largest") }
}
