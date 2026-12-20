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

    private func tour(_ theme: String, _ size: String) {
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
        if size == "largest" {
            let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72))
            let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.40))
            for _ in 0..<5 {
                let card = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Connected, 2 models")).firstMatch
                if card.exists && card.frame.minY >= 110 && card.frame.minY <= 240 { break }
                from.press(forDuration: 0.05, thenDragTo: to)
            }
        }
        shot("setup-found-\(theme)-\(size)")
    }

    func testLightNormal() { tour("light", "normal") }
    func testDarkNormal() { tour("dark", "normal") }
    func testLightLargest() { tour("light", "largest") }
    func testDarkLargest() { tour("dark", "largest") }
}
