import XCTest

/// Pictures of Chats, its one search, About me and Files, light and dark, normal and largest text.
final class Slice18ShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "slice18-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ size: String, _ seed: String = "home18") {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        server.models(#"{"object":"list","data":[{"id":"small-9b","object":"model","modality":"text","supported_parameters":["tools"]},{"id":"speaks","object":"model","modality":"speech"}]}"#)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_SHELL": seed, "CABOOSE_SERVER_URL": server.url]
        app.launch()
    }

    private func back() {
        let b = app.buttons["BackButton"].firstMatch
        if b.exists && b.isHittable { b.tap() } else { app.navigationBars.buttons.firstMatch.tap() }
    }

    private func tour(_ size: String) {
        launch(size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        lightAndDark { shot("chats-\($0)-\(size)") }
        tap("Files")
        seen("Boiler service report")
        lightAndDark { shot("files-\($0)-\(size)") }
        back()
        tap("About me")
        seen("Also here")
        seen("The boiler service is each autumn")
        lightAndDark { shot("memory-\($0)-\(size)") }
        back()
        let field = app.searchFields["Search chats, files, About me"].firstMatch
        XCTAssert(field.waitForExistence(timeout: patience))
        write("boiler", into: field)
        seen("Chats · 1")
        if size == "normal" { seen("Files · 1"); seen("About me · 1") }
        if size == "largest" {
            // The keyboard would cover the sections, so it goes down first.
            let key = app.keyboards.buttons["Search"]
            if key.exists { key.tap() }
        }
        lightAndDark { shot("search-\($0)-\(size)") }
        if size == "largest" {
            let memory = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'About me · 1'")).firstMatch
            for _ in 0..<8 where !memory.exists { app.swipeUp() }
            XCTAssert(memory.exists)
            lightAndDark { shot("search-more-\($0)-\(size)") }
        }
    }

    private func empty(_ size: String) {
        launch(size, "home18empty")
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        tap("Files")
        seen("Nothing")
        lightAndDark { shot("files-empty-\($0)-\(size)") }
        back()
        tap("About me")
        seen("Nothing here yet")
        lightAndDark { shot("memory-empty-\($0)-\(size)") }
        back()
        let field = app.searchFields["Search chats, files, About me"].firstMatch
        XCTAssert(field.waitForExistence(timeout: patience))
        write("zzqx", into: field)
        seen("Nothing found")
        lightAndDark { shot("search-none-\($0)-\(size)") }
    }

    private func many(_ size: String) {
        launch(size, "home18many")
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        tap("Files")
        seen("Lease for the flat")
        lightAndDark { shot("files-many-\($0)-\(size)") }
        back()
        tap("About me")
        let shoe = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Shoe size is 43'")).firstMatch
        lightAndDark { shot("memory-many-\($0)-\(size)") }
        // The page has the newest of a topic, and Show all has the rest.
        tap("Show all 5")
        for _ in 0..<6 where !shoe.waitForExistence(timeout: 2) { app.swipeUp(velocity: .slow) }
        XCTAssert(shoe.exists)
        lightAndDark { shot("memory-many-all-\($0)-\(size)") }
    }

    func testEmptyNormal() { empty("normal") }
    func testEmptyLargest() { empty("largest") }
    func testManyNormal() { many("normal") }
    func testManyLargest() { many("largest") }

    func testNormal() { tour("normal") }
    func testLargest() { tour("largest") }
}
