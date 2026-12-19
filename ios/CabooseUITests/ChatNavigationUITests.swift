import XCTest

final class ChatNavigationUITests: ScreenTest {
    private func edgeSwipeBack() {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.02, dy: 0.5))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.78, dy: 0.5))
        start.press(forDuration: 0.05, thenDragTo: end)
    }

    private func allowMicIfAsked() {
        if app.buttons["Allow"].waitForExistence(timeout: 3) { app.buttons["Allow"].tap() }
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let attachment = XCTAttachment(screenshot: image)
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)

        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "nav-iphone-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    /// Nothing that repeats may be left running once an answer is in, or the app is never at rest and each tap waits out the system's 120 s.
    func testAppIsAtRestWhenTheAnswerIsIn() {
        server.add(.words("Every Tuesday at nine."))
        open()
        say("When is bin day?")
        seen("Every Tuesday at nine.")
        let begin = Date()
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertLessThan(Date().timeIntervalSince(begin), 20, "the app never came to rest after the answer")
    }

    /// The same at the largest text with a heading, where Send took the keyboard down in the update that put the thread in place. It
    /// stayed in about one launch of four, so it is tried in several.
    func testAppIsAtRestAfterAHeadingAtLargestText() {
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        for launch in 1...6 {
            if launch > 1 { app.terminate() }
            server.add(.words("# Packing\n\nA tent for two nights."))
            open()
            say("What do I take?")
            seen("A tent for two nights.")
            let begin = Date()
            app.buttons["More"].tap()
            XCTAssertLessThan(Date().timeIntervalSince(begin), 20, "the app never came to rest after the answer in launch \(launch)")
        }
    }

    func testTemporaryDashedRowAndMarkedRow() {
        server.add(.words("Every Tuesday at nine."), .words("This stays until another chat."))
        open()
        say("When is bin day?")
        seen("Every Tuesday at nine.")

        // Back button returns to Chats with the left row marked.
        app.navigationBars.buttons.firstMatch.tap()
        let savedRow = button("When is bin day?")
        XCTAssert(savedRow.waitForExistence(timeout: patience))
        XCTAssertTrue(savedRow.isSelected)

        // Swipe back also lands on Chats with the row marked.
        savedRow.tap()
        seen("Every Tuesday at nine.")
        edgeSwipeBack()
        XCTAssert(savedRow.waitForExistence(timeout: patience))
        XCTAssertTrue(savedRow.isSelected)

        // Leaving a temporary chat with messages keeps it as a dashed row on top.
        app.buttons["New chat"].tap()
        app.switches["Temporary chat"].tap()
        seen("Nothing is saved")
        say("A secret note")
        seen("This stays until another chat.")
        app.navigationBars.buttons.firstMatch.tap()

        let tempRow = app.buttons["temporary-chat-row"]
        XCTAssert(tempRow.waitForExistence(timeout: patience))
        XCTAssertTrue(tempRow.isSelected)
        seen("Not saved. Gone when you open another chat")
        XCTAssertFalse(app.staticTexts["A secret note"].exists)

        // Tapping the dashed row reopens the temporary chat intact.
        tempRow.tap()
        seen("This stays until another chat.")

        // Opening another chat ends the temporary chat.
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssert(tempRow.waitForExistence(timeout: patience))
        app.buttons["New chat"].tap()
        seen("What are we working on?")
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssert(savedRow.waitForExistence(timeout: patience))
        XCTAssertFalse(tempRow.exists)
    }

    func testBackFromLiveInChatAndStandalone() throws {
        let wav = URL.temporaryDirectory.appending(path: "nav-live.wav")
        try Data(count: 100).write(to: wav)
        server.add(.words("It runs at eight."), .words("A stone archway."))
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()

        // 1. Live opened inside a chat: back ends Live and returns to that chat.
        open()
        say("When is the train?")
        seen("It runs at eight.")
        tapFirst(app.buttons["Live"], until: app.buttons["End Live"])
        allowMicIfAsked()
        seen("A stone archway.")
        edgeSwipeBack()
        XCTAssert(app.buttons["End Live"].waitForNonExistence(timeout: patience))
        seen("It runs at eight.")
        seen("A stone archway.")

        // 2. Live opened standalone: back ends Live and lands on Chats with the saved talk marked.
        app.terminate()
        server.add(.words("It is forty metres long."))
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "live"
        app.launch()

        XCTAssert(app.buttons["End Live"].waitForExistence(timeout: patience))
        allowMicIfAsked()
        seen("It is forty metres long.")
        edgeSwipeBack()
        XCTAssert(app.buttons["End Live"].waitForNonExistence(timeout: patience))
        seen("Chats")
        let savedTalk = button("How long is the platform?")
        XCTAssert(savedTalk.waitForExistence(timeout: patience))
        XCTAssertTrue(savedTalk.isSelected)
    }

    private func drag(fromY: CGFloat, toY: CGFloat) {
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: fromY))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: toY))
        start.press(forDuration: 0.05, thenDragTo: end)
    }

    private var viewportTop: CGFloat {
        let nav = app.navigationBars.firstMatch
        return nav.exists && nav.frame.maxY > 0 ? nav.frame.maxY : 110
    }

    private var viewportBottom: CGFloat {
        let search = app.textFields.firstMatch
        return search.exists && search.frame.minY > 0 ? search.frame.minY : app.frame.maxY - 100
    }

    private func captureFourCorners(theme: String, size: String) throws {
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        let category = size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"

        // 1. Chats from the top of the list (CHATS, dashed temporary row, and marked row in normal size).
        app.terminate()
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", category]
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment.removeValue(forKey: "CABOOSE_SERVER_URL")
        app.launchEnvironment.removeValue(forKey: "CABOOSE_MIC_WAV")
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "chats"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launch()

        let tempRow = app.buttons["temporary-chat-row"]
        let quote = button("Boiler service quote")
        XCTAssert(tempRow.waitForExistence(timeout: patience) || quote.waitForExistence(timeout: patience))
        let chatsTitle = app.staticTexts["chats-title"].firstMatch
        for _ in 0..<10 {
            if chatsTitle.exists && chatsTitle.frame.minY >= viewportTop - 4
                && tempRow.exists && tempRow.frame.minY >= chatsTitle.frame.maxY - 4
                && tempRow.frame.maxY <= viewportBottom {
                break
            }
            drag(fromY: 0.35, toY: 0.80)
        }
        XCTAssertTrue(chatsTitle.exists && chatsTitle.frame.minY >= viewportTop - 4)
        XCTAssertTrue(tempRow.exists && tempRow.frame.minY >= viewportTop)
        if size == "normal" {
            XCTAssertTrue(quote.exists && quote.frame.maxY <= viewportBottom)
        }
        shot("chats-\(theme)-\(size)")

        // 2. Chats rows: TODAY header with marked row, unseen dot, and folder label together.
        let letter = button("Tax letter")
        let about = button("Boiler check")
        for _ in 0..<15 {
            let scrolledPastTop = !chatsTitle.exists || chatsTitle.frame.maxY <= viewportTop + 4
            let allVisible = quote.exists && letter.exists && about.exists
                && quote.frame.minY >= viewportTop + 36
                && about.frame.maxY <= viewportBottom - 2
            if scrolledPastTop && allVisible { break }
            if !about.exists || about.frame.maxY > viewportBottom - 2 || !scrolledPastTop {
                drag(fromY: about.exists ? 0.65 : 0.72, toY: about.exists ? 0.42 : 0.36)
            } else if quote.frame.minY < viewportTop + 36 {
                drag(fromY: 0.45, toY: 0.65)
            }
        }
        XCTAssert(quote.waitForExistence(timeout: patience))
        XCTAssertTrue(quote.isSelected)
        XCTAssertTrue(letter.exists && letter.frame.maxY <= viewportBottom)
        XCTAssertTrue(about.exists && about.frame.maxY <= viewportBottom)
        shot("chats-rows-\(theme)-\(size)")

        // 3. Live, then edge-swipe back to Chats with the saved talk's row marked.
        let wav = URL.temporaryDirectory.appending(path: "nav-shot-\(theme)-\(size).wav")
        try Data(count: 100).write(to: wav)
        server.add(.words("The next train leaves at 14:05 from platform 3."))

        app.terminate()
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", category]
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchEnvironment["CABOOSE_MIC_WAV"] = wav.path()
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "live"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launch()

        XCTAssert(app.buttons["End Live"].waitForExistence(timeout: patience))
        allowMicIfAsked()
        seen("The next train leaves at 14:05 from platform 3.")
        shot("live-\(theme)-\(size)")

        edgeSwipeBack()
        XCTAssert(app.buttons["End Live"].waitForNonExistence(timeout: patience))
        let savedTalk = button("How long is the platform?")
        for _ in 0..<10 {
            if savedTalk.exists && savedTalk.frame.minY >= viewportTop + 36 && savedTalk.frame.maxY <= viewportBottom - 2 {
                break
            }
            if !savedTalk.exists || savedTalk.frame.maxY > viewportBottom - 2 {
                drag(fromY: 0.70, toY: 0.42)
            } else {
                drag(fromY: 0.45, toY: 0.65)
            }
        }
        XCTAssert(savedTalk.waitForExistence(timeout: patience))
        XCTAssertTrue(savedTalk.isSelected)
        XCTAssertTrue(savedTalk.frame.minY >= viewportTop && savedTalk.frame.maxY <= viewportBottom)
        shot("live-back-\(theme)-\(size)")
    }

    func testScreenshotsLightNormal() throws { try captureFourCorners(theme: "light", size: "normal") }
    func testScreenshotsDarkNormal() throws { try captureFourCorners(theme: "dark", size: "normal") }
    func testScreenshotsLightLargest() throws { try captureFourCorners(theme: "light", size: "largest") }
    func testScreenshotsDarkLargest() throws { try captureFourCorners(theme: "dark", size: "largest") }
}
