import XCTest

/// Pictures of Chats, its one search, Memory and Files, light and dark, normal and largest text.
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

    private func launch(_ theme: String, _ size: String, _ seed: String = "home18") {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        server.models(#"{"object":"list","data":[{"id":"small-9b","object":"model","modality":"text","supported_parameters":["tools"]},{"id":"speaks","object":"model","modality":"speech"}]}"#)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": theme, "CABOOSE_SEED_SHELL": seed, "CABOOSE_SERVER_URL": server.url]
        app.launch()
    }

    private func back() {
        let b = app.buttons["BackButton"].firstMatch
        if b.exists && b.isHittable { b.tap() } else { app.navigationBars.buttons.firstMatch.tap() }
    }

    private func tour(_ theme: String, _ size: String) {
        launch(theme, size)
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        shot("chats-\(theme)-\(size)")
        tap("Files")
        seen("Boiler service report")
        shot("files-\(theme)-\(size)")
        back()
        tap("Memory")
        seen("Remembered")
        seen("The boiler service is each autumn")
        shot("memory-\(theme)-\(size)")
        back()
        let field = app.searchFields["Search chats, files, memory"].firstMatch
        XCTAssert(field.waitForExistence(timeout: patience))
        write("boiler", into: field)
        seen("Chats · 1")
        if size == "normal" { seen("Files · 1"); seen("Memory · 1") }
        if size == "largest" {
            // The keyboard would cover the sections, so it goes down first.
            let key = app.keyboards.buttons["Search"]
            if key.exists { key.tap() }
        }
        shot("search-\(theme)-\(size)")
        if size == "largest" {
            let memory = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Memory · 1'")).firstMatch
            for _ in 0..<8 where !memory.exists { app.swipeUp() }
            XCTAssert(memory.exists)
            shot("search-more-\(theme)-\(size)")
        }
    }

    private func empty(_ theme: String, _ size: String) {
        launch(theme, size, "home18empty")
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        tap("Files")
        seen("Nothing")
        shot("files-empty-\(theme)-\(size)")
        back()
        tap("Memory")
        seen("Nothing remembered yet")
        shot("memory-empty-\(theme)-\(size)")
        back()
        let field = app.searchFields["Search chats, files, memory"].firstMatch
        XCTAssert(field.waitForExistence(timeout: patience))
        write("zzqx", into: field)
        seen("Nothing found")
        shot("search-none-\(theme)-\(size)")
    }

    private func many(_ theme: String, _ size: String) {
        launch(theme, size, "home18many")
        XCTAssert(app.staticTexts["chats-title"].waitForExistence(timeout: patience))
        tap("Files")
        seen("Lease for the flat")
        shot("files-many-\(theme)-\(size)")
        back()
        tap("Memory")
        let shoe = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Shoe size is 43'")).firstMatch
        for _ in 0..<6 where !shoe.exists { app.swipeUp() }
        XCTAssert(shoe.exists)
        for _ in 0..<6 { app.swipeDown() }
        shot("memory-many-\(theme)-\(size)")
    }

    func testEmptyLightNormal() { empty("light", "normal") }
    func testEmptyDarkNormal() { empty("dark", "normal") }
    func testEmptyLightLargest() { empty("light", "largest") }
    func testEmptyDarkLargest() { empty("dark", "largest") }
    func testManyLightNormal() { many("light", "normal") }
    func testManyDarkLargest() { many("dark", "largest") }

    func testLightNormal() { tour("light", "normal") }
    func testDarkNormal() { tour("dark", "normal") }
    func testLightLargest() { tour("light", "largest") }
    func testDarkLargest() { tour("dark", "largest") }
}
