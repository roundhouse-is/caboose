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
    private func launch(_ size: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light"]
        app.launch()
    }
    private func connect() {
        getStarted()
        other("Type an address", until: app.textFields["Server address"])
        write(server.url, into: app.textFields["Server address"])
        app.buttons["Connect"].tap()
    }
    private func connected(_ size: String) {
        server.models(Self.models)
        server.on("/v1/chat/completions") { r in
            !r.body.contains(#""model":"llama-3.1-8b""#) ? .json(400, #"{"error":{"message":"no chat"}}"#) : .words("It answers.")
        }
        launch(size)
        connect()
        seen("Chats now use llama-3.1-8b.")
        if size == "largest" { app.swipeUp() }
        lightAndDark { shot("cards-\($0)-\(size)") }
    }
    private func trying(_ size: String) {
        server.models(Self.models)
        server.hold("/v1/chat/completions")
        defer { server.release("/v1/chat/completions") }
        launch(size)
        connect()
        seen("Trying each model")
        if size == "largest" { app.swipeUp() }
        seen("Trying each model, 1\u{00A0}of\u{00A0}3")
        lightAndDark { shot("cards-trying-\($0)-\(size)") }
    }
    private func noAnswer(_ size: String) {
        server.models(Self.models)
        server.on("/v1/chat/completions") { _ in .json(400, #"{"error":{"message":"no chat"}}"#) }
        launch(size)
        connect()
        seen("No model answered")
        seen("None of the 3 models answered.")
        for _ in 0..<8 where !(app.buttons["Try again"].exists && app.buttons["Try again"].isHittable) { app.swipeUp() }
        XCTAssert(app.buttons["Try again"].isHittable)
        lightAndDark { shot("cards-no-answer-\($0)-\(size)") }
    }
    func testNormal() { connected("normal") }
    func testLargest() { connected("largest") }
    func testTryingNormal() { trying("normal") }
    func testTryingLargest() { trying("largest") }
    func testNoAnswerNormal() { noAnswer("normal") }
    func testNoAnswerLargest() { noAnswer("largest") }
}
