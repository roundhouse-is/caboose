import XCTest

/// From a sentence in a chat to the page of a folder, with the claim of folders.json and a stand-in for the mailbox.
final class FolderUITests: ScreenTest {
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    private var mail: MailStandIn!

    /// One mail of the claim: as it lies in the mailbox, and what a model says about it.
    nonisolated private struct Case: @unchecked Sendable {
        let subject: String, day: String, raw: String, sort: [String: Any], entries: [[String: Any]]
        init(_ m: [String: Any]) {
            func s(_ k: String) -> String { m[k] as? String ?? "" }
            let at = ISO8601DateFormatter().date(from: s("date"))!
            func written(_ format: String) -> String { let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = format; return f.string(from: at) }
            subject = s("subject"); day = written("EEEE d MMMM yyyy")
            let check = s("auth").isEmpty ? "" : "Authentication-Results: mx.example; dmarc=\(s("auth"))\n", list = m["newsletter"] as? Bool == true ? "List-Id: <offers>\n" : ""
            raw = "\(check)\(list)From: \(s("name")) <\(s("from"))>\nTo: alex@gmail.com\nSubject: \(subject)\nMessage-ID: \(s("messageId"))\nReferences: \(s("references"))\nDate: \(written("EEE, d MMM yyyy HH:mm:ss Z"))\nContent-Type: text/plain; charset=utf-8\n\n\(s("text"))\n"
            sort = m["sort"] as? [String: Any] ?? [:]; entries = m["entries"] as? [[String: Any]] ?? []
        }
    }
    /// Answers each request of a folder as a model would that reads well, and the chat with the tool.
    nonisolated private static func reply(_ r: StandIn.Request, _ all: [Case]) -> StandIn.Reply {
        func json(_ o: Any) -> String { String(decoding: (try? JSONSerialization.data(withJSONObject: o)) ?? Data(), as: UTF8.self) }
        if r.body.contains("You tell a person where") { return .words("The screen is late. Your laptop should be ready on Monday 11 January.") }
        let shown = r.body.components(separatedBy: "<email_data").dropFirst().compactMap { p in all.first { p.contains("subject: \($0.subject)\\n") && p.contains("date: \($0.day)\\n") } }
        func each(_ f: (Case) -> [[String: Any]]) -> [[String: Any]] { shown.enumerated().flatMap { i, c in f(c).map { $0.merging(["mail": "\(i + 1)"]) { a, _ in a } } } }
        if r.body.contains("You look through what a search found") { return .words(json(["mails": each { [$0.sort] }]), chunk: 400) }
        if r.body.contains("You read mails for a folder") { return .words(json(["entries": each(\.entries)]), chunk: 400) }
        return r.body.contains(#""role":"tool""#) ? .words("I found the mails about it. Look at the card.") : .call("folder", #"{"name":"Laptop repair","search":"laptop, repair"}"#)
    }

    private func start() throws {
        let at = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "folders", withExtension: "json")), doc = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: at)) as? [String: Any])
        // With the mail that asks for money to another site, which comes last.
        let all = (try XCTUnwrap(doc["mails"] as? [[String: Any]]) + (doc["later"] as? [[String: Any]] ?? []).prefix(1)).map(Case.init)
        mail = try MailStandIn(password: "abcdefghijklmnop", mails: all.map(\.raw))
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        server.on("/v1/chat/completions") { Self.reply($0, all) }
        open(); openSettings(); tap("Services"); tap("Add mail")
        app.textFields["Mail address"].tap(); write("alex@gmail.com"); tap("Continue"); tap("I have one already")
        app.secureTextFields["App password"].tap(); app.typeText("abcd efgh ijkl mnop"); tap("Connect"); tap("Done")
        seen("Connected")
        app.buttons["BackButton"].firstMatch.tap(); app.buttons["Done"].tap(); app.buttons["New chat"].tap()
        say("Keep track of my laptop repair")
        seen("Not kept yet")
    }
    private func back() { app.buttons["BackButton"].firstMatch.tap() }

    /// Brings a row to the middle, away from the bars that would take the tap.
    private func find(_ start: String) -> XCUIElement {
        let b = button(start)
        for _ in 0..<12 { if b.exists, b.isHittable, b.frame.midY < app.frame.height * 0.8 { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(b.isHittable, "\(start) is not on the screen")
        return b
    }

    func testAFolderIsStartedReadAndDeleted() throws {
        try start()
        XCTAssert(app.staticTexts["Laptop repair"].firstMatch.isHittable || button("Your repair").exists)
        shot("card")
        XCTAssertFalse(server.chats.contains { $0.body.contains("You read mails for a folder") }, "nothing is read before the yes")
        find("Keep this folder").tap()
        seen("The screen is late. Your laptop should be ready on Monday 11 January.")
        seen("By Tuesday 5 January 2027")
        shot("page")
        XCTAssertFalse(server.chats.contains { $0.body.contains(#""role":"tool""#) && $0.body.contains("Kestrel") }, "no mail text goes back into the chat")

        tapFirst(button("Your turn"), until: app.staticTexts["Re: Your repair KL-4471902"].firstMatch)
        seen("Please tell us yes or no by Tuesday 5 January 2027.")
        shot("mail")
        back()
        tapFirst(button("Case number"), until: app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Copied'")).firstMatch)

        find("31 December").tap()
        seen("Pay 2.99 euros by 2 January 2027")
        back()
        shot("timeline")
        find("Belongs here: Your parcel").tap()
        shot("doubtful")
        find("Not this: Your repair KL-4488315").tap()
        XCTAssert(button("Not this: Your repair KL-4488315").waitForNonExistence(timeout: patience))
        app.swipeDown(velocity: .fast); app.swipeDown(velocity: .fast); app.swipeDown(velocity: .fast); app.swipeDown(velocity: .fast)
        seen("SB-90133726")
        // Their new number is theirs after the person says so.
        let word = button("This is right: ")
        let before = word.label
        find("This is right: ").tap()
        XCTAssert(app.buttons[before].firstMatch.waitForNonExistence(timeout: patience))

        back()
        shot("kept")
        XCTAssert(app.buttons["Go to the end"].waitForNonExistence(timeout: 3), "all of it is on the screen")
        tap("Laptop repair, Folder, 8 mails")
        seen("SB-90133726")

        tap("More for this folder"); tap("Delete folder")
        seen("This folder is deleted")
        tap("Undo")
        seen("Mail checked today")
        tap("More for this folder"); tap("Delete folder")
        seen("This folder is deleted")
        back()
        seen("This folder is no longer here.")
    }

    /// It stands over the chats, and everything can be reached in the largest text.
    func testItIsFoundAgainInTheLargestText() throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        try start()
        shot("card-largest")
        find("Keep this folder").tap()
        seen("The screen is late.")
        shot("page-largest")
        back(); back()
        seen("Folders")
        shot("chats-largest")
        tap("Laptop repair")
        _ = find("Your turn")
        shot("turn-largest")
        _ = find("Case number")
        shot("numbers-largest")
        _ = find("This is right")
        shot("doubt-largest")
        find("29 December").tap()
        seen("Repairing it costs")
        shot("mail-largest")
        back()
        _ = find("Belongs here")
        shot("doubtful-largest")
    }
}
