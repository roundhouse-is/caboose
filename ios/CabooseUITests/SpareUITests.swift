import XCTest

/// A computer that sleeps, and a second server that is asked about once and then answers.
final class SpareUITests: ScreenTest {
    private var studio: StandIn!

    /// Both are on this Mac, so the second one has another name for it: a server on the same computer is as far away as the first.
    private func start(_ size: String = "") throws {
        studio = try StandIn(.words("It is sunny, says the studio."), models: #"{"data":[{"id":"large-70b","modality":"text","supported_parameters":["tools"],"architecture":{"input_modalities":["text"]}}]}"#)
        server.on("/v1/models") { _ in .json(200, #"{"data":[{"id":"Qwen","owned_by":"lemonade","labels":["tool-calling","vision"],"downloaded":true}]}"#) }
        server.on("/v1/health") { _ in .json(200, #"{"all_models_loaded":[{"model_name":"Qwen","recipe_options":{"ctx_size":65536}}]}"#) }
        app.launchEnvironment["CABOOSE_CHAT_MODEL"] = "Qwen"
        open()
        openSettings(); tap("Server")
        tap("Add a server"); tap("Type an address")
        tapFirst(app.textFields["Server address"], until: app.keyboards.firstMatch)
        write(studio.url.replacingOccurrences(of: "127.0.0.1", with: "localhost"))
        tap("Connect"); seen("Connected"); tap("Continue")
        let name = app.textFields["Name"]
        tapFirst(name, until: app.keyboards.firstMatch)
        name.tap(withNumberOfTaps: 3, numberOfTouches: 1)
        name.typeText("Studio\n")
        tap("Add Studio")
        app.buttons["Done"].tap()
        app.buttons["New chat"].tap()
        server.sleep(true)
        say("How is the weather?")
        seen("Ask Studio while your computer is away?")
        keep(size + "question")
    }
    func testAnotherServerAnswersAfterAYes() throws {
        try start()
        XCTAssert(studio.chats.isEmpty)
        seen("Your chat then goes to large-70b on Studio, and that may cost money.")
        app.buttons["Ask Studio"].tap()
        seen("It is sunny, says the studio.")
        seen("Studio answers while your computer is away.")
        seen("large-70b on Studio")
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "placeholderValue == 'Message'")).firstMatch.waitForExistence(timeout: patience), "a message goes out now and does not wait")
        keep("answer")
        openSettings(); tap("Server")
        let row = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Ask Studio while your computer is away'")).firstMatch
        for _ in 0..<4 where !row.isHittable { app.swipeUp(velocity: .slow) }
        XCTAssertEqual(row.value as? String, "1")
        seen("Answers only while your computer is away")
        keep("settings")
    }
    func testWhoWaitsIsNotAskedAgainInTheLargestText() throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        try start("large ")
        tap("Wait for my computer")
        XCTAssert(app.buttons["Ask Studio"].waitForNonExistence(timeout: patience))
        seen("Lemonade is not answering.")
        keep("large waits")
        XCTAssert(studio.chats.isEmpty)
    }
    private func keep(_ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
}
