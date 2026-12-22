import XCTest

/// Pictures of the article read aloud in the chat, of a failed read_out card, of Make it again after the page now fails, and of the approval card naming two tools. Invented data.
final class ReadPageShotsUITests: ScreenTest {
    private static let listed = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
    private let harbour = "<html><head><title>Harbour news</title></head><body><main><h1>The new ferry</h1><p>The ferry to the island runs again from Monday. It carries forty people and their bikes, and the crossing takes twelve minutes. The old boat went to the museum in spring, where visitors can walk on its deck.</p></main></body></html>"
    private let menu = "<html><head><title>Harbour menu</title></head><body><main><p>Home About Contact News Shop</p></main></body></html>"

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
        server.on("/menu") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(self.menu.utf8)]) }
        server.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0},"article":{"noul":0},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        server.add(.call("read_out", #"{"source":"\#(server.url)/menu"}"#), .words("I could not read that page."))
        open()
        say("Read me \(server.url)/menu")
        seen("The page had words, but they did not look like its main content.")
        seen("Open in browser")
        if size == "largest" { app.swipeDown() }
        lightAndDark { look in ground(isDark: look == "dark"); shot("iphone-could-not-\(look)-\(size)") }
        if size == "largest" {
            let open = app.buttons["Open in browser"].firstMatch
            for _ in 0..<6 where !open.isHittable { app.swipeUp() }
            lightAndDark { look in ground(isDark: look == "dark"); shot("iphone-could-not-buttons-\(look)-\(size)") }
        }
    }

    private func makeAgain(_ size: String) {
        XCUIDevice.shared.appearance = .light
        app.terminate()
        app.launchArguments = textSize(size)
        server.models(Self.listed)
        server.on("/harbour") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(self.menu.utf8)]) }
        server.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"article":{"noul":0},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_PAGES"] = "again"
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchEnvironment["CABOOSE_SERVER_KEY"] = ""
        app.launch()
        seen("Make it again")
        tap("Make it again")
        seen("The page had words, but they did not look like its main content.")
        if size == "largest" { app.swipeUp() }
        lightAndDark { look in ground(isDark: look == "dark"); shot("iphone-make-again-\(look)-\(size)") }
    }

    private func always(_ size: String) {
        XCUIDevice.shared.appearance = .light
        app.terminate()
        app.launchArguments = textSize(size)
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_SELFHELP"] = "always"
        app.launch()
        let label = "Always for Read out a page or file and Read a web page"
        seen(label)
        let always = app.buttons[label].firstMatch
        XCTAssertTrue(always.waitForExistence(timeout: patience), "the Two tools Always label is on the card")
        XCTAssertTrue(always.isHittable, "Two tools Always is in reach")
        lightAndDark { look in ground(isDark: look == "dark"); shot("iphone-always-two-tools-\(look)-\(size)") }
    }

    func testPlayerNormal() { player("normal") }
    func testPlayerLargest() { player("largest") }
    func testFailedNormal() { failed("normal") }
    func testFailedLargest() { failed("largest") }
    func testMakeAgainNormal() { makeAgain("normal") }
    func testMakeAgainLargest() { makeAgain("largest") }
    func testAlwaysNormal() { always("normal") }
    func testAlwaysLargest() { always("largest") }
}
