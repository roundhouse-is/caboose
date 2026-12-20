import XCTest

/// A second server that draws, from the first look at it until it is removed again.
final class ServersUITests: ScreenTest {
    private var studio: StandIn!

    private func start(_ size: String = "") throws {
        studio = try StandIn(models: #"{"data":[{"id":"draw","modality":"image_generation"},{"id":"big-70b","modality":"text"}]}"#)
        studio.on("/v1/images/generations") { _ in .json(200, #"{"data":[{"b64_json":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="}]}"#) }
        open()
        openSettings(); tap("Server")
        add(size)
    }
    private func add(_ size: String = "") {
        tap("Add a server")
        keep(size + "cards")
        tap("Type an address")
        tapFirst(app.textFields["Server address"], until: app.keyboards.firstMatch)
        write(studio.url)
        tap("Connect")
        seen("Connected")
    }
    private func name(_ text: String) {
        let field = app.textFields["Name"]
        XCTAssert(field.waitForExistence(timeout: patience))
        tapFirst(field, until: app.keyboards.firstMatch)
        // Three taps pick all of the name that is there.
        field.tap(withNumberOfTaps: 3, numberOfTouches: 1)
        field.typeText(text + "\n")
        XCTAssertEqual(field.value as? String, text)
    }
    private func back() { app.navigationBars["Image model"].buttons.firstMatch.tap() }

    func testASecondServerDrawsAndGoesAgain() throws {
        try start()
        tap("Continue")
        name("Studio")
        seen("Now: image on 127.0.0.1")
        tap("Images")
        XCTAssert(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Images' AND selected == true")).firstMatch.waitForExistence(timeout: patience))
        keep("jobs")
        tap("Add Studio")
        seen("Connected, 2 models")
        keep("settings")

        // The picture goes to the new one, and the chat does not.
        app.buttons["Done"].tap()
        app.buttons["New chat"].tap()
        turnOn("Make a picture")
        say("A signal box")
        XCTAssert(app.buttons["Draw again"].waitForExistence(timeout: patience))
        XCTAssert(studio.paths.contains("/v1/images/generations") && !server.paths.contains("/v1/images/generations") && studio.chats.isEmpty)

        openSettings(); tap("Server")
        tap("Image model")
        seen("Same server")
        keep("job")
        back()
        tap("Studio")
        seen("It is used without a key.")
        keep("server")
        tap("Remove this server")
        seen("Moves to image on 127.0.0.1")
        keep("remove")
        app.buttons["Remove Studio"].firstMatch.tap()
        XCTAssert(button("Sign out").waitForExistence(timeout: patience) || { app.swipeUp(); return button("Sign out").exists }())
        XCTAssertFalse(button("Studio").exists)
    }
    /// In the largest text every row can be read and reached.
    func testAServerIsAddedInTheLargestText() throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        try start("large ")
        tap("Continue")
        name("Studio")
        keep("large jobs")
        // The middle of the row is under the button until the page has moved.
        app.swipeUp()
        tap("Images")
        tap("Add Studio")
        tap("Image model")
        seen("Same server")
        keep("large job")
        back()
        // The list comes back where it was left, below the servers.
        for _ in 0..<5 where !button("Studio").isHittable { app.swipeDown(velocity: .slow) }
        tap("Studio")
        seen("Connected, 2 models")
        keep("large server")
        tap("Remove this server")
        seen("Moves to image on 127.0.0.1")
        keep("large remove")
    }
    private func keep(_ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
}
