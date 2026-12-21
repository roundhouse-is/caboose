import XCTest

/// Adding a server that wants a sign-in, using its tool in a chat, and signing in again when that has ended.
final class ConnectionUITests: ScreenTest {
    func testAServerIsAddedUsedAndSignedInToAgain() throws {
        let home = try ToolServer(on: server)
        home.tools = [#"{"name":"lights_set","title":"Set the lights","description":"Turns lights on or off.","inputSchema":{"type":"object","properties":{"room":{"type":"string"}}}}"#,
                      #"{"name":"delete_scene","description":"Deletes a scene.","annotations":{"destructiveHint":true}}"#]
        home.takes = []
        server.add(.call("home__lights_set", #"{"room":"Hall"}"#), .words("The light is on."), .call("home__lights_set", #"{"room":"Attic"}"#), .words("Please sign in again."), .call("home__lights_set", #"{"room":"Attic"}"#), .words("The attic is lit."))
        open()
        openSettings()
        tap("Connections")
        tap("Add a service")
        write(home.url, into: app.textFields["Address"])
        // The suggestions above put the Name field under the keyboard.
        let nameField = app.textFields["Name"]
        for _ in 0..<4 where !nameField.isHittable { app.collectionViews.firstMatch.swipeUp(velocity: .slow) }
        write("Home", into: nameField)
        app.buttons["Add"].tap()
        tap("Continue to sign in")
        allowTheBrowser()
        seen("2 tools")
        let homeRow = button("Home")
        if !(homeRow.exists && homeRow.isHittable) { app.swipeDown() }
        tap("Home")
        seen("Ready, 2 tools")
        XCTAssert(app.navigationBars["Home"].waitForExistence(timeout: patience))
        seen("Changes data")
        XCTAssert(app.buttons["Sign out"].exists)
        app.buttons["BackButton"].firstMatch.tap()
        tap("Home"); XCTAssert(app.buttons["Sign out"].waitForExistence(timeout: patience), "the row of a service opens it")
        app.buttons["BackButton"].firstMatch.tap()
        app.buttons["Done"].tap()
        app.buttons["New chat"].tap()

        say("Light in the hall")
        seen("Set the lights on Home")
        seen("Room: Hall")
        app.buttons["Allow once"].tap()
        seen("The light is on.")

        home.takes = []
        home.grants = [.json(400, #"{"error":"invalid_grant"}"#)]
        say("And the attic")
        app.buttons["Allow once"].tap()
        seen("Sign-in expired for Home.")
        seen("Please sign in again.")
        app.buttons["Sign in again"].tap()
        allowTheBrowser()
        // The button stays until the page of the system has closed and the token is there. A slow machine took 17 s for the page alone.
        XCTAssert(app.buttons["Sign in again"].waitForNonExistence(timeout: patience))
        say("Try again")
        app.buttons["Allow once"].tap()
        seen("The attic is lit.")
    }
}
