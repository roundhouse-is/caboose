import XCTest

/// Pictures of the names-only probe card: trying, connected and no answer, light and dark, normal and largest text.
final class Slice12ShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "slice12-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }
    private static let models = #"{"data":[{"id":"granite-3-2b"},{"id":"qwen-2.5-3b"},{"id":"llama-3.1-8b"}]}"#
    private func launch(_ theme: String, _ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": theme]
        app.launch()
    }
    private func connect() {
        getStarted()
        other("Type an address", until: app.textFields["Server address"])
        write(server.url, into: app.textFields["Server address"])
        app.buttons["Connect"].tap()
    }
    private func connected(_ theme: String, _ size: String) {
        server.models(Self.models)
        server.on("/v1/chat/completions") { r in
            !r.body.contains(#""model":"llama-3.1-8b""#) ? .json(400, #"{"error":{"message":"no chat"}}"#) : .words("It answers.")
        }
        launch(theme, size)
        connect()
        seen("Chats now use llama-3.1-8b.")
        if size == "largest" { app.swipeUp() }
        shot("cards-\(theme)-\(size)")
    }
    private func trying(_ theme: String, _ size: String) {
        server.models(Self.models)
        server.hold("/v1/chat/completions")
        defer { server.release("/v1/chat/completions") }
        launch(theme, size)
        connect()
        seen("Trying each model")
        if size == "largest" { app.swipeUp() }
        seen("Trying each model, 1\u{00A0}of\u{00A0}3")
        shot("cards-trying-\(theme)-\(size)")
    }
    private func noAnswer(_ theme: String, _ size: String) {
        server.models(Self.models)
        server.on("/v1/chat/completions") { _ in .json(400, #"{"error":{"message":"no chat"}}"#) }
        launch(theme, size)
        connect()
        seen("No model answered")
        seen("None of the 3 models answered.")
        for _ in 0..<8 where !(app.buttons["Try again"].exists && app.buttons["Try again"].isHittable) { app.swipeUp() }
        XCTAssert(app.buttons["Try again"].isHittable)
        shot("cards-no-answer-\(theme)-\(size)")
    }
    func testLightNormal() { connected("light", "normal") }
    func testDarkNormal() { connected("dark", "normal") }
    func testLightLargest() { connected("light", "largest") }
    func testDarkLargest() { connected("dark", "largest") }
    func testTryingLightNormal() { trying("light", "normal") }
    func testTryingDarkNormal() { trying("dark", "normal") }
    func testTryingLightLargest() { trying("light", "largest") }
    func testTryingDarkLargest() { trying("dark", "largest") }
    func testNoAnswerLightNormal() { noAnswer("light", "normal") }
    func testNoAnswerDarkNormal() { noAnswer("dark", "normal") }
    func testNoAnswerLightLargest() { noAnswer("light", "largest") }
    func testNoAnswerDarkLargest() { noAnswer("dark", "largest") }
}
