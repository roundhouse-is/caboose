import XCTest

/// Research from the plus menu to the report, in the largest text. The stand-in is the search, the pages and the models.
final class ResearchUITests: ScreenTest {
    func testAPlanIsChangedStartedAndReported() throws {
        let url = server.url
        server.on("/search") { _ in
            let hits = (1...2).map { #"{"title":"Night trains \#($0)","url":"\#(url)/page\#($0)","content":""}"# }.joined(separator: ",")
            return .json(200, #"{"results":[\#(hits)]}"#)
        }
        for n in 1...2 { server.on("/page\(n)") { _ in .init(type: "text/html", pieces: [Data("<html><title>Night trains \(n)</title><body><p>Forty lines run in Europe.</p></body></html>".utf8)]) } }
        server.on("/v1/chat/completions") { r in
            if r.body.contains("too vague to research") { return .words(#"{"questions":["Which year is it about?"]}"#) }
            if r.body.contains("Plan a web research job") { return .words(#"{"sub_questions":["night trains europe","sleeper train prices","new night lines"],"sources":["railway news"],"expected":"What runs and what it costs."}"#) }
            return .words(r.body.contains("Read the page text") ? "- Forty lines run." : "Forty night lines run in Europe [1].")
        }
        app.launchEnvironment["CABOOSE_SEARCH"] = "searxng"; app.launchEnvironment["CABOOSE_SEARCH_URL"] = url
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        open()
        turnOn("Research a question")
        say("Night trains in Europe")
        seen("Which year is it about?")
        tap("Skip")
        seen("sleeper train prices")
        XCTAssertFalse(server.paths.contains { $0.hasPrefix("/search") }, "nothing is searched before the start")
        // The plan's lines are edited in place: an emptied line is left out when they are saved.
        tap("Edit lines")
        let line = app.descendants(matching: .any).matching(NSPredicate(format: "value == %@", "new night lines")).firstMatch
        XCTAssert(line.waitForExistence(timeout: patience), "the line is not in the editor")
        line.tap()
        line.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: "new night lines".count))
        tap("Save lines")
        XCTAssert(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "new night lines")).firstMatch.waitForNonExistence(timeout: patience))
        server.hold("/page2")
        tap("Start research")
        if question("Allow").waitForExistence(timeout: 2) { allow("Allow") }
        seen("1 of 2 sources read")
        XCTAssertEqual(server.paths.count { $0.hasPrefix("/search") }, 2)
        server.release("/page2")
        seen("Report ready. 2 sources")
        tap("Night trains in Europe, ")
        seen("Sources")
    }
}
