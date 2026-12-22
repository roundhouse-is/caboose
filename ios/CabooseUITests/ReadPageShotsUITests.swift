import XCTest

/// Pictures of the article read aloud in the chat and of a page that is only a form. Invented data.
final class ReadPageShotsUITests: ScreenTest {
    private static let listed = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
    private let harbour = "<html><head><title>Harbour news</title></head><body><main><h1>The new ferry</h1><p>The ferry to the island runs again from Monday. It carries forty people and their bikes, and the crossing takes twelve minutes. The old boat went to the museum in spring, where visitors can walk on its deck.</p></main></body></html>"
    private let signin = "<html><head><title>Sign in</title></head><body><main><div><h2>Welcome back</h2><p>Sign in to read the harbour letter.</p><form><input type=\"email\" placeholder=\"you@example.org\"><input type=\"password\"><button>Sign in</button></form></div></main></body></html>"

    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a)
    }

    private func launch(_ size: String) {
        XCUIDevice.shared.appearance = .light
        app.terminate()
        app.launchArguments = textSize(size)
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
    }

    private func player(_ size: String) {
        launch(size)
        server.models(Self.listed)
        server.on("/harbour") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(self.harbour.utf8)]) }
        server.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"article":{"noul":1},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        server.add(.words("Let me play it."), .words("Playing the article."))
        open()
        say("Read me \(server.url)/harbour")
        seen("Playing the article.")
        seen("Harbour news")
        let play = app.buttons["Play"].firstMatch, pause = app.buttons["Pause"].firstMatch
        XCTAssertTrue(play.waitForExistence(timeout: patience) || pause.exists, "the player is in the chat")
        if size == "largest" { app.swipeDown() }
        lightAndDark { look in ground(isDark: look == "dark"); shot("iphone-player-\(look)-\(size)") }
    }

    private func failed(_ size: String) {
        launch(size)
        server.models(Self.listed)
        server.on("/signin") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(self.signin.utf8)]) }
        server.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0},"article":{"noul":0},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        server.add(.call("web_fetch", #"{"url":"\#(server.url)/signin"}"#), .words("I could not read that page."))
        open()
        say("What does \(server.url)/signin say?")
        seen("Could not read this page. It needs a sign-in.")
        seen("Open in browser")
        if size == "largest" { app.swipeDown() }
        lightAndDark { look in ground(isDark: look == "dark"); shot("iphone-could-not-\(look)-\(size)") }
        if size == "largest" {
            let open = app.buttons["Open in browser"].firstMatch
            for _ in 0..<6 where !open.isHittable { app.swipeUp() }
            lightAndDark { look in ground(isDark: look == "dark"); shot("iphone-could-not-buttons-\(look)-\(size)") }
        }
    }

    func testPlayerNormal() { player("normal") }
    func testPlayerLargest() { player("largest") }
    func testFailedNormal() { failed("normal") }
    func testFailedLargest() { failed("largest") }
}
