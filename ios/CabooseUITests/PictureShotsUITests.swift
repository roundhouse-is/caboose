import XCTest

/// Pictures of the look at a picture: a thing, a picture that is a paper, an unsure picture with its menu,
/// and the add sheet line with and without a seeing model. Light and dark, normal and largest text.
final class PictureShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "picture-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ size: String, _ seed: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_PICTURES": seed]
        app.launch()
        if question("Allow").waitForExistence(timeout: 2) { allow("Allow") }
    }

    private func back() { app.navigationBars.buttons.firstMatch.tap() }

    private func reach(_ words: String) {
        let it = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch
        for _ in 0..<24 {
            if it.exists, it.isHittable, it.frame.midY > 0, it.frame.midY < app.frame.height * 0.8 { return }
            app.swipeUp(velocity: .slow)
        }
        XCTAssert(it.exists && it.isHittable, "\(words) is not on the screen")
    }

    private func tour(_ size: String) {
        launch(size, "pictures")
        reach("A blurry photo of a receipt or a label.")
        let more = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'More for the paper A blurry photo'")).firstMatch
        XCTAssert(more.waitForExistence(timeout: patience), "the unsure paper has its menu")
        more.tap()
        seen("Read it as a paper")
        lightAndDark { shot("ios-pictures-unsure-\($0)-\(size)") }
        app.buttons["Close"].firstMatch.tap()
        XCTAssert(button("Read it as a paper").waitForNonExistence(timeout: patience))
        // It stands below the other one, in the largest text under the edge of the screen.
        reach("A chair with a broken leg on a wooden table.")

        launch(size, "thing")
        XCTAssert(app.navigationBars["Picture"].waitForExistence(timeout: patience), "the thing page is called Picture")
        seen("A chair with a broken leg on a wooden table.")
        lightAndDark { shot("ios-pictures-thing-\($0)-\(size)") }

        launch(size, "paper")
        XCTAssert(app.navigationBars["Paper"].waitForExistence(timeout: patience), "the paper page comes as a paper")
        seen("Dear customer,")
        lightAndDark { shot("ios-pictures-paper-\($0)-\(size)") }

        launch(size, "add")
        seen("Add a photo or file")
        seen("It stays with this folder on your phone. Your server gets the picture once, to read it.")
        lightAndDark { shot("ios-pictures-add-see-\($0)-\(size)") }

        launch(size, "add_nosee")
        seen("Add a photo or file")
        seen("It stays with this folder on your phone. The phone reads the words in it, and your server gets those words.")
        lightAndDark { shot("ios-pictures-add-nosee-\($0)-\(size)") }
    }

    private func relook(_ size: String) {
        launch(size, "relooked")
        seen("Some words on an older picture no longer count here.")
        seen("Undo")
        lightAndDark { shot("ios-pictures-relooked-\($0)-\(size)") }
    }
    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
    func testRelookNormal() { relook("normal") }
    func testRelookLargest() { relook("largest") }
}
