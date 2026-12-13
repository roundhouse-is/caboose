import XCTest

/// A computer at home that runs Lemonade, with a stand-in for it. The model is not loaded yet, and gets little room.
final class HomeUITests: ScreenTest {
    func testAComputerIsFoundAndItsModelStarted() {
        server.on("/v1/models") { _ in .json(200, #"{"data":[{"id":"Qwen","owned_by":"lemonade","labels":["tool-calling"],"max_context_window":262144,"downloaded":true}]}"#) }
        let up = NSLock()
        nonisolated(unsafe) var loaded = false
        server.on("/v1/load") { _ in up.withLock { loaded = true }; return .json(200, #"{"status":"success"}"#) }
        server.on("/v1/health") { _ in .json(200, up.withLock { loaded } ? #"{"all_models_loaded":[{"model_name":"Qwen","recipe_options":{"ctx_size":4096}}]}"# : #"{"all_models_loaded":[]}"#) }
        server.on("/v1/chat/completions") { _ in .words("I am awake.") }
        server.hold("/v1/load")
        app.launch()
        app.buttons["Get started"].tap()
        tap("My own computer")
        tap("Ollama")
        seen("Expose Ollama to the network")
        let address = app.textFields["Address of the computer"]
        for _ in 0..<3 where !address.isHittable { app.swipeUp() }
        address.tap(); address.typeText(server.url.replacingOccurrences(of: "http://", with: "") + "\n")
        seen("Found Lemonade at 127.0.0.1")
        XCTAssertFalse(server.paths.contains("/v1/load"), "a look loads nothing")
        tap("Continue")
        tap("Send a first message")
        say("Are you there?")
        seen("Your computer is starting the model. This can take a minute.")
        server.release("/v1/load")
        seen("I am awake.")
        seen("Your computer gives this model little room for long chats.")
        tap("What to do")
        seen("lemonade load Qwen --ctx-size 32768 --save-options")
    }
    func testANameForTheIPhoneIsExplained() {
        app.launch()
        app.buttons["Get started"].tap()
        tap("My own computer")
        let address = app.textFields["Address of the computer"]
        for _ in 0..<3 where !address.isHittable { app.swipeUp() }
        address.tap(); address.typeText("localhost:1\n")
        seen("That address means this iPhone")
        XCTAssertFalse(app.buttons["Continue"].exists)
    }
}
