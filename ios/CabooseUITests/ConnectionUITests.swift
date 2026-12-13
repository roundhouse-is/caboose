import XCTest

/// Adding a server that wants a sign-in, using its tool in a chat, and signing in again when that has ended.
final class ConnectionUITests: ScreenTest {
    /// The system asks before it shows the page. The stand-in says yes on that page at once.
    private func allowTheBrowser() {
        let go = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Continue"].firstMatch
        XCTAssert(go.waitForExistence(timeout: 15))
        go.tap()
    }

    func testAServerIsAddedUsedAndSignedInToAgain() throws {
        let home = try ToolServer(on: server)
        home.tools = [#"{"name":"lights_set","title":"Set the lights","description":"Turns lights on or off.","inputSchema":{"type":"object","properties":{"room":{"type":"string"}}}}"#,
                      #"{"name":"delete_scene","description":"Deletes a scene.","annotations":{"destructiveHint":true}}"#]
        home.takes = []
        server.add(.call("home__lights_set", #"{"room":"Hall"}"#), .words("The light is on."), .call("home__lights_set", #"{"room":"Attic"}"#), .words("Please sign in again."), .call("home__lights_set", #"{"room":"Attic"}"#), .words("The attic is lit."))
        open()
        openSettings()
        tap("Connections")
        tap("Add a server")
        app.textFields["Address"].tap(); app.textFields["Address"].typeText(home.url)
        app.textFields["Name"].tap(); app.textFields["Name"].typeText("Home")
        app.buttons["Add"].tap()
        tap("Continue to sign in")
        allowTheBrowser()
        seen("Ready, 2 tools")
        XCTAssert(app.navigationBars["Home"].waitForExistence(timeout: 5))
        seen("Changes data")
        XCTAssert(app.buttons["Sign out"].exists)
        app.buttons["BackButton"].firstMatch.tap()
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
        XCTAssert(app.buttons["Sign in again"].waitForNonExistence(timeout: 15))
        say("Try again")
        app.buttons["Allow once"].tap()
        seen("The attic is lit.")
    }
}
