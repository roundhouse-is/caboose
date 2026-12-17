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
        getStarted()
        tap("Yes, on my computer")
        tap("Ollama")
        seen("Expose Ollama to the network")
        let address = app.textFields["Address of the computer"]
        for _ in 0..<3 where !address.isHittable { app.swipeUp() }
        address.tap(); address.typeText(server.url.replacingOccurrences(of: "http://", with: "") + "\n")
        XCTAssert(app.textFields["Message"].waitForExistence(timeout: patience) || app.textViews["Message"].waitForExistence(timeout: patience))
        XCTAssertFalse(server.paths.contains("/v1/load"), "a look loads nothing")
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
        getStarted()
        tap("Yes, on my computer")
        let address = app.textFields["Address of the computer"]
        for _ in 0..<3 where !address.isHittable { app.swipeUp() }
        address.tap(); address.typeText("localhost:1\n")
        seen("That address means this iPhone")
        XCTAssertFalse(app.buttons["Continue"].exists)
    }
}

/// A computer that falls asleep in the middle of a chat and comes back.
final class WaitingUITests: ScreenTest {
    /// Lemonade with a loaded model.
    private func openAtHome() {
        server.on("/v1/models") { _ in .json(200, #"{"data":[{"id":"Qwen","owned_by":"lemonade","labels":["tool-calling"],"downloaded":true}]}"#) }
        server.on("/v1/health") { _ in .json(200, #"{"all_models_loaded":[{"model_name":"Qwen","recipe_options":{"ctx_size":65536}}]}"#) }
        app.launchEnvironment["CABOOSE_CHAT_MODEL"] = "Qwen"
        open()
    }
    func testAMessageWaitsForTheComputerAndGoesOutByItself() {
        server.add(.words("Good morning."), .words("It is sunny."), .words("Until tomorrow."))
        openAtHome()
        say("Hello"); seen("Good morning.")
        server.sleep(true)
        say("How is the wether?")
        seen("Your computer is not answering."); seen("Waiting")
        say("Good night")
        XCTAssertEqual(app.buttons.matching(identifier: "Edit").count, 2)
        app.buttons.matching(identifier: "Edit").firstMatch.tap()
        let box = app.textViews["Message that waits"].exists ? app.textViews["Message that waits"] : app.textFields["Message that waits"]
        XCTAssert(box.waitForExistence(timeout: patience))
        write(" Outside, I mean.")
        app.buttons["Save"].tap()
        seen("Outside, I mean.")
        server.sleep(false)
        app.buttons["Try again"].tap()
        seen("It is sunny."); seen("Until tomorrow.")
        XCTAssertFalse(app.buttons["Edit"].exists || app.staticTexts["Your computer is not answering."].exists)
        XCTAssertEqual(server.chats.count, 3)
    }
    /// The computer comes back while nobody touches the phone.
    func testItGoesOutWithoutATap() {
        server.add(.words("Here I am."))
        openAtHome()
        server.sleep(true)
        say("Anybody there?")
        seen("Your computer is not answering.")
        server.sleep(false)
        XCTAssert(app.staticTexts["Here I am."].waitForExistence(timeout: patience))
    }
}
