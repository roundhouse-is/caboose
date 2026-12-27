import XCTest

private let ferry = "The ferry to Selvhaven leaves at 9:40 today."

/// The bookmark under an answer, from the chat to the Memory page and back.
final class AnswerMemoryUITests: ScreenTest {
    func testSaveRemoveAndSaveAgain() {
        server.add(.words(ferry))
        open()
        say("When does the ferry leave?")
        seen(ferry)
        let save = app.buttons["Keep in About me"], remove = app.buttons["Take out of About me"], undo = app.buttons["Undo"]
        XCTAssert(save.waitForExistence(timeout: patience))
        save.tap()
        XCTAssert(remove.waitForExistence(timeout: patience) && undo.exists && !save.exists)
        undo.tap()
        XCTAssert(save.waitForExistence(timeout: patience) && !undo.exists)
        save.tap()
        XCTAssert(remove.waitForExistence(timeout: patience))

        // As after a restart: the chat still knows, and the note of the save is gone.
        app.terminate()
        app.launchEnvironment["CABOOSE_FRESH"] = nil
        app.launch()
        reopen()
        XCTAssert(remove.waitForExistence(timeout: patience) && !undo.exists)
        remove.tap()
        XCTAssert(undo.waitForExistence(timeout: patience) && undo.isHittable && save.exists)
        undo.tap()
        XCTAssert(remove.waitForExistence(timeout: patience))

        back(); tap("About me")
        let row = button(ferry)
        XCTAssert(row.waitForExistence(timeout: patience))
        row.tap()
        tap("Take it out")
        XCTAssert(row.waitForNonExistence(timeout: patience))
        back(); reopen()
        XCTAssert(save.waitForExistence(timeout: patience) && !remove.exists)
    }
    private func back() { app.navigationBars.buttons.firstMatch.tap() }
    /// Into the chat, from the list or from the new chat that the app starts with.
    private func reopen() {
        let row = button("When does the ferry leave?")
        if !row.waitForExistence(timeout: 3) { back() }
        XCTAssert(row.waitForExistence(timeout: patience), "the chat is not in the list")
        row.tap()
        seen(ferry)
    }
}

/// Pictures of an answer that is not saved, just saved with its note, and saved before.
final class AnswerMemoryShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
    private func states(_ size: String) {
        server.add(.words(ferry))
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        open()
        say("When does the ferry leave?")
        let save = app.buttons["Keep in About me"], remove = app.buttons["Take out of About me"]
        XCTAssert(save.waitForExistence(timeout: patience))
        lightAndDark { ground(isDark: $0 == "dark"); shot("empty-\($0)-\(size)") }
        save.tap()
        XCTAssert(remove.waitForExistence(timeout: patience) && app.buttons["Undo"].isHittable)
        lightAndDark { ground(isDark: $0 == "dark"); shot("note-\($0)-\(size)") }
    }
    /// The same words were saved from an answer before.
    private func already(_ size: String) {
        server.add(.words(ferry)); server.add(.words(ferry))
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        open()
        say("When does the ferry leave?")
        let save = app.buttons["Keep in About me"]
        XCTAssert(save.waitForExistence(timeout: patience))
        save.tap()
        XCTAssert(app.buttons["Take out of About me"].waitForExistence(timeout: patience))
        say("And when does it leave?")
        XCTAssert(save.waitForExistence(timeout: patience))
        save.tap()
        seen("Already in About me")
        lightAndDark { ground(isDark: $0 == "dark"); shot("already-\($0)-\(size)") }
    }
    func testAlreadyNormal() { already("normal") }
    func testAlreadyLargest() { already("largest") }
    func testNormal() { states("normal") }
    func testLargest() { states("largest") }
}
