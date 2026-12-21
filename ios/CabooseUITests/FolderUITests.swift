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
            raw = "\(check)\(list)\(s("headers"))From: \(s("name")) <\(s("from"))>\nTo: \(m["to"] as? String ?? "alex@gmail.com")\nSubject: \(subject)\nMessage-ID: \(s("messageId"))\nReferences: \(s("references"))\nDate: \(written("EEE, d MMM yyyy HH:mm:ss Z"))\nContent-Type: text/plain; charset=utf-8\n\n\(s("text"))\n"
            sort = m["sort"] as? [String: Any] ?? [:]; entries = m["entries"] as? [[String: Any]] ?? []
        }
    }
    /// Answers each request of a folder as a model would that reads well, and the chat with the tool.
    nonisolated private static func reply(_ r: StandIn.Request, _ all: [Case]) -> StandIn.Reply {
        func json(_ o: Any) -> String { String(decoding: (try? JSONSerialization.data(withJSONObject: o)) ?? Data(), as: UTF8.self) }
        if r.body.contains("You tell a person where") { return .words("The screen is late. Your laptop should be ready on Monday 11 January.") }
        if r.body.contains("You write a short mail") { return .words("Dear Sir or Madam,\n\nI am still waiting for my laptop, KL-4471902. Please tell me how the repair stands.\n\nKind regards") }
        if r.body.contains("You read what a person wrote in a chat") {
            if r.body.contains("at the repair shop") { return .words(json(["entries": [["mail": "1", "kind": "event", "quote": "My laptop is at the repair shop", "words": "Brought it to the shop"]]])) }
            return .words(json(["entries": [["mail": "1", "kind": "event", "quote": "I called them", "words": "Called the workshop"], ["mail": "1", "kind": "promise", "quote": "they promised me 8 January 2027", "words": "Repair ready", "value": "2027-01-08"]]]))
        }
        if r.body.contains("You read a chat between a person") { return .words(#"{"name":"Laptop repair","search":["laptop","repair"]}"#) }
        if r.body.contains("You give the matter of a mail a name") { return .words(#"{"name":"Laptop repair","number":"KL-4471902"}"#) }
        if !r.body.contains(#""role":"tool""#), r.body.contains("I called them") { return .call("folder", #"{"action":"note","name":"Laptop repair","words":"I called them"}"#) }
        let shown = r.body.components(separatedBy: "<email_data").dropFirst().compactMap { p in all.first { p.contains("subject: \($0.subject)\\n") && p.contains("date: \($0.day)\\n") } }
        func each(_ f: (Case) -> [[String: Any]]) -> [[String: Any]] { shown.enumerated().flatMap { i, c in f(c).map { $0.merging(["mail": "\(i + 1)"]) { a, _ in a } } } }
        if r.body.contains("You look through what a search found") { return .words(json(["mails": each { [$0.sort] }]), chunk: 400) }
        if r.body.contains("You read mails for a folder") { return .words(json(["entries": each(\.entries)]), chunk: 400) }
        if !r.body.contains(#""role":"tool""#), r.body.contains("What does the first mail say?") { return .call("email_read", #"{"id":"1-i1"}"#) }
        if !r.body.contains("Keep track of") { return .words("That sounds good.") }
        return r.body.contains(#""role":"tool""#) ? .words("I found the mails about it. Look at the card.") : .call("folder", #"{"action":"start","name":"Laptop repair","search":"laptop, repair"}"#)
    }

    /// The mail of folders.json that comes later and names another day.
    private var moved: Case!
    /// A claim whose others promised a day that was two days ago, and nothing came since.
    private func silent() -> [Case] {
        func at(_ days: Int) -> String { ISO8601DateFormatter().string(from: .now + Double(days) * 86_400) }
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "d MMMM yyyy"
        let due = f.string(from: .now - 2 * 86_400), sort = ["fits": "yes", "number": "KL-4471902"]; f.dateFormat = "yyyy-MM-dd"
        let opened = "We opened repair case KL-4471902 for your laptop.", ready = "Your laptop will be ready on \(due)."
        let one: [String: Any] = ["date": at(-12), "from": "support@kestrel-laptops.example", "name": "Kestrel Laptops", "subject": "Your repair KL-4471902", "messageId": "<one@mail.example>", "auth": "pass", "text": opened, "sort": sort,
                                  "entries": [["kind": "event", "quote": opened, "words": "The repair case was opened"], ["kind": "number", "quote": opened, "value": "KL-4471902", "label": "case"]]]
        let two: [String: Any] = ["date": at(-9), "from": "support@kestrel-laptops.example", "name": "Kestrel Laptops", "subject": "Re: Your repair KL-4471902", "messageId": "<two@mail.example>", "references": "<one@mail.example>", "auth": "pass", "text": ready, "sort": sort,
                                  "entries": [["kind": "deadline", "quote": ready, "words": "Repair ready", "value": f.string(from: .now - 2 * 86_400), "who": "them"]]]
        return [one, two].map(Case.init)
    }
    private func start(_ folder: Bool = true, _ own: [Case]? = nil, sends: Bool = false, files: [MailStandIn.File] = [], more: [Case] = [], reply: @escaping @Sendable (StandIn.Request, [Case]) -> StandIn.Reply = FolderUITests.reply) throws {
        let at = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "folders", withExtension: "json")), doc = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: at)) as? [String: Any])
        // With the mail that asks for money to another site, which comes last.
        let all = (try XCTUnwrap(doc["mails"] as? [[String: Any]]) + (doc["later"] as? [[String: Any]] ?? []).prefix(1)).map(Case.init), held = own ?? all
        moved = Case(try XCTUnwrap((doc["follow"] as? [[String: Any]])?.first { $0["id"] as? String == "moved" }))
        let every = held + [moved!] + more
        // The stand-in makes the last mail one of several parts, which needs its own type.
        let raws = held.map(\.raw).enumerated().map { $0.offset == held.count - 1 && !files.isEmpty ? $0.element.replacing("Content-Type: text/plain; charset=utf-8\n", with: "") : $0.element }
        mail = try MailStandIn(password: "abcdefghijklmnop", mails: raws, files: files)
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        server.on("/v1/chat/completions") { reply($0, every) }
        open(); openSettings(); openAddMail()
        signIn()
        if sends {
            seen("What Caboose may do")
            let send = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Send'")).firstMatch
            send.switches.firstMatch.tap()
            XCTAssertEqual(send.value as? String, "1")
        }
        tapSheetDone()
        seen(sends ? "Reads and sends" : "Connected")
        app.buttons["Done"].tap()
        XCTAssert(app.buttons["Done"].waitForNonExistence(timeout: patience))
        app.buttons["New chat"].tap()
        guard folder else { return }
        say("Keep track of my laptop repair")
        seen("Not kept yet")
    }
    /// The steps of **Add mail** up to the switches.
    private func signIn() {
        write("alex@gmail.com", into: mailAddressField); tap("Continue"); tap("I have one already")
        app.secureTextFields["App password"].tap(); app.typeText("abcd efgh ijkl mnop"); tap("Connect")
    }
    private func back() { app.buttons["BackButton"].firstMatch.tap() }

    /// Brings a row to the middle, away from the bars that would take the tap.
    private func find(_ start: String) -> XCUIElement {
        let b = button(start)
        for _ in 0..<12 { if b.exists, b.isHittable, b.frame.midY < app.frame.height * 0.8 { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(b.isHittable, "\(start) is not on the screen")
        return b
    }

    private func launchRead(_ seed: String, theme: String = "light", large: Bool = false) {
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
    }

    func testOneSlowMailboxShowsTryNow() {
        launchRead("read_slow")
        seen("Gmail is slow to answer")
        seen("Posteo is read.")
        XCTAssert(app.buttons["Try now"].waitForExistence(timeout: patience))
        XCTAssertFalse(app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "New order and shipping mails")).firstMatch.exists)
        app.terminate()
    }

    func testReadLineAtTheLargestText() {
        launchRead("read_slow", large: true)
        seen("Gmail is slow to answer")
        let line = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Gmail is slow to answer")).firstMatch
        let button = app.buttons["Try now"].firstMatch
        XCTAssert(button.waitForExistence(timeout: patience))
        XCTAssertGreaterThanOrEqual(button.frame.minY, line.frame.maxY - 2)
        XCTAssertTrue(button.isHittable)
        app.terminate()
    }

    func testWhereToLookSheet() {
        launchRead("read_slow")
        seen("Gmail is slow to answer")
        tap("More for this folder")
        tap("Where to look")
        seen("Caboose copies order and shipping mails from these mailboxes")
        let sw = app.switches.matching(NSPredicate(format: "label CONTAINS 'alex@example.com'")).firstMatch
        XCTAssert(sw.waitForExistence(timeout: patience))
        XCTAssertEqual(sw.value as? String, "0")
        app.terminate()
    }

    func testOpeningAfterAFailureTriesAgain() {
        launchRead("read_slow")
        seen("Gmail is slow to answer")
        let again = app.buttons["Try now"].firstMatch
        XCTAssert(again.waitForExistence(timeout: patience))
        again.tap()
        XCTAssert(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Gmail")).firstMatch.waitForExistence(timeout: patience))
        app.terminate()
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

        tapFirst(button("Your turn"), until: app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'From Kestrel Laptops'")).firstMatch)
        seen("Please tell us yes or no by Tuesday 5 January 2027.")
        shot("mail")
        back()
        tapFirst(button("Case number"), until: app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Copied'")).firstMatch)

        find("Mail of 31 Dec").tap()
        seen("Pay 2.99 euros by 2 January 2027")
        back()
        shot("timeline")
        find("Belongs here: Your parcel").tap()
        shot("doubtful")
        find("Not this: Your repair KL-4488315").tap()
        XCTAssert(button("Not this: Your repair KL-4488315").waitForNonExistence(timeout: patience))
        // The numbers lie below the top of the page: up to the top, then down to the new number.
        top(); reach("SB-90133726")
        // Their new number is theirs after the person says so.
        let word = find("This is right: ")
        let before = word.label
        word.tap()
        XCTAssert(app.buttons[before].firstMatch.waitForNonExistence(timeout: patience))

        back()
        shot("kept")
        XCTAssert(app.buttons["Go to the end"].waitForNonExistence(timeout: 3), "all of it is on the screen")
        tap("Laptop repair, Your turn")
        seen("Numbers and people"); reach("SB-90133726")

        tap("More for this folder"); tap("Delete folder")
        seen("This folder is deleted")
        tap("Undo")
        seen("Mail checked today")
        tap("More for this folder"); tap("Delete folder")
        seen("This folder is deleted")
        back()
        seen("This folder is no longer here.")
    }

    /// A new mail that differs from what the person wrote only asks, and a closed folder takes nothing in.
    func testWhatThePersonSaysHolds() throws {
        try start()
        find("Keep this folder").tap()
        seen("The screen is late.")
        // The timeline shows five entries at first.
        let entry = button("More for Repair ready"), all = button("Show all")
        for _ in 0..<12 where !(entry.exists && entry.isHittable) { if all.exists && all.isHittable { all.tap() } else { app.swipeUp(velocity: .slow) } }
        find("More for Repair ready").tap(); tap("Not right")
        seen("What is right?"); seen("The mail says:")
        shot("fix")
        app.datePickers.firstMatch.buttons.firstMatch.tap()
        app.buttons.matching(NSPredicate(format: "label MATCHES %@", ".*\\b12\\b.*")).firstMatch.tap()
        shot("fix-day")
        app.buttons["PopoverDismissRegion"].firstMatch.tap()
        tap("Save")
        seen("You wrote this")
        mail.add(moved.raw)
        for _ in 0..<6 where !button("Look for new mails now").isHittable { app.swipeDown(velocity: .fast) }
        tap("Look for new mails now")
        seen("You decide")
        seen("Thu 14 Jan")
        shot("decide")
        find("Keep mine").tap()
        seen("Left as it was"); tap("Undo")
        find("Take theirs").tap()
        XCTAssert(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Take theirs'")).firstMatch.waitForNonExistence(timeout: patience))
        shot("theirs")

        tap("More for this folder"); tap("Close folder")
        seen("This folder is closed."); XCTAssertFalse(button("Look for new mails now").exists)
        shot("closed")
        tap("Open again")
        XCTAssert(button("Look for new mails now").waitForExistence(timeout: patience))

        find("More for the conversation").tap(); tap("Not this")
        seen("Taken out of this folder"); shot("undo"); tap("Undo")
        // Pulled down, the page looks again.
        // The page is a List, which XCUITest sees as a collection view, not a scroll view.
        let header = app.collectionViews.firstMatch.staticTexts["Laptop repair"].firstMatch
        for _ in 0..<8 where !(header.exists && header.isHittable && header.frame.minY >= 90) {
            let from = app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.35))
            from.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.75)))
        }
        let searches = mail.commands.count { $0.contains("SEARCH") }
        let top = app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.25))
        top.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.9)))
        let again = XCTNSPredicateExpectation(predicate: NSPredicate { [mail] _, _ in mail!.commands.count { $0.contains("SEARCH") } > searches }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [again], timeout: patience), .completed)
    }

    /// The menu of an answer leads to the card with what the person said, and what is told later can be taken back.
    func testAChatIsKeptTrackOfAndToldMore() throws {
        try start(false)
        say("My laptop is at the repair shop.")
        seen("That sounds good.")
        app.buttons["More"].firstMatch.tap(); tap("Keep track of this")
        seen("Not kept yet");
        _ = find("Keep this folder"); seen("What you said"); seen("Brought it to the shop")
        shot("said-card")
        find("Keep this folder").tap()
        seen("The screen is late.")
        back()
        say("I called them, they promised me 8 January 2027.")
        seen("Noted"); seen("Called the workshop")
        shot("noted")
        find("Undo, take this out of Laptop repair").tap()
        seen("Taken out again")
        shot("taken-out")
    }

    /// A mail that an answer read leads to its matter, from the steps of the answer.
    func testAMailIsKeptTrackOf() throws {
        try start(false)
        say("What does the first mail say?")
        seen("That sounds good.")
        tap("Read an email"); tap("Keep track of this")
        seen("Not kept yet"); seen("Laptop repair")
        shot("from-mail")
    }

    /// It stands over the chats, and everything can be reached in the largest text. Mail is connected and the card made at the normal size,
    /// where testAFolderIsStartedReadAndDeleted checks the steps, and the screens are looked at in the largest text.
    func testItIsFoundAgainInTheLargestText() throws {
        try start()
        relaunchLargest()
        toChats(); find("Keep track of my laptop repair").tap()
        _ = find("Keep this folder")
        shot("card-largest")
        find("Keep this folder").tap()
        seen("The screen is late.")
        shot("page-largest")
        back(); back()
        top(); reach("Folders")
        shot("chats-largest")
        if button("All folders").exists { tap("All folders") }
        tap("Laptop repair")
        _ = find("Your turn")
        shot("turn-largest")
        // The case number is one to copy in the summary on top, not again under the numbers.
        top(); _ = find("Case number")
        shot("numbers-largest")
        _ = find("This is right")
        shot("doubt-largest")
        find("Mail of 29 Dec").tap()
        seen("Repairing it costs")
        shot("mail-largest")
        back()
        _ = find("Belongs here")
        shot("doubtful-largest")
    }


    // MARK: Rename

    /// The page menu and the row menu lead to one sheet. The name is all selected, later shown in the list and on the page, Undo puts
    /// the earlier name back, and Use Caboose's name is there once a name was given.
    private func focusedField() -> XCUIElement {
        let f = app.descendants(matching: .any).matching(NSPredicate(format: "hasKeyboardFocus == true")).firstMatch
        XCTAssert(f.waitForExistence(timeout: patience), "the name field has focus and the keyboard is up")
        return f
    }
    private func replaceName(_ name: String) {
        let f = focusedField()
        f.typeText(name)
        let whole = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", name), object: f)
        XCTAssertEqual(XCTWaiter.wait(for: [whole], timeout: patience), .completed, "the field holds \(f.value ?? "nothing")")
    }
    func testRenameFolder() throws {
        let tag = ProcessInfo.processInfo.environment["SHOT_TAG"] ?? "light-normal"
        if let size = ProcessInfo.processInfo.environment["CABOOSE_TEXT_SIZE"] { app.launchArguments += ["-UIPreferredContentSizeCategoryName", size] }
        try start(true, reply: { r, all in
            if r.body.contains("You read a chat between a person") { return .words(#"{"name":"Employment contract","search":["laptop","repair"]}"#) }
            if !r.body.contains(#""role":"tool""#), r.body.contains("Keep track of") { return .call("folder", #"{"action":"start","name":"Employment contract","search":"laptop, repair"}"#) }
            return FolderUITests.reply(r, all)
        })
        find("Keep this folder").tap()
        seen("Employment contract")
        // The menu of the page, first item.
        tap("More for this folder"); tap("Rename")
        seen("Rename folder"); seen("Folder name")
        XCTAssertFalse(app.buttons["Save"].isEnabled, "Save is off while the name has not changed")
        replaceName("Laptop repair")
        XCTAssertTrue(app.buttons["Save"].isEnabled, "Save is on for a valid new name")
        shot("rename-\(tag)-sheet-first")
        tap("Save")
        seen("Renamed to Laptop repair."); seen("Laptop repair")
        shot("rename-\(tag)-page")
        tap("Undo"); seen("Employment contract")
        back(); back(); top(); reach("Folders")
        if button("All folders").exists { tap("All folders") }
        // A long press on the row opens the same menu.
        let row = button("Employment contract")
        XCTAssert(row.waitForExistence(timeout: patience))
        row.press(forDuration: 1.2)
        tapFirst(button("Rename"), until: app.staticTexts["Rename folder"].firstMatch)
        seen("Rename folder")
        replaceName("Laptop repair")
        tap("Save")
        seen("Renamed to Laptop repair."); seen("Laptop repair")
        if ProcessInfo.processInfo.environment["CABOOSE_TEXT_SIZE"] != nil {
            // Bring the row up above the undo bar for the picture, without losing it under the heading.
            app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.6))
                .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.45)))
        }
        shot("rename-\(tag)-renamed")
        // At the largest text the undo bar covers the row's menu button until it goes.
        if ProcessInfo.processInfo.environment["CABOOSE_TEXT_SIZE"] != nil {
            XCTAssert(app.buttons["Undo"].firstMatch.waitForNonExistence(timeout: 30))
        }
        // The sheet over the renamed folder, with the way back to the app's own name.
        tapFirst(button("More for Laptop repair"), until: button("Rename"))
        tapFirst(button("Rename"), until: app.staticTexts["Rename folder"].firstMatch)
        seen("Rename folder"); seen("Use Caboose's name: Employment contract")
        XCTAssertFalse(app.buttons["Save"].isEnabled, "Save is off for the current name")
        replaceName("Laptop repair, second look")
        XCTAssertTrue(app.buttons["Save"].isEnabled, "Save is on for a valid new name")
        let title = app.staticTexts["Rename folder"].firstMatch
        XCTAssert(title.waitForExistence(timeout: patience))
        title.tap()
        XCTAssert(app.keyboards.firstMatch.waitForNonExistence(timeout: patience), "the keyboard goes for the picture")
        shot("rename-\(tag)-sheet")
        tap("Cancel")
        XCTAssert(app.staticTexts["Rename folder"].waitForNonExistence(timeout: patience))
    }

    /// Looks for something that is further down.
    private func reach(_ words: String) {
        let it = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch
        for _ in 0..<30 {
            if it.exists {
                let f = it.frame
                if f.width > 0, f.height > 0, f.midX.isFinite, f.midY.isFinite, f.midY > 0, f.midY < app.frame.height * 0.8, it.isHittable { return }
            }
            let a = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.62))
            let b = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25))
            a.press(forDuration: 0.05, thenDragTo: b, withVelocity: .slow, thenHoldForDuration: 0)
        }
        // The end of the page cannot come higher.
        XCTAssert(it.exists && it.isHittable, "\(words) is not on the screen")
    }
    /// Scrolls an open choice sheet upward (without pulling down to dismiss it) until a button is clear of the bottom edge.
    private func tapSheetChoice(_ start: String) {
        let b = button(start)
        let scroll = app.scrollViews.firstMatch
        for _ in 0..<8 {
            if b.exists, b.isHittable, b.frame.midY < app.frame.height * 0.85 { break }
            if scroll.exists {
                let a = scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75))
                let z = scroll.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.30))
                a.press(forDuration: 0.05, thenDragTo: z, withVelocity: .slow, thenHoldForDuration: 0)
            }
        }
        XCTAssert(b.waitForExistence(timeout: patience) && b.isHittable, "\(start) is not on the screen")
        b.tap()
    }
    private func top() { for _ in 0..<5 { app.swipeDown(velocity: .fast) } }
    /// Asserts that a button can be tapped, scrolling down to it, without tapping it.
    private func reachable(_ start: String) {
        let b = button(start)
        for _ in 0..<8 where !(b.exists && b.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssert(b.exists && b.isHittable, "\(start) cannot be reached")
    }

    /// Starts the app again in the largest text with what the test made. Its folders, chats and mailbox stay, and the stand-ins of the test
    /// are still there, so the screens of a flow can be looked at without running it again.
    private func relaunchLargest() {
        app.terminate()
        app.launchArguments = textSize("largest")
        app.launchEnvironment["CABOOSE_FRESH"] = nil
        app.launch()
        XCTAssert(app.wait(for: .runningForeground, timeout: patience))
    }
    /// Goes from where the app opened to the list of chats and opens the folder of `row` there, Laptop repair when none is given. The row of
    /// a folder is labelled with its name alone, which a row of Your turn above it is not.
    private func openFolder(_ row: XCUIElement? = nil) {
        let row = row ?? app.buttons["Laptop repair"].firstMatch
        toChats()
        for _ in 0..<12 where !(row.exists && row.isHittable && row.frame.midY < app.frame.height * 0.8) { app.swipeUp(velocity: .slow) }
        XCTAssert(row.isHittable, "the folder is not in the list")
        row.tap()
        XCTAssert(button("More for this folder").waitForExistence(timeout: patience), "the page of the folder is open")
    }

    /// A notice that iOS shows by itself, its tap, and what the person answers on the page.
    func testAFolderRemindsAndTheStepIsDone() throws {
        app.launchEnvironment["CABOOSE_NOTICE_SECONDS"] = "12"
        try start()
        find("Keep this folder").tap()
        seen("The screen is late.")
        // iOS asks once for each install, and another test may have been first.
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        XCUIDevice.shared.press(.home)
        let home = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let notice = home.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Say yes or no to the repair of the hinge, by tomorrow' OR label CONTAINS 'Something in a folder has its last day tomorrow.'")).firstMatch
        XCTAssert(notice.waitForExistence(timeout: patience), "no notice came"); shotHome("notice")
        let searches = mail.commands.count { $0.contains("SEARCH") }
        notice.tap()
        XCTAssert(app.wait(for: .runningForeground, timeout: patience))
        seen("Your turn")
        let looked = XCTNSPredicateExpectation(predicate: NSPredicate { [mail] _, _ in mail!.commands.count { $0.contains("SEARCH") } > searches }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [looked], timeout: patience), .completed, "the mailbox is asked first")
        shot("turn")
        // The mails of the claim are dated after today, so a step done today does not end it. The unit tests show that it does.
        find("Done: Say yes or no").tap()
        seen("Done"); XCTAssert(app.buttons["Undo"].firstMatch.waitForExistence(timeout: patience)); shot("done")
        app.buttons["Undo"].firstMatch.tap()
        reach("At most one a day, and none at night."); shot("switch")
        app.switches.firstMatch.switches.firstMatch.tap()
        seen("Caboose says nothing about this folder by itself."); shot("switch-off")
    }
    private func shotHome(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }

    /// The mail that asks for news is shown, can be changed, and goes out only after the question.
    func testSilenceIsEndedByAMailThatThePersonSends() throws {
        try start(true, silent(), sends: true)
        find("Keep this folder").tap()
        seen("No news since"); seen("Your server can write a mail that asks for news.")
        shot("silence")
        tap("Later, remind me tomorrow"); seen("Moved to tomorrow")
        XCTAssertFalse(button("Write the mail").exists)
        tap("Undo"); tap("Write the mail")
        seen("It answers the mail of"); shot("draft")
        XCTAssertEqual(app.textViews["To"].firstMatch.exists ? app.textViews["To"].firstMatch.value as? String : app.textFields["To"].firstMatch.value as? String, "support@kestrel-laptops.example")
        for _ in 0..<4 where !app.buttons["Send it"].firstMatch.isHittable { app.swipeUp(velocity: .slow) }
        app.buttons["Send it"].firstMatch.tap()
        seen("Sent")
        XCTAssertFalse(app.staticTexts["Send this email?"].exists)
        XCTAssertEqual(mail.sent.count, 1)
        XCTAssert(mail.sent.first?.contains("In-Reply-To: <two@mail.example>") == true, mail.sent.first ?? "")
        XCTAssert(button("Write the mail").waitForNonExistence(timeout: patience)); shot("sent")
    }

    /// Where the server may not send, a draft is saved and nothing is sent. Mail is connected and the folder kept at the normal size, and the
    /// silence, the draft and its question are looked at in the largest text, where the taps to reach them also save the draft.
    func testADraftIsSavedInTheLargestText() throws {
        try start(true, silent())
        find("Keep this folder").tap()
        seen("No news since")
        relaunchLargest()
        openFolder()
        reach("No news since"); shot("silence-largest")
        find("Write the mail").tap()
        seen("It answers the mail of"); shot("draft-largest")
        find("Save as draft").tap()
        seen("It is not sent."); shot("question-largest")
        find("Save it").tap()
        // No test at the normal size saves a draft, so what the mailbox got is checked here until a unit test holds it.
        seen("Saved in your drafts"); XCTAssert(mail.sent.isEmpty && mail.saved.count == 1)
        shot("saved-largest")
        reach("Reminders"); shot("switch-largest")
    }

    /// For a look in the dark: the simulator is set to it outside the test, since a change of the appearance in a test ends the app.
    func testTheSilenceAndItsQuestion() throws {
        try start(true, silent(), sends: true)
        find("Keep this folder").tap()
        seen("No news since"); shot("silence-again")
        tap("Write the mail"); seen("It answers the mail of"); shot("draft-again")
        for _ in 0..<4 where !app.buttons["Send it"].firstMatch.isHittable { app.swipeUp(velocity: .slow) }
        app.buttons["Send it"].firstMatch.tap(); seen("Sent")
        XCTAssert(app.staticTexts["Ask Kestrel Laptops for news"].waitForNonExistence(timeout: patience))
        reach("Reminders"); shot("switch-again")
    }

    /// The follow-up row and the opened draft, for the review pictures.
    private var followupShots: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "followup-iphone-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }
    private func saveShot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: followupShots.appending(path: "\(name).png"))
    }
    private func toChats() {
        for _ in 0..<4 {
            let t = button("Timetable")
            if t.exists && t.isHittable { return }
            let b = app.buttons["BackButton"].firstMatch
            if b.exists && b.isHittable { b.tap() } else { app.swipeDown(velocity: .slow) }
        }
        let t = button("Timetable")
        for _ in 0..<6 where !t.exists || !t.isHittable { app.swipeUp(velocity: .slow) }
    }
    func testFollowUpRowAndDraftNormal() throws { try followUp("normal") }
    func testFollowUpRowAndDraftLargest() throws { try followUp("largest") }

    private func followUp(_ size: String) throws {
        // Connect once at the normal text size, keep the folder, and write its draft.
        app.launchArguments = textSize("normal")
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        try start(true, silent(), sends: true)
        find("Keep this folder").tap()
        seen("Ask Kestrel Laptops for news")
        seen("No news since")
        seen("Write the mail")
        find("Write the mail").tap()
        seen("It answers the mail of")
        seen("Send it")
        tap("Close")
        seen("Check the mail")
        if size == "largest" { relaunchLargest() }
        // The row on the Timetable.
        toChats()
        tapFirst(button("Timetable"), until: app.buttons["Check the mail"])
        seen("Ask Kestrel Laptops for news")
        seen("No news since")
        lightAndDark { saveShot("ios-timetable-\($0)-\(size)") }
        // The folder, and its draft as the one ask.
        find("Check the mail").tap()
        seen("Ask Kestrel Laptops for news")
        find("Check the mail").tap()
        seen("It answers the mail of")
        seen("Send it")
        XCTAssert(app.staticTexts["From"].exists || app.staticTexts["FROM"].exists)
        lightAndDark { saveShot("ios-draft-\($0)-\(size)") }
        for _ in 0..<6 where !app.buttons["Send it"].firstMatch.isHittable { app.swipeUp(velocity: .slow) }
        lightAndDark { saveShot("ios-draft-\($0)-\(size)-send") }
        XCTAssertFalse(app.staticTexts["Send this email?"].exists)
        tap("Close")
        seen("Check the mail")
    }

    // MARK: The person's language

    /// A laptop repair whose shop writes in German. Invented: the shop and its address do not exist.
    private func german() -> [Case] {
        func at(_ days: Int) -> String { ISO8601DateFormatter().string(from: .now + Double(days) * 86_400) }
        let f = DateFormatter(); f.locale = Locale(identifier: "de_DE"); f.dateFormat = "d. MMMM yyyy"
        let by = f.string(from: .now + 9 * 86_400); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"
        let sort = ["fits": "yes", "number": "LR-48213"], got = "Wir haben Ihren Laptop zur Reparatur LR-48213 erhalten.", ready = "Ihr Laptop ist repariert.", pick = "Bitte holen Sie ihn bis zum \(by) in der Lindenstraße 4, 10115 Berlin ab."
        let one: [String: Any] = ["date": at(-6), "from": "service@lindenwerk.example", "name": "Lindenwerk Service", "subject": "Ihre Laptop-Reparatur LR-48213", "messageId": "<linden1@mail.example>", "auth": "pass", "text": got, "sort": sort,
                                  "entries": [["kind": "number", "quote": got, "value": "LR-48213", "label": "case", "words": "Repair number"], ["kind": "event", "quote": got, "words": "The shop received the laptop"]]]
        let two: [String: Any] = ["date": at(-1), "from": "service@lindenwerk.example", "name": "Lindenwerk Service", "subject": "Re: Ihre Laptop-Reparatur LR-48213", "messageId": "<linden2@mail.example>", "references": "<linden1@mail.example>", "auth": "pass",
                                  "text": "\(ready) \(pick)", "sort": sort,
                                  "entries": [["kind": "event", "quote": ready, "words": "The laptop is repaired"], ["kind": "todo", "quote": pick, "words": "Pick up the laptop", "who": "owner", "last_day": f.string(from: .now + 9 * 86_400)]]]
        return [one, two].map(Case.init)
    }
    /// German mails, and the page is in English. A model that is not told the person's language answers in that of the mails. For a look in the
    /// dark the simulator is set to it outside the test.
    private func language() throws {
        let line = "Write every word for the person in English"
        try start(true, german()) { r, all in
            let told = r.body.contains(line)
            if r.body.contains("You tell a person where") { return .words(told ? "Your laptop is repaired. Pick it up in Berlin soon." : "Ihr Laptop ist repariert. Holen Sie ihn bald in Berlin ab.") }
            return FolderUITests.reply(r, all)
        }
        find("Keep this folder").tap()
        seen("Your laptop is repaired.")
        seen("Pick up the laptop")
        XCTAssert(server.chats.filter { $0.body.contains("You read mails for a folder") || $0.body.contains("You tell a person where") }.allSatisfy { $0.body.contains(line) }, "every folder request names the person's language")
        top(); shot("language-normal-folder")
        reach("Pick up the laptop"); shot("language-normal-turn")
        back(); back(); top(); reach("Folders")
        openSettings()
        tap("Your instructions")
        reach("Language"); shot("language-normal-settings")
        tap("Language"); seen("As the iPhone (English)"); shot("language-normal-picker")
    }
    func testGermanMailIsToldInTheLanguageOfThePerson() throws {
        try language()
        // The same screens in the largest text.
        relaunchLargest()
        openFolder()
        top(); shot("language-largest-folder")
        reach("Pick up the laptop"); shot("language-largest-turn")
        toChats(); openSettings()
        tap("Your instructions")
        reach("Language"); shot("language-largest-settings")
        tap("Language"); seen("As the iPhone (English)"); shot("language-largest-picker")
    }

    // MARK: Days that passed

    /// A repair whose others promised a call weeks ago, and a mail of yesterday that asks for three things before a pickup tomorrow.
    private func dated() -> (first: Case, second: Case) {
        func at(_ days: Int) -> String { ISO8601DateFormatter().string(from: .now + Double(days) * 86_400) }
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "d MMMM yyyy"
        let called = f.string(from: .now - 20 * 86_400), pickup = f.string(from: .now + 86_400); f.dateFormat = "yyyy-MM-dd"
        let sort = ["fits": "yes", "number": "TR-5521"], opened = "We opened repair TR-5521 for your laptop.", call = "We will call you by \(called).", courier = "The courier contacts you."
        let one: [String: Any] = ["date": at(-26), "from": "help@tern-repairs.example", "name": "Tern Repairs", "subject": "Your laptop repair TR-5521", "messageId": "<tern1@mail.example>", "auth": "pass",
                                  "text": "\(opened) \(call) \(courier)", "sort": sort,
                                  "entries": [["kind": "number", "quote": opened, "value": "TR-5521", "label": "case"], ["kind": "deadline", "quote": call, "words": "They call you", "value": f.string(from: .now - 20 * 86_400)],
                                              ["kind": "step", "quote": courier, "words": "The courier contacts you", "who": "them"]]]
        let collects = "The courier collects the laptop on \(pickup).", asked = ["Back up your files.", "Take out the passwords.", "Pack the charger."]
        let two: [String: Any] = ["date": at(-1), "from": "help@tern-repairs.example", "name": "Tern Repairs", "subject": "Re: Your laptop repair TR-5521", "messageId": "<tern2@mail.example>", "references": "<tern1@mail.example>", "auth": "pass",
                                  "text": "About TR-5521: \(collects) " + asked.joined(separator: " "), "sort": sort,
                                  "entries": [["kind": "appointment", "quote": collects, "words": "The courier collects the laptop", "value": f.string(from: .now + 86_400)]] + asked.map { ["kind": "step", "quote": $0, "words": String($0.dropLast()), "who": "person"] }]
        return (Case(one), Case(two))
    }
    /// The card waits without the promise of an earlier round, the sentences get today and the days that passed, and the rows say which mail
    /// they are from. For a look in the dark the simulator is set to it outside the test.
    private func days() throws {
        let (first, second) = dated()
        try start(true, [first], more: [second]) { r, all in
            // The sentences of a model that reads well, only from what the app gives it.
            if r.body.contains("You tell a person where") {
                guard r.body.contains("Today: "), let day = r.body.firstMatch(of: /The courier collects the laptop: ([A-Za-z]+ [0-9]+ [A-Za-z]+ [0-9]{4})/)?.1 else { return .words("No facts.") }
                return .words("The courier collects the laptop on \(day).")
            }
            return FolderUITests.reply(r, all)
        }
        find("Keep this folder").tap()
        seen("The courier contacts you")
        // What is new is told from the second visit on.
        back(); tap("Laptop repair, Their turn"); seen("The courier contacts you")
        let summaries = server.chats.count { $0.body.contains("You tell a person where") }
        mail.add(second.raw)
        for _ in 0..<6 where !button("Look for new mails now").isHittable { app.swipeDown(velocity: .fast) }
        tap("Look for new mails now")
        let reread = XCTNSPredicateExpectation(predicate: NSPredicate { [server] _, _ in
            server!.chats.count { $0.body.contains("You tell a person where") } > summaries
        }, object: nil)
        XCTAssertEqual(XCTWaiter.wait(for: [reread], timeout: patience), .completed, "the new mail is read")
        top()
        let news = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] 'Since you last looked'")).firstMatch
        for _ in 0..<10 where !news.exists { app.swipeUp(velocity: .slow); _ = news.waitForExistence(timeout: 2) }
        XCTAssert(news.waitForExistence(timeout: patience), "the new mail is news")
        // The new rows end below the turn.
        // Each step has its own Done, so the card waits for the others only once the person did all three.
        for step in ["Back up your files", "Take out the passwords", "Pack the charger"] { top(); find("Done: \(step)").tap() }
        // The page shows each open step as a card, so with all three done no step of the person is left. The words "You did your part. Wait
        // for ..." are the app's own for the state, which FolderDaysTests holds; the page does not print them.
        XCTAssert(button("Done: Pack the charger").waitForNonExistence(timeout: patience), "the last step is done")
        XCTAssertFalse(button("Done: ").exists, "no step of the person is open")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'It was due by'")).firstMatch.exists, "the promise of an earlier round is no day to wait for")
        let said = try XCTUnwrap(server.chats.last { $0.body.contains("You tell a person where") }?.body)
        XCTAssert(said.contains("(over)") && said.contains("Today: "), "the sentences know today and the days that passed")
        top(); shot("dates-normal-top")
        reach("Mail of "); shot("dates-normal-news")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Before: The courier contacts you'")).firstMatch.exists, "a step of the others is no old version of the new ones")
    }
    func testDaysThatPassedAreOver() throws {
        try days()
        // The same page in the largest text. What was new is not new on a later visit, so the rows that say their mail stand for it.
        relaunchLargest()
        openFolder()
        top(); shot("dates-largest-top")
        reach("Mail of "); shot("dates-largest-news")
    }

    // MARK: Corrections that hold

    /// A bicycle claim of three mails. The model takes the complaint for a serial number and the case for the complaint, and the two later mails name
    /// both again under other labels, one of them from the subject, and ask again for the step that the person did.
    private func claim() -> [Case] {
        func at(_ days: Int) -> String { ISO8601DateFormatter().string(from: .now + Double(days) * 86_400) }
        let subject = "Bike repair: complaint C-30117 - case 77810452", sort = ["fits": "yes", "number": "C-30117"]
        let complaint = "We registered your complaint C-30117.", case_ = "Your case number is 77810452.", backup = "Please back up the bike computer before you bring it.", workshop = "Your case 77810452 is with our workshop."
        func mail(_ n: Int, _ days: Int, _ text: String, _ entries: [[String: Any]]) -> Case {
            Case(["date": at(days), "from": "claims@veloworks.example", "name": "Velo Works", "subject": n == 1 ? subject : "Re: \(subject)", "messageId": "<velo\(n)@mail.example>", "references": n == 1 ? "" : "<velo1@mail.example>",
                  "auth": "pass", "text": text, "sort": sort, "entries": entries])
        }
        let step: [String: Any] = ["kind": "todo", "quote": backup, "words": "Back up the bike computer", "who": "owner"]
        return [
            mail(1, -6, "\(complaint)\n\(case_)\n\(backup)", [["kind": "number", "quote": complaint, "value": "C-30117", "label": "serial", "words": "Serial number"], ["kind": "number", "quote": case_, "value": "77810452", "label": "other", "words": "Complaint ID"], step]),
            mail(2, -4, "Thank you, we have the bike.\n\(workshop)\n\(backup)", [["kind": "number", "quote": "Re: \(subject)", "value": "C-30117", "label": "case", "words": "Case number"], ["kind": "number", "quote": workshop, "value": "77810452", "label": "account", "words": "Customer account"], step]),
            mail(3, -2, "Your complaint C-30117 is accepted.", [["kind": "number", "quote": "Your complaint C-30117 is accepted.", "value": "C-30117", "label": "case", "words": "Case number"]]),
        ]
    }
    /// The person says which number is which, with a long press on its chip on top, and does the step, then the later mails come. Each number
    /// stays once, as the person named it, the step stays done, and the step asked again strikes nothing. For a look in the dark the simulator is
    /// set to it outside the test.
    private func corrections() throws {
        let all = claim()
        try start(true, [all[0]], more: Array(all.dropFirst()))
        find("Keep this folder").tap()
        seen("Back up the bike computer")
        // Per RowKinds, only case/order/booking/tracking sit on top; serial and other stay in Numbers and people.
        reach("Numbers and people")
        find("More for Complaint ID 77810452").tap(); tapSheetChoice("Not right")
        seen("What is right?"); tap("Kind"); app.buttons["Case number"].firstMatch.tap(); tap("Save")
        top()
        XCTAssert(find("Case number 77810452").exists, "the chip says what the person chose")
        // A long press on a chip on top puts it right as the menu of a row does.
        find("Case number 77810452").press(forDuration: 1)
        seen("What is right?"); tap("Cancel")
        find("More for Serial number C-30117").tap(); tapSheetChoice("Not right")
        seen("What is right?"); tap("Kind"); app.buttons["Other"].firstMatch.tap()
        let field = app.textViews["Name"].exists ? app.textViews["Name"] : app.textFields["Name"]
        // The cursor goes to the end, so that the old name is taken out before the new one.
        field.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: ((field.value as? String) ?? "").count + 2)); write("Complaint ID")
        XCTAssertEqual(field.value as? String, "Complaint ID")
        shot("corr-normal-name")
        tap("Save")
        top(); find("Done: Back up the bike computer").tap()
        XCTAssert(button("Done: Back up the bike computer").waitForNonExistence(timeout: patience), "the step is done")
        XCTAssertFalse(button("Done: ").exists, "no step of the person is open")
        // What is new is told from the second visit on.
        back(); tap("Laptop repair, Their turn"); seen("Where it stands")
        for m in all.dropFirst() { mail.add(m.raw) }
        for _ in 0..<6 where !button("Look for new mails now").isHittable { app.swipeDown(velocity: .fast) }
        tap("Look for new mails now")
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] 'Since you last looked'")).firstMatch.waitForExistence(timeout: patience), "the new mails are news")
        top(); shot("corr-normal-top")
        XCTAssertFalse(button("Done: ").exists, "the step stays done")
        XCTAssertEqual(app.buttons.matching(NSPredicate(format: "label == 'Case number 77810452'")).count, 1, "Case number 77810452 on top, once")
        reach("Complaint ID")
        XCTAssertEqual(app.buttons.matching(NSPredicate(format: "label == 'More for Complaint ID C-30117'")).count, 1, "Complaint ID C-30117 in Numbers and people, once")
        top(); reach("Since you last looked"); shot("corr-normal-news")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Before: Back up the bike computer'")).firstMatch.exists, "a step asked again strikes nothing")
        for v in ["C-30117", "77810452"] { XCTAssertLessThanOrEqual(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'More for' AND label ENDSWITH %@", v)).count, 1, "\(v) once") }
        for w in ["Customer account", "Case number C-30117", "Serial number", "IDSerial"] { XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", w)).firstMatch.exists, "\(w) is not back") }
        XCTAssertFalse(app.staticTexts["Compare"].exists || app.staticTexts["New. Check it"].exists, "no doubt on a known number")
    }
    func testCorrectionsHold() throws {
        try corrections()
        // The same page and the sheet of a number in the largest text. What was new is not new on a later visit, so Numbers and people, where
        // the corrected numbers stand, takes the place of the news.
        relaunchLargest()
        openFolder()
        top(); _ = find("Case number 77810452"); shot("corr-largest-top")
        reach("Complaint ID"); shot("corr-largest-news")
        find("More for Complaint ID C-30117").tap(); tapSheetChoice("Not right")
        seen("What is right?")
        XCTAssert((app.textViews["Name"].exists ? app.textViews["Name"] : app.textFields["Name"]).waitForExistence(timeout: patience), "the name can be changed")
        shot("corr-largest-name")
        reachable("Save")
        tap("Cancel")
    }

    // MARK: A document of the app

    /// A document that an answer wrote goes into a folder from Files, as a copy of its words, and starts a new folder with it in. For a look
    /// in the dark the simulator is set to it outside the test.
    func testADocumentGoesIntoAFolder() throws {
        try documentInFolder()
        documentLargest()
    }
    private func documentInFolder() throws {
        server.on("/v1/chat/completions") { r in
            if r.body.contains("You read mails for a folder") { return .words(#"{"entries":[{"mail":"1","kind":"number","label":"case","quote":"Case KL-4471902.","value":"KL-4471902"}]}"#) }
            if r.body.contains(#""role":"tool""#) { return .words("The notes are in a document.") }
            return .call("document_write", ##"{"name":"Repair notes","text":"# Repair notes\n\nCase KL-4471902. The screen flickers again.\n\n- Collected on Thursday\n- Ready on 21 December"}"##)
        }
        open()
        say("Write down my repair notes"); seen("The notes are in a document.")
        back()
        // A folder to put it in, started empty.
        tap("New folder"); seen("Step 1 of 3")
        tap("Take the example My laptop repair"); tap("Next"); seen("Step 2 of 3"); tap("Start empty")
        seen("Add a paper"); back()
        tap("Files")
        find("More for Repair notes").tap()
        seen("Add to a folder"); shot("doc-menu")
        tap("Add to a folder")
        seen("Start one with this in it"); shot("doc-folders")
        tap("My laptop repair")
        seen("Kept in My laptop repair."); shot("doc-kept")
        app.buttons["Close"].firstMatch.tap()
        find("More for Repair notes").tap(); tap("Add to a folder"); tap("My laptop repair")
        seen("This paper is in the folder already."); app.buttons["Close"].firstMatch.tap()
        back()
        tap("My laptop repair")
        seen("KL-4471902"); shot("doc-folder-top")
        reach("From your Library, added on")
        seen("Repair notes"); shot("doc-in-folder")
        let paper = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Repair notes")).firstMatch
        for _ in 0..<12 { if paper.exists, paper.isHittable, paper.frame.midY < app.frame.height * 0.8 { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(paper.isHittable, "Repair notes is not on the screen")
        paper.tap()
        seen("Case KL-4471902. The screen flickers again.")
        back(); back(); tap("Files")
        find("More for Repair notes").tap(); tap("Add to a folder"); tap("New folder")
        seen("It starts with \u{201C}Repair notes\u{201D} in it."); shot("doc-new-folder")
        tap("Take the example Flat deposit"); tap("Next"); tap("Start empty")
        reach("From your Library, added on"); shot("doc-new-folder-made")
    }
    /// The screens of the document in the largest text.
    private func documentLargest() {
        relaunchLargest()
        toChats(); tap("Files")
        find("More for Repair notes").tap()
        seen("Add to a folder"); shot("doc-menu-largest")
        tap("Add to a folder")
        seen("Start one with this in it"); shot("doc-folders-largest")
        tap("My laptop repair")
        // The paper went in at the normal size, so the line under it is the one for a paper that is in the folder already.
        seen("This paper is in the folder already."); shot("doc-kept-largest")
        app.buttons["Close"].firstMatch.tap()
        back()
        tap("My laptop repair")
        seen("KL-4471902"); shot("doc-folder-top-largest")
        reach("From your Library, added on")
        seen("Repair notes"); shot("doc-in-folder-largest")
        let paper = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Repair notes")).firstMatch
        for _ in 0..<12 { if paper.exists, paper.isHittable, paper.frame.midY < app.frame.height * 0.8 { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(paper.isHittable, "Repair notes is not on the screen")
        paper.tap()
        seen("Case KL-4471902. The screen flickers again.")
    }

    // MARK: Papers

    /// The offer of folders.json, as a PDF that came with the last mail, and what a model reads in it.
    private func offer() throws -> (file: MailStandIn.File, read: Case) {
        let at = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "folders", withExtension: "json")), doc = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: at)) as? [String: Any])
        let c = try XCTUnwrap((doc["papers"] as? [[String: Any]])?.first), last = try XCTUnwrap((doc["later"] as? [[String: Any]])?.first)
        let text = c["text"] as? String ?? ""
        let pdf = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { r in
            r.beginPage()
            (text as NSString).draw(in: CGRect(x: 60, y: 60, width: 475, height: 700), withAttributes: [.font: UIFont.systemFont(ofSize: 15)])
        }
        return (.init(name: "offer.pdf", type: "application/pdf", data: pdf), Case(c.merging(["subject": "offer.pdf", "date": last["date"] ?? ""]) { _, b in b }))
    }
    /// A photo of a page, for the camera.
    private func photo(_ lines: [String]) throws -> String {
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor(white: 0.95, alpha: 1).setFill(); c.fill(box)
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 130, y: 150 + i * 56), withAttributes: [.font: UIFont.systemFont(ofSize: 28)]) }
        }.write(to: file)
        return file.path()
    }

    /// The offer of a mail is kept and read on the phone, a photo of a receipt is put in, and the folder becomes one PDF.
    func testPapersAreKeptReadAndShared() throws {
        try papers()
        papersLargest()
    }
    private func papers() throws {
        let (file, read) = try offer()
        app.launchEnvironment["CABOOSE_CAMERA"] = try photo(["Kestrel Laptops", "Receipt 5512", "Price 1,149.00 euros"])
        try start(files: [file], more: [read])
        find("Keep this folder").tap()
        seen("The screen is late.")
        let asked = expectation(for: NSPredicate { _, _ in self.server.chats.contains { $0.body.contains("subject: offer.pdf") && $0.body.contains("Offer 2027-118") } }, evaluatedWith: nil)
        // The PDF is read on the phone before its words go to the server.
        wait(for: [asked], timeout: slowPatience)
        reach("offer")
        shot("papers")
        XCTAssert(server.chats.contains { $0.body.contains(#"file=\"attached\""#) && $0.body.contains("subject: offer.pdf") && $0.body.contains("Offer 2027-118") }, "the server reads the words of the paper")
        XCTAssertFalse(server.chats.contains { $0.body.contains("JVBERi") }, "and never the file")
        find("More for the paper offer").tap(); tap("What it says")
        seen("Offer 2027-118")
        shot("paper-words")
        back()
        find("Add a paper").tap()
        shot("paper-add")
        tap("Camera")
        // The iPhone reads the photo first, which a slow machine takes a while for.
        XCTAssert(app.staticTexts["Putting the paper in"].firstMatch.waitForNonExistence(timeout: slowPatience))
        reach("Scan of")
        shot("paper-scan")
        tap("More for this folder"); tap("Share as PDF")
        seen("Papers at the end")
        let pick = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'offer.pdf'")).firstMatch
        for _ in 0..<10 { if pick.exists, pick.isHittable, pick.frame.midY < app.frame.height * 0.72 { break }; app.swipeUp(velocity: .slow) }
        pick.tap()
        shot("share")
        tap("Look at it")
        seen("It is still only on this iPhone.")
        shot("share-look")
    }
    /// The papers, the ways to add one and the PDF in the largest text.
    private func papersLargest() {
        relaunchLargest()
        openFolder()
        reach("offer"); shot("papers-largest")
        find("More for the paper offer").tap(); tap("What it says")
        seen("Offer 2027-118"); shot("paper-words-largest")
        back()
        find("Add a paper").tap()
        reachable("Camera"); shot("paper-add-largest")
        app.buttons["Close"].firstMatch.tap()
        XCTAssert(button("Camera").waitForNonExistence(timeout: patience))
        top(); reach("Scan of"); shot("paper-scan-largest")
        tap("More for this folder"); tap("Share as PDF")
        seen("Papers at the end")
        let pick = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'offer.pdf'")).firstMatch
        for _ in 0..<10 { if pick.exists, pick.isHittable, pick.frame.midY < app.frame.height * 0.72 { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(pick.isHittable, "the offer can be picked"); shot("share-largest")
        tap("Look at it")
        seen("It is still only on this iPhone."); shot("share-look-largest")
    }

    /// The person asks about two mails of the claim in two messages, and the answers read them. A question in a chat about a folder is answered.
    nonisolated private static func asks(_ r: StandIn.Request, _ all: [Case]) -> StandIn.Reply {
        let messages = (try? JSONSerialization.jsonObject(with: Data(r.body.utf8)) as? [String: Any])?["messages"] as? [[String: Any]] ?? []
        let role = messages.last?["role"] as? String ?? "", text = messages.last?["content"] as? String ?? ""
        if role == "user", text.hasPrefix("What does the first mail say?") { return .call("email_read", #"{"id":"1-i1"}"#) }
        if role == "user", text.hasPrefix("And the one from 21 December?") { return .call("email_read", #"{"id":"1-i4"}"#) }
        if role == "tool" { return .words("It says the repair goes on.") }
        if role == "user", text.hasPrefix("When is it ready?") { return .words("By Tuesday 5 January 2027, says the folder.") }
        return reply(r, all)
    }

    /// Two mails of one matter in two answers bring the line under the second. Its Yes leads to the card, and the page to a chat about the
    /// folder, which stands above the text box and goes with the question.
    func testTheLineOffersAFolderThatAChatAsks() throws {
        try offerAndAsk()
        offerAndAskLargest()
    }
    private func offerAndAsk() throws {
        try start(false, reply: Self.asks)
        say("What does the first mail say?")
        seen("It says the repair goes on.")
        XCTAssertFalse(button("Make a folder").exists, "one mail is no matter")
        say("And the one from 21 December?")
        seen("Keep track of this?")
        shot("offer")
        find("Make a folder").tap()
        seen("Not kept yet")
        XCTAssert(button("Make a folder").waitForNonExistence(timeout: patience))
        find("Keep this folder").tap()
        seen("The screen is late.")
        shot("page")
        find("Ask about this").tap()
        seen("About this folder: Laptop repair")
        shot("strip")
        say("When is it ready?")
        seen("By Tuesday 5 January 2027, says the folder.")
        XCTAssert(server.chats.contains { $0.body.contains("When is it ready?") && $0.body.contains("The user is asking about this folder of theirs.") }, "the card goes with the question")
        shot("asked")
        tap("Remove the folder from this chat")
        XCTAssert(button("About this folder").waitForNonExistence(timeout: patience))
    }
    /// The page, the chat about it and the chats of the flow in the largest text. The line under the second answer goes once the folder is
    /// made, so the answers it stood under take its place.
    private func offerAndAskLargest() {
        relaunchLargest()
        openFolder()
        shot("page-largest")
        find("Ask about this").tap()
        seen("About this folder: Laptop repair")
        let strip = button("About this folder"), box = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
        XCTAssert(strip.isHittable && box.isHittable, "the folder and the text box are both on the screen")
        XCTAssertLessThan(strip.frame.minY, box.frame.minY, "the folder stands above the text box")
        reachable("Remove the folder from this chat")
        shot("strip-largest")
        toChats(); find("What does the first mail say?").tap()
        reach("It says the repair goes on."); shot("offer-largest")
        toChats(); find("When is it ready?").tap()
        reach("By Tuesday 5 January 2027, says the folder."); shot("asked-largest")
    }

    // MARK: Many mails

    /// A repair with 31 invented mails: a conversation of 13 with an automatic reply in it, the same photo in six mails, a parcel mail with a
    /// logo in it, and a few more. The days lie before today, one mail a day.
    private func many() throws -> (cases: [Case], each: [Int: [MailStandIn.File]]) {
        let shop = "service@pinecrest.example", name = "Pinecrest Laptops", case_ = "PC-30418", sort: [String: Any] = ["fits": "yes", "number": "PC-30418"]
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "d MMMM yyyy"
        let day = DateFormatter(); day.locale = Locale(identifier: "en_US_POSIX"); day.dateFormat = "yyyy-MM-dd"
        let ready = Date.now + 3 * 86_400
        func at(_ n: Int) -> Date { Calendar.current.date(bySettingHour: 10, minute: 0, second: 0, of: .now - Double(n) * 86_400)! }
        var out: [[String: Any]] = [], each: [Int: [MailStandIn.File]] = [:], back = 33
        /// One mail, `mine` from the person, as the next day.
        @discardableResult func add(_ subject: String, _ text: String, mine: Bool = false, id: String, refs: [String] = [], headers: String = "", entries: [[String: Any]] = [], files: [MailStandIn.File] = []) -> String {
            back -= 1
            var m: [String: Any] = ["date": ISO8601DateFormatter().string(from: at(back)), "subject": subject, "messageId": "<\(id)@mail.example>", "text": text, "sort": sort, "entries": entries]
            if !refs.isEmpty { m["references"] = refs.map { "<\($0)@mail.example>" }.joined(separator: " "); m["headers"] = headers + "In-Reply-To: <\(refs.last!)@mail.example>\n" } else { m["headers"] = headers }
            if mine { m["from"] = "alex@gmail.com"; m["name"] = "Alex Example"; m["to"] = shop } else { m["from"] = shop; m["name"] = name; m["auth"] = "pass" }
            out.append(m)
            if !files.isEmpty { each[out.count] = files }
            return f.string(from: at(back))
        }
        // The same photo, sent once and carried by every reply.
        let photo = try picture()
        var prefs = ["p0"]
        add("Photos of the damage, \(case_)", "Here are photos of the hinge.", mine: true, id: "p0", files: [photo])
        for (i, t) in ["Thank you, the photo helps.", "Is this the left side?", "Yes, it is the left one.", "We see the crack now.", "The part is ordered."].enumerated() {
            add("Re: Photos of the damage, \(case_)", t, mine: i % 2 == 1, id: "p\(i + 1)", refs: prefs, files: [photo]); prefs.append("p\(i + 1)")
        }
        let slots = ["You can collect your laptop from Thursday.", "Can I come on Friday after five?", "Friday until six is fine.", "See you on Friday."]
        var srefs: [String] = []
        for (i, t) in slots.enumerated() { add(i == 0 ? "Pick-up slot for \(case_)" : "Re: Pick-up slot for \(case_)", t, mine: i % 2 == 1, id: "s\(i)", refs: srefs); srefs.append("s\(i)") }
        let invoice = try pdf("Invoice 2026-0412 for repair case \(case_): 89.00 euros")
        add("Invoice for repair case \(case_)", "Your invoice is attached.", id: "i0", files: [invoice])
        add("Re: Invoice for repair case \(case_)", "Thank you, I paid it today.", mine: true, id: "i1", refs: ["i0"])
        let logo = MailStandIn.File(name: "logo.png", type: "image/png", data: try XCTUnwrap(UIGraphicsImageRenderer(size: CGSize(width: 40, height: 20)).pngData { c in UIColor.darkGray.setFill(); c.fill(CGRect(x: 0, y: 0, width: 40, height: 20)) }), id: "logo")
        add("Your laptop \(case_) is on its way", "Your parcel with repair case \(case_) is on its way.", id: "l0", files: [logo])
        add("Re: Your laptop \(case_) is on its way", "It arrived, thank you.", mine: true, id: "l1", refs: ["l0"])
        let w = ["Is the repair under warranty?", "Yes, the hinge is under warranty.", "So the invoice is only for the fan?"]
        var wrefs: [String] = []
        for (i, t) in w.enumerated() { add(i == 0 ? "Warranty for \(case_)" : "Re: Warranty for \(case_)", t, mine: i % 2 == 0, id: "w\(i)", refs: wrefs); wrefs.append("w\(i)") }
        let opened = "We opened repair case \(case_) for your laptop. The left hinge is broken."
        var refs = ["r0"], said = opened, last = add("Repair case \(case_)", opened, id: "r0", entries: [["kind": "event", "quote": opened, "words": "The repair case was opened"], ["kind": "number", "quote": opened, "value": case_, "label": "case"]])
        let talk: [(mine: Bool, text: String)] = [
            (true, "Thank you. Do you need the charger too?"), (false, "No, only the laptop. Please pack it well."),
            (true, "It goes out with the courier on Monday."), (false, "The laptop arrived in the workshop today."),
            (true, "Good to hear. How long will it take?"), (false, "About two weeks, the hinge has to be ordered."),
            (true, "Could you also look at the fan? It is loud."), (false, "We will check the fan as well."),
            (true, "Thank you. Is there any news?"), (false, "The hinge came in. We start the repair tomorrow."),
            (true, "Great, thank you for the news."),
        ]
        for (i, t) in talk.enumerated() {
            let id = "r\(i + 1)", marks = ["Re: ", "RE: Re: ", "AW: ", "Re: "][i % 4]
            let quote = said.split(separator: "\n").map { "> \($0)" }.joined(separator: "\n")
            last = add("\(marks)Repair case \(case_)", "\(t.text)\n\nOn \(last), \(t.mine ? name : "Alex Example") wrote:\n\(quote)", mine: t.mine, id: id, refs: refs)
            refs.append(id); said = t.text
            if i == 6 { add("Automatic reply: Re: Repair case \(case_)", "I am out of the office until Monday. Your mail is read then.", id: "away", refs: refs, headers: "Auto-Submitted: auto-replied\n") }
        }
        let ask = "Your laptop will be ready on \(f.string(from: ready)). Please tell us by then if we should clean the keyboard too."
        add("Re: Repair case \(case_)", "\(ask)\n\nOn \(last), Alex Example wrote:\n> \(said)", id: "r12", refs: refs,
            entries: [["kind": "step", "who": "person", "label": "answer", "quote": ask, "words": "Say if the keyboard is cleaned too", "value": day.string(from: ready)]])
        XCTAssertEqual(out.count, 31)
        return (out.map(Case.init), each)
    }
    private func picture() throws -> MailStandIn.File {
        let format = UIGraphicsImageRendererFormat(); format.scale = 1
        let data = UIGraphicsImageRenderer(size: CGSize(width: 480, height: 360), format: format).jpegData(withCompressionQuality: 0.95) { c in
            UIColor(red: 0.55, green: 0.6, blue: 0.65, alpha: 1).setFill(); c.fill(CGRect(x: 0, y: 0, width: 480, height: 360))
            UIColor(white: 0.2, alpha: 1).setFill(); c.fill(CGRect(x: 60, y: 200, width: 360, height: 24))
            UIColor(red: 0.8, green: 0.3, blue: 0.2, alpha: 1).setStroke(); let p = UIBezierPath(); p.move(to: CGPoint(x: 120, y: 190)); p.addLine(to: CGPoint(x: 150, y: 240)); p.lineWidth = 6; p.stroke()
        }
        return .init(name: "hinge.jpg", type: "image/jpeg", data: data)
    }
    private func pdf(_ text: String) throws -> MailStandIn.File {
        let data = UIGraphicsPDFRenderer(bounds: CGRect(x: 0, y: 0, width: 595, height: 842)).pdfData { r in
            r.beginPage(); (text as NSString).draw(in: CGRect(x: 60, y: 60, width: 475, height: 700), withAttributes: [.font: UIFont.systemFont(ofSize: 15)])
        }
        return .init(name: "invoice.pdf", type: "application/pdf", data: data)
    }
    /// The model for many mails: the matter of the line, each mail fits, and where it stands.
    nonisolated private static func manyReply(_ r: StandIn.Request, _ all: [Case]) -> StandIn.Reply {
        if r.body.contains("You tell a person where") { return .words("The hinge is repaired and the laptop is on its way back. Pinecrest asks if they should clean the keyboard too.") }
        if r.body.contains("You read a chat between a person") { return .words(#"{"name":"Laptop repair","search":["Pinecrest","PC-30418"]}"#) }
        return reply(r, all)
    }
    /// Fills the stand-in mailbox and leaves it for the person to connect.
    private func seed() throws {
        let (cases, each) = try many()
        mail = try MailStandIn(password: "abcdefghijklmnop", mails: cases.map(\.raw), each: each, sifts: true)
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        server.on("/v1/chat/completions") { Self.manyReply($0, cases) }
        open()
        back()
    }
    /// The three steps, from the list of chats: the example, the mailbox, how far back, and the page while it gathers.
    private func gather() {
        tap("New folder")
        seen("Step 1 of 3"); shot("new-1")
        tap("Take the example My laptop repair")
        tap("Next")
        seen("Step 2 of 3")
        seen("Caboose can look in your mail once a mailbox is connected."); shot("new-2-none")
        tap("Connect mail"); signIn(); tap("Done")
        XCTAssert(app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Gmail, alex@gmail.com'")).firstMatch.waitForExistence(timeout: patience), "the new mailbox is a switch")
        shot("new-2")
        tap("Look in")
        seen("Step 3 of 3"); seen("How far back?"); shot("new-3")
        tap("Gather")
        seen("Where it stands")
    }

    /// Started from the list in three steps, after connecting mail on the way. The page leads with where it stands, the conversations come
    /// three at first, and the long one opens at its newest mail with the history folded.
    func testManyMailsInThreeSteps() throws {
        try manyMails()
        manyMailsLargest()
    }
    private func manyMails() throws {
        try seed()
        reach("A folder keeps one matter, such as a repair or a trip.")
        shot("chats-empty")
        gather()
        seen("Pinecrest asks if they should clean the keyboard too.")
        shot("folder-top")
        // The numbers to copy stand above the facts.
        seen("31 mails"); reach("31 mails"); shot("summary")
        let summary = app.staticTexts["Where it stands"].firstMatch, ask = button("Ask about this")
        reach("Ask about this")
        // In the largest text the question can push the panel off the top, which still puts it first.
        if summary.exists { XCTAssertLessThan(summary.frame.minY, ask.frame.minY, "where it stands comes before the question") }
        top()
        seen("31 mails")
        reach("Show all 6")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Photos of the damage'")).firstMatch.exists, "three conversations at first")
        shot("folder-mails")
        top(); reach("hinge, In 6 mails")
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'In 6 mails'")).firstMatch.exists, "the photo is one paper")
        XCTAssertFalse(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'logo.png'")).firstMatch.exists, "a logo is no paper")
        shot("folder-papers")
        reach("Show all 6"); find("Show all 6").tap()
        reach("Photos of the damage")
        top()
        find("Repair case PC-30418").tap()
        seen("Please tell us by then if we should clean the keyboard too.")
        XCTAssert(button("Show quoted text").waitForExistence(timeout: patience))
        let quoted = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Quote: Great, thank you for the news.'")).firstMatch
        shot("conversation")
        XCTAssertFalse(quoted.exists, "the history is folded")
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] 'automatic reply'")).firstMatch.exists)
        button("Show quoted text").tap()
        XCTAssert(quoted.waitForExistence(timeout: patience))
        reach("Quote: Great, thank you for the news.")
        shot("conversation-quote")
    }
    /// The page, the long conversation and the three steps in the largest text. The list is no longer empty once the folder is there, so
    /// the steps start from New folder at its top, and they end before Gather, which would make a second folder.
    private func manyMailsLargest() {
        relaunchLargest()
        // The folder is named by the stand-in model or after the example.
        openFolder(app.buttons.matching(NSPredicate(format: "label ==[c] 'Laptop repair' OR label ==[c] 'My laptop repair'")).firstMatch)
        seen("Where it stands"); shot("folder-top-largest")
        reach("31 mails"); shot("summary-largest")
        let summary = app.staticTexts["Where it stands"].firstMatch, ask = button("Ask about this")
        reach("Ask about this")
        // The question can push the panel off the top, which still puts it first.
        if summary.exists { XCTAssertLessThan(summary.frame.minY, ask.frame.minY, "where it stands comes before the question") }
        top(); reach("Show all 6"); shot("folder-mails-largest")
        top(); reach("hinge, In 6 mails"); shot("folder-papers-largest")
        top(); find("Repair case PC-30418").tap()
        seen("Please tell us by then if we should clean the keyboard too.")
        XCTAssert(button("Show quoted text").waitForExistence(timeout: patience))
        shot("conversation-largest")
        find("Show quoted text").tap()
        reach("Quote: Great, thank you for the news."); shot("conversation-quote-largest")
        toChats(); tap("New folder")
        seen("Step 1 of 3"); shot("new-1-largest")
        tap("Take the example My laptop repair")
        tap("Next")
        seen("Step 2 of 3")
        XCTAssert(app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Gmail, alex@gmail.com'")).firstMatch.waitForExistence(timeout: patience), "the mailbox is a switch")
        shot("new-2-largest")
        tap("Look in")
        seen("Step 3 of 3"); seen("How far back?"); shot("new-3-largest")
        reachable("Gather")
    }

    /// A mail page at the largest text: the bar says Mail, and the subject is a heading that wraps and is shown whole.
    func testMailPageAtTheLargestText() {
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = "relay"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        app.launch()
        seen("Townname Trip December 2026")
        let row = app.staticTexts["Your booking 4400112233 is confirmed"].firstMatch
        for _ in 0..<14 where !(row.isHittable && row.frame.midY < app.frame.height * 0.8) { app.swipeUp() }
        row.tap()
        XCTAssert(app.navigationBars["Mail"].waitForExistence(timeout: patience))
        let subject = app.staticTexts["Your booking 4400112233 is confirmed"].firstMatch
        XCTAssert(subject.waitForExistence(timeout: patience))
        XCTAssertGreaterThan(subject.frame.height, 80, "the subject wraps on more than one line")
        XCTAssertLessThanOrEqual(subject.frame.maxX, app.frame.width, "and stays inside the screen")
        XCTAssertFalse(subject.label.contains("\u{2026}"))
    }

    private func openMailPage(_ seed: String, large: Bool = false) {
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        let row = app.staticTexts[seed == "mailcar" ? "Your booking 4400112233 is confirmed" : "Your stay at Hotel Example is booked"].firstMatch
        seen(seed == "mailcar" ? "Car to Exampletown" : "Stay in Sampletown")
        for _ in 0..<14 where !(row.isHittable && row.frame.midY < app.frame.height * 0.8) { app.swipeUp() }
        XCTAssert(row.isHittable)
        row.tap()
        XCTAssert(app.navigationBars["Mail"].waitForExistence(timeout: patience))
    }

    /// The card is the first thing of a kept mail: its rows come before the mail, and the mail is in its shape with the small print folded.
    func testMailCardFirst() {
        openMailPage("mailcar")
        let card = app.staticTexts["What this mail adds"].firstMatch, mail = app.staticTexts["The mail"].firstMatch
        XCTAssert(card.waitForExistence(timeout: patience))
        for _ in 0..<6 where !mail.exists { app.swipeUp() }
        XCTAssertLessThan(card.frame.minY, mail.frame.minY == 0 ? .infinity : mail.frame.minY)
        XCTAssert(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Pick-up, Sun 27 Dec 2026, 10:00'")).firstMatch.exists, "the row says the time that the trip uses")
        XCTAssert(app.staticTexts["The text of the mail says 11:00. The booking details sent with it say 10:00, which Caboose uses."].exists)
        XCTAssert(app.buttons["Copy booking number"].exists)
        XCTAssert(app.buttons["Map"].exists)
        XCTAssert(app.buttons["Show the whole mail"].exists)
        XCTAssert(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Small print and links, '")).firstMatch.exists)
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'All rights reserved'")).firstMatch.exists, "the small print is folded")
    }

    /// One tap shows every word of the mail, in place of its shape.
    func testWholeMail() {
        openMailPage("mailhotel")
        let whole = app.buttons["Show the whole mail"]
        for _ in 0..<8 where !whole.isHittable { app.swipeUp() }
        whole.tap()
        XCTAssert(app.staticTexts["The whole mail"].waitForExistence(timeout: patience))
        XCTAssert(app.buttons["Hide the whole mail"].exists)
    }
    private func launchFolders(_ large: Bool = false, _ theme: String = "light") {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_FOLDERS": "thirty", "CABOOSE_SEED_THEME": theme]
        app.launch()
    }

    /// With 30 folders the chats stay in sight at normal text and All folders leads to the page.
    func testThirtyFoldersLeaveTheChatsInSight() {
        launchFolders()
        seen("All folders")
        let chat = button("Boiler service quote")
        XCTAssert(chat.waitForExistence(timeout: patience), "the first chat is on the first screen")
        XCTAssertTrue(chat.isHittable)
        app.terminate()
        launchFolders(true)
        tap("All folders")
        seen("Open")
    }

    func testAllFoldersOpensThePage() {
        launchFolders()
        tap("All folders")
        seen("Open \u{00B7} 30")
        seen("Folder 01")
    }

}
