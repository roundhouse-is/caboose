import XCTest

/// Pictures of the setup found card for a chat-only server, light and dark, normal and largest text.
final class VoiceWordsShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "voice-words-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private static let models = #"{"object":"list","data":[{"id":"qwen-2.5-7b","object":"model","modality":"text"},{"id":"llama-3.1-8b","object":"model","modality":"text"}]}"#

    private func openSetupFound(_ theme: String, _ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": theme]
        server.models(Self.models)
        app.launch()
        getStarted()
        other("Type an address", until: app.textFields["Server address"])
        write(server.url, into: app.textFields["Server address"])
        app.buttons["Connect"].firstMatch.tap()
        seen("Connected, 2 models")
        seen("Lists: chat.")
        seen("Does not list: images.")
    }

    private func scrollToShow(_ target: XCUIElement, above bottom: XCUIElement) {
        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72))
        let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45))
        for _ in 0..<6 {
            if target.exists && bottom.exists && target.frame.maxY <= bottom.frame.minY - 16 { break }
            from.press(forDuration: 0.05, thenDragTo: to)
        }
    }

    private func tour(_ theme: String, _ size: String) {
        openSetupFound(theme, size)
        let picker = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Pick a model")).firstMatch
        let help = app.buttons["Where do I find these?"].firstMatch
        let cont = app.buttons["Continue"].firstMatch
        if size == "largest" {
            scrollToShow(help, above: cont)
        }
        XCTAssertTrue(picker.exists, "Pick a model picker missing")
        XCTAssertTrue(help.exists, "Where do I find these? link missing")
        XCTAssertTrue(cont.exists, "Continue button missing")
        XCTAssertLessThanOrEqual(picker.frame.maxY, cont.frame.minY - 16, "Pick a model picker clipped behind Continue")
        XCTAssertGreaterThanOrEqual(picker.frame.minY, 100, "Pick a model picker clipped at top")
        XCTAssertLessThanOrEqual(help.frame.maxY, cont.frame.minY - 16, "Where do I find these? link clipped behind Continue")
        shot("setup-found-\(theme)-\(size)")
    }

    func testLightNormal() { tour("light", "normal") }
    func testDarkNormal() { tour("dark", "normal") }
    func testLightLargest() { tour("light", "largest") }
    func testDarkLargest() { tour("dark", "largest") }

    func testHelpLinkGrowsAtLargestText() {
        openSetupFound("light", "normal")
        let normalHelp = app.buttons["Where do I find these?"].firstMatch
        XCTAssertTrue(normalHelp.exists, "Where do I find these? link missing at normal text")
        let normalHeight = normalHelp.frame.height

        openSetupFound("light", "largest")
        let largestHelp = app.buttons["Where do I find these?"].firstMatch
        let cont = app.buttons["Continue"].firstMatch
        scrollToShow(largestHelp, above: cont)
        XCTAssertTrue(largestHelp.exists, "Where do I find these? link missing at largest text")
        let largestHeight = largestHelp.frame.height

        XCTAssertGreaterThan(
            largestHeight,
            normalHeight,
            "Where do I find these? height did not grow at largest text: normal=\(normalHeight) largest=\(largestHeight)"
        )
    }
}
