import XCTest

/// A page that the person wants to hear: the app reads it itself, plays it at once and keeps it as a card. See docs/design/read-to-me.md.
final class ReadOutUITests: ScreenTest {
    private static let page = """
    <html><head><title>Night trains</title></head><body>
    <nav><a href="/">Home</a> <a href="/menu">Timetable menu</a></nav>
    <main><h1>Night trains</h1>
    <p>The night train leaves at ten from platform four. It reaches the coast before the shops open.</p>
    <p>Bring a warm jacket, because the carriages are cold after midnight and the heating only starts at the border. The dining car closes at eleven, so eat before you board or bring something along.</p>
    <p>Tickets can be changed until the day before.</p></main>
    <footer>Copyright of the railway</footer></body></html>
    """

    func testAPageIsReadOutIntoACard() { readsOut("ios-card") }
    func testTheCardIsReadInTheLargestText() {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        readsOut("ios-card-large")
    }

    private func readsOut(_ name: String) {
        let speech = "/v1/audio/speech", s = server!, html = Self.page
        server.on("/page") { _ in StandIn.Reply(type: "text/html", pieces: [Data(html.utf8)]) }
        // The first part plays, and the rest waits, so the card is seen while it is still made.
        server.on(speech) { _ in s.hold(speech); return StandIn.Reply(type: "audio/pcm", pieces: [Data(count: 96_000)]) }
        server.add(.call("read_out", #"{"source":"\#(server.url)/page"}"#), .words("It plays now."))
        open()
        say("Can you read this page out to me please")
        seen("It plays now.")
        seen("Making audio")
        XCTAssert(app.buttons["Pause"].waitForExistence(timeout: patience), "it plays at once")
        // A file that still grows is not shared: Share comes once it is whole, as the m4a.
        XCTAssert(!app.buttons["Share"].exists && app.staticTexts["Night trains"].exists)
        shot(name)
        let told = server.chats.last?.body ?? ""
        XCTAssert(told.contains(#"Playing to the user now: \"Night trains\""#), told)
        server.on(speech) { _ in StandIn.Reply(type: "audio/pcm", pieces: [Data(count: 24_000)]) }
        server.release(speech)
        let done = app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Making audio'")).firstMatch
        XCTAssert(done.waitForNonExistence(timeout: patience), "it is made to the end")
        XCTAssert(app.buttons["Share"].waitForExistence(timeout: patience), "it is shared once it is whole")
        let said = server.requests.filter { $0.path == speech }.map(StandIn.input).joined(separator: " ")
        XCTAssert(said.contains("Tickets can be changed until the day before.") && said.contains("platform four"), said)
        XCTAssertFalse(said.contains("Timetable menu") || said.contains("Copyright"), "only the main part of the page: \(said)")
    }

    private func shot(_ name: String) { let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
}
