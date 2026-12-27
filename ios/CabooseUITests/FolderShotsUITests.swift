import XCTest

/// Pictures of Chats and All folders with open, needing-you and closed folders, light and dark, normal and largest text.
final class FolderShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "chats-folders-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        server.models(#"{"object":"list","data":[{"id":"small-9b","object":"model","modality":"text","supported_parameters":["tools"]},{"id":"speaks","object":"model","modality":"speech"}]}"#)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": "folders19", "CABOOSE_SERVER_URL": server.url]
        app.launch()
    }

    private func scrollTo(_ text: String) {
        let el = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        let h = app.windows.firstMatch.frame.height
        for _ in 0..<24 {
            if el.exists, el.frame.maxY < h - 80, el.frame.minY > 120 { return }
            app.swipeUp()
        }
        XCTAssert(el.exists, "\(text) did not come on the screen")
    }

    private func tour(_ size: String) {
        launch(size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        if question("Allow").waitForExistence(timeout: 2) { allow("Allow") }
        let all = button("All folders")
        for _ in 0..<12 where !(all.exists && all.isHittable) { app.swipeUp() }
        XCTAssert(all.waitForExistence(timeout: patience))
        if question("Allow").exists { allow("Allow") }
        lightAndDark { shot("ios-chats-\($0)-\(size)") }
        tap("All folders")
        seen("Needs you")
        lightAndDark { shot("ios-folders-needs-\($0)-\(size)") }
        seen("Your server refused the key.")
        XCTAssert(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Outlook has not answered since")).firstMatch.exists, "the mailbox is named")
        let waits = app.buttons.matching(NSPredicate(format: "label == %@", "Matter 11. Their turn. Not read for now")).firstMatch
        for _ in 0..<16 where !(waits.exists && waits.isHittable) { app.swipeUp() }
        XCTAssert(waits.exists, "a folder that waits for the server does not say it again")
        lightAndDark { shot("ios-folders-new-\($0)-\(size)") }
        scrollTo("Closed · 4")
        lightAndDark { shot("ios-folders-closed-\($0)-\(size)") }
        let new = app.buttons.matching(NSPredicate(format: "label == %@", "Boiler service. New mail, their turn")).firstMatch
        for _ in 0..<24 where !(new.exists && new.isHittable) { app.swipeDown() }
        new.tap()
        seen("Since you last looked")
        let mark = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Update on your matter. New mail.")).firstMatch
        for _ in 0..<12 where !(mark.exists && mark.isHittable) { app.swipeUp() }
        app.swipeUp()
        XCTAssert(mark.exists, "the new mail has its mark on the page")
        lightAndDark { shot("ios-folder-new-\($0)-\(size)") }
        // The visit was the look at it.
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssert(new.waitForNonExistence(timeout: patience), "the opened folder has no new mail any more")
    }

    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
}
