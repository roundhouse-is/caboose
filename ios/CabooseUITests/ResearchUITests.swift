import XCTest

/// Research from the plus menu to the report, in the largest text. The stand-in is the search, the pages and the models.
final class ResearchUITests: ScreenTest {
    func testAPlanIsChangedStartedAndReported() throws {
        let url = server.url
        server.on("/search") { _ in
            let hits = (1...2).map { #"{"title":"Night trains \#($0)","url":"\#(url)/page\#($0)","content":""}"# }.joined(separator: ",")
            return .json(200, #"{"results":[\#(hits)]}"#)
        }
        let facts = ["Forty lines run in Europe.", "A bed costs 79 euros on most lines."]
        for (n, fact) in facts.enumerated() { server.on("/page\(n + 1)") { _ in .init(type: "text/html", pieces: [Data("<html><title>Night trains \(n + 1)</title><body><p>\(fact)</p></body></html>".utf8)]) } }
        server.on("/v1/chat/completions") { r in
            if r.body.contains("too vague to research") { return .words(#"{"questions":["Which year is it about?"]}"#) }
            if r.body.contains("Plan a web research job") { return .words(#"{"sub_questions":["night trains europe","sleeper train prices","new night lines"],"sources":["railway news"],"expected":"What runs and what it costs."}"#) }
            // Each page gives one claim with its words, and the report cites both.
            if r.body.contains("Read the page text") {
                return .words(facts.first { r.body.contains($0) }.map { #"{"source_kind":"press","claims":[{"claim":"\#($0)","quote":"\#($0)","kind":"fact"}]}"# } ?? #"{"source_kind":"press","claims":[]}"#)
            }
            if r.body.contains("You answer one question about a text") { return .words("yes") }
            if r.body.contains("Write a grounded research report") { return .words(#"{"title":"Night trains in Europe","confidence":"clear","verdict":"Forty lines run in Europe [C1]. A bed costs 79 euros on most lines [C2].","sections":[]}"#) }
            return .words("{}")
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
        // A tap in the middle of the line leaves the cursor before its first word, where there is nothing to take out.
        line.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        line.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: "new night lines".count))
        tap("Save lines")
        XCTAssert(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "new night lines")).firstMatch.waitForNonExistence(timeout: patience))
        server.hold("/page2")
        tap("Start research")
        if question("Allow").waitForExistence(timeout: 2) { allow("Allow") }
        // Each line of the plan says what it reads now.
        seen("Reading 127.0.0.1")
        server.release("/page2")
        seen("2 checked claims · 2 sources")
        // Both lines that are left were searched, and the one that was emptied was not, now that all searches are over.
        let searches = server.paths.filter { $0.hasPrefix("/search") }
        XCTAssert(["europe", "sleeper"].allSatisfy { w in searches.contains { $0.contains(w) } } && !searches.contains { $0.contains("new") }, "the searches: \(searches)")
        tap("Night trains in Europe, ")
        // The sources stand at the end, and the page makes its lines only when it gets there.
        let sources = app.staticTexts["Sources"].firstMatch
        for _ in 0..<16 where !(sources.exists && sources.isHittable) { app.swipeUp() }
        XCTAssert(sources.isHittable, "Sources is not on the screen")
    }
}
