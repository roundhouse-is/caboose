import XCTest

/// The ways to a server that need no address, with a stand-in for the services behind them.
final class PowerUITests: ScreenTest {
    private let models = #"{"data":[{"id":"openrouter/auto","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},"supported_parameters":["tools"]},{"id":"a/draw","architecture":{"output_modalities":["image"]},"endpoints":["/api/v1/images"]}]}"#

    private func start() {
        app.launchEnvironment["CABOOSE_SERVICES"] = server.url
        app.launch()
        getStarted()
        seen("Do you have an AI server?".uppercased(), or: "Do you have an AI server?")
    }
    private func seen(_ a: String, or b: String) { XCTAssert(app.staticTexts[a].exists || app.staticTexts[b].waitForExistence(timeout: patience)) }
    private func openRouter() {
        server.on("/openrouter/v1/models") { [models] _ in .json(200, models) }
        server.on("/openrouter/v1/key") { _ in .json(200, #"{"data":{"limit":10,"limit_remaining":10,"is_free_tier":false}}"#) }
        server.on("/openrouter/v1/auth/keys") { _ in .json(200, #"{"key":"sk-or-stand-in"}"#) }
        // The page that says yes at once and goes back the way it was told.
        server.on("/auth") { r in
            let q = URLComponents(string: r.path)?.queryItems ?? []
            func value(_ k: String) -> String { q.first { $0.name == k }?.value ?? "" }
            return StandIn.Reply(code: 302, headers: ["Location": "\(value("callback_url"))?code=code12345&state=\(value("state"))"], pieces: [Data()])
        }
    }

    func testOpenRouterIsSignedInToAndSaysWhyItStops() {
        openRouter()
        server.on("/openrouter/v1/chat/completions") { r in
            !r.body.contains("And now?") ? .raw(#"data: {"model":"a/b","choices":[{"delta":{"content":"It is ready."},"finish_reason":"stop"}]}"# + "\n\n" + #"data: {"choices":[],"usage":{"prompt_tokens":3,"completion_tokens":1,"cost":0.0021}}"# + "\n\ndata: [DONE]\n\n")
                : .json(402, #"{"error":{"code":402,"message":"x","metadata":{"limit_source":"openrouter_key_limit","limit_usd":10}}}"#)
        }
        start()
        tap("No, or I am not sure")
        tap("Agree and go to OpenRouter")
        allowTheBrowser()
        seen("Caboose uses OpenRouter.")
        seen("OpenRouter stops Caboose at $10.")
        tap("Send a first message")
        say("Are you there?")
        seen("It is ready.")
        seen("a/b · $0.0021")
        say("And now?")
        seen("Caboose reached its limit")
        seen("OpenRouter stops Caboose at $10.")
        tap("Use another server")
        seen("The one you have stays until the new one works.")
        app.buttons["Cancel"].tap()
        XCTAssert(app.buttons["Try again"].waitForExistence(timeout: patience))
    }
    private func keyForOpenRouter() {
        openRouter()
        start()
        tap("No, or I am not sure")
        tap("I have a key")
        seen("Copy a key from openrouter.ai, under Keys.")
        seen("Your saved chats, your memory and the key stay on this iPhone.")
        let key = app.secureTextFields["Key"]
        key.tap(); key.typeText("sk-or-stand-in-0123456789\n")
        seen("The key works")
        tap("Continue")
        seen("Caboose uses OpenRouter.")
    }
    func testAKeyThatIsThereIsEnough() {
        keyForOpenRouter()
        XCTAssertFalse(server.paths.contains("/openrouter/v1/auth/keys"))
    }
    func testClosingTheSignInPageChangesNothing() {
        openRouter()
        server.on("/auth") { _ in StandIn.Reply(type: "text/html", pieces: [Data("<h1>Agree?</h1>".utf8)]) }
        start()
        tap("No, or I am not sure")
        tap("Agree and go to OpenRouter")
        allowTheBrowser()
        let close = app.buttons.matching(NSPredicate(format: "label IN {'Cancel', 'Close'}")).firstMatch
        XCTAssert(close.waitForExistence(timeout: patience))
        close.tap()
        seen("Nothing was changed.")
        XCTAssert(app.buttons["It does not come back"].exists)
    }
    func testAPlanIsAddedWithItsKey() {
        server.on("/mammouth/v1/models") { r in r.headers["authorization"] == "Bearer good-key-0123456789" ? .json(200, #"{"data":[{"id":"mammouth-recommended"},{"id":"other"}]}"#) : .json(401, "{}") }
        start()
        tap("I have an AI plan already")
        tap("Mammouth")
        tap("Agree and go on")
        seen("In your browser, open mammouth.ai")
        let key = app.secureTextFields["Key"]
        key.tap(); key.typeText("bad-key-0123456789\n")
        seen("Mammouth refused this key")
        key.tap(); key.typeText("good-key-0123456789\n")
        seen("It opens 2 models.")
        tap("Continue")
        seen("Caboose uses Mammouth.")
        seen("Not from this server.")
    }
    func testTheExampleNeedsNoServer() {
        start()
        tap("See an example")
        seen("The words are fixed")
        tap("Not now")
        seen("I did not set the timer, because you said no.")
        XCTAssertEqual(server.paths, [])
        tap("Connect Caboose")
        XCTAssert(app.buttons["I have an AI plan already, Mammouth, Mistral, Gemini and others."].waitForExistence(timeout: patience))
    }
}
