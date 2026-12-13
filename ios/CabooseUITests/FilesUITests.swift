import XCTest

final class FilesUITests: ScreenTest {
    /// A chat whose document and picture are far above its newest message.
    func testFilesAreOpenedFoundAndDeleted() {
        server.add(.words("# Packing\n\nA tent for two nights."), .call("image_generate", #"{"prompt":"A small red train"}"#), .words("Here it is."), .words((1...60).map { "Line \($0) of the long answer." }.joined(separator: "\n\n")))
        app.launchEnvironment["CABOOSE_UNDO_SECONDS"] = "15"
        open()
        sleep(3); say("What do I take?"); seen("A tent for two nights.")
        app.buttons["More"].tap(); tap("Make it a document"); seen("Ask for a change"); app.buttons["Close"].tap()
        say("A train, please"); seen("Here it is.")
        say("And a long text"); seen("Line 60")
        app.navigationBars.buttons.firstMatch.tap()
        tap("Files, 2 kept")
        tap("Packing"); seen("A tent for two nights.")
        app.buttons["More for this document"].tap(); tap("Open chat")
        // The place it came from, not the newest message.
        let card = app.buttons["Document. Packing. A tent for two nights."]
        XCTAssert(card.waitForExistence(timeout: patience) && card.wait(for: \.isHittable, toEqual: true, timeout: patience))
        app.navigationBars.buttons.firstMatch.tap()
        let picture = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'A small red train. What do I take'")).firstMatch
        XCTAssert(picture.waitForExistence(timeout: patience), "the way back leads to the files"); picture.tap()
        tap("Delete"); seen("Picture deleted"); XCTAssertFalse(picture.exists)
        tap("Undo"); XCTAssert(picture.waitForExistence(timeout: patience))
        app.buttons["More for Packing"].tap(); tap("Delete"); seen("Document deleted")
        XCTAssert(app.buttons["Undo"].waitForNonExistence(timeout: 25))
        app.navigationBars.buttons.firstMatch.tap()
        let field = app.descendants(matching: .any).matching(NSPredicate(format: "label == 'Search chats, files, memory'")).firstMatch
        XCTAssert(field.waitForExistence(timeout: patience)); field.tap(); field.typeText("red train")
        XCTAssert(app.buttons["More for A small red train"].waitForExistence(timeout: patience))
    }
}
