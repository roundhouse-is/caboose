import XCTest

final class FilesUITests: ScreenTest {
    /// A chat whose document and picture are far above its newest message.
    func testFilesAreOpenedFoundAndDeleted() { filesFlow() }
    /// The same flow at the largest text size.
    func testFilesAreOpenedFoundAndDeletedAtLargestText() {
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        filesFlow()
    }
    private func filesFlow() {
        server.add(.words("# Packing\n\nA tent for two nights."), .call("image_generate", #"{"prompt":"A small red train"}"#), .words("Here it is."), .words((1...60).map { "Line \($0) of the long answer." }.joined(separator: "\n\n")))
        open()
        say("What do I take?"); seen("A tent for two nights.")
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
        let field = app.searchFields["Search chats, files, About me"].firstMatch
        write("red train", into: field)
        let more = app.buttons["More for A small red train"].firstMatch
        if !more.waitForExistence(timeout: 3) {
            let searchKey = app.keyboards.buttons["Search"].firstMatch
            if searchKey.exists && searchKey.isHittable { searchKey.tap() }
            for _ in 0..<8 where !more.exists { app.swipeUp() }
        }
        XCTAssert(more.waitForExistence(timeout: patience))
    }

    private func shot(_ name: String) { let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    private func page(_ words: String) throws -> String {
        let box = CGRect(x: 0, y: 0, width: 900, height: 1200), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg")
        try UIGraphicsImageRenderer(size: box.size).jpegData(withCompressionQuality: 0.9) { c in
            UIColor.white.setFill(); c.fill(box)
            (words as NSString).draw(in: box.insetBy(dx: 60, dy: 120), withAttributes: [.font: UIFont.systemFont(ofSize: 46)])
        }.write(to: file)
        return file.path()
    }
    /// Two photographed pages are one file whose words go along. Two pictures stand in for the camera, which a simulator does not have.
    func testPagesArePhotographedInTheChat() throws {
        app.launchEnvironment["CABOOSE_CAMERA"] = try [page("Dear parents, the parents' evening is on Thursday, 14 January."), page("Please bring the blue folder.")].joined(separator: ":")
        // Text-only models so the phone reads both pages on device instead of sending OCR requests ahead of the single chat reply.
        server.models(StandIn.models.replacing(#","image""#, with: ""))
        server.add(.words("On Thursday, 14 January. Bring the blue folder."))
        open()
        tapFirst(app.buttons["Add to your message"], until: button("Camera"))
        shot("camera-choice")
        tap("Camera")
        seen("All 2 pages read")
        shot("camera-pages")
        say("When is it?")
        seen("Bring the blue folder.")
        XCTAssert(server.chats[0].body.contains("parents' evening is on Thursday") && server.chats[0].body.contains("blue folder"))
        shot("camera-answer")
    }
}
