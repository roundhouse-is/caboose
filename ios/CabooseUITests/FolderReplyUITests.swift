import XCTest

/// An invented new job folder with two open steps: e-sign the contract, and answer whether to join onboarding in Hamburg or send the
/// hardware to Munich. The test shows both cards and both Timetable rows, then replies from the folder: choose an option, read the draft,
/// and see the send gate. A second test keeps the no-send fallback in light and dark, normal and largest text.
final class FolderReplyUITests: ScreenTest {
    private var mail: MailStandIn!

    private var shotsFolder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "reply-iphone-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
    }
    private func raw(_ subject: String, _ from: String, _ name: String, _ days: Int, _ id: String, _ body: String) -> String {
        let at = Date.now + Double(days) * 86_400
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "EEE, d MMM yyyy HH:mm:ss Z"
        return "From: \(name) <\(from)>\nTo: alex@gmail.com\nSubject: \(subject)\nMessage-ID: <\(id)>\nDate: \(f.string(from: at))\nContent-Type: text/plain; charset=utf-8\n\n\(body)\n"
    }
    nonisolated private static func day(_ days: Int) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "yyyy-MM-dd"
        return f.string(from: .now + Double(days) * 86_400)
    }
    nonisolated private static func longDay(_ days: Int) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "EEEE d MMMM yyyy"
        return f.string(from: .now + Double(days) * 86_400)
    }

    /// Answers as the stand-in model for the two mails and the reply draft.
    nonisolated private static func reply(_ r: StandIn.Request) -> StandIn.Reply {
        func json(_ o: Any) -> String { String(decoding: (try? JSONSerialization.data(withJSONObject: o)) ?? Data(), as: UTF8.self) }
        if r.body.contains("You read a chat between a person") { return .words(#"{"name":"New job","search":["Northwind"]}"#) }
        if r.body.contains("You give the matter of a mail a name") { return .words(#"{"name":"New job","number":""}"#) }
        if r.body.contains("You tell a person where") { return .words("Your turn: Let them know about onboarding or hardware, by \(FolderReplyUITests.longDay(1)).") }
        if r.body.contains("You write a reply mail") {
            return .words("Dear Northwind team,\n\nThank you for your message. I will join the onboarding in Hamburg.\n\nKind regards")
        }
        if r.body.contains("You look through what a search found") {
            let count = r.body.components(separatedBy: "<email_data").count - 1
            return .words(json(["mails": (1...max(1, count)).map { ["mail": "\($0)", "fits": "yes", "number": ""] }]), chunk: 400)
        }
        if r.body.contains("You read mails for a folder") {
            var entries: [[String: Any]] = []
            let chunks = r.body.components(separatedBy: "<email_data").dropFirst()
            for (idx, chunk) in chunks.enumerated() {
                let m = "\(idx + 1)"
                if chunk.contains("e-sign the employment contract") {
                    let quote = "Please e-sign the employment contract by \(FolderReplyUITests.longDay(12))."
                    entries.append(["mail": m, "kind": "todo", "who": "owner", "label": "send", "words": "E-sign the employment contract", "last_day": FolderReplyUITests.day(12), "quote": quote, "reply": false])
                } else if chunk.contains("onboarding session") {
                    let quote = "Can you let us know by \(FolderReplyUITests.longDay(1)) whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich?"
                    entries.append(["mail": m, "kind": "todo", "who": "owner", "label": "answer", "words": "Let them know about onboarding or hardware", "last_day": FolderReplyUITests.day(1), "quote": quote, "reply": true,
                                    "options": [["words": "Join in Hamburg", "quote": "joining us in Hamburg for the onboarding session"], ["words": "Send the hardware to Munich", "quote": "send your hardware package to your address in Munich"]]])
                }
            }
            return .words(json(["entries": entries]), chunk: 400)
        }
        if r.body.contains("Keep track of") {
            return r.body.contains(#""role":"tool""#) ? .words("I started a folder for your new job.") : .call("folder", #"{"action":"start","name":"New job","search":"Northwind"}"#)
        }
        return .words("Okay.")
    }

    /// Connects the stand-in mailbox, starts the folder and keeps it.
    private func start(sends: Bool) throws {
        let contract = raw("Your employment contract", "hr@northwind-jobs.example", "Northwind", -2, "contract@northwind-jobs.example", "Please e-sign the employment contract by \(FolderReplyUITests.longDay(12)).")
        let question = raw("Onboarding in Hamburg or hardware in Munich", "hr@northwind-jobs.example", "Northwind", -1, "onboarding@northwind-jobs.example",
                           "Can you let us know by \(FolderReplyUITests.longDay(1)) whether you are joining us in Hamburg for the onboarding session or whether we should send your hardware package to your address in Munich? Please tell us so we can send it in time.")
        mail = try MailStandIn(password: "abcdefghijklmnop", mails: [contract, question], sifts: true)
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        server.on("/v1/chat/completions") { r in FolderReplyUITests.reply(r) }
        open(); openSettings(); openAddMail()
        write("alex@gmail.com", into: mailAddressField); tap("Continue"); tap("I have one already")
        app.secureTextFields["App password"].tap(); app.typeText("abcd efgh ijkl mnop"); tap("Connect")
        if sends {
            seen("What Caboose may do")
            let send = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Send'")).firstMatch
            send.switches.firstMatch.tap()
            XCTAssertEqual(send.value as? String, "1")
        }
        tapSheetDone()
        seen(sends ? "Reads and sends" : "Connected")
        app.buttons["Done"].tap(); app.buttons["New chat"].tap()
        say("Keep track of my new job")
        seen("Not kept yet")
        find("Keep this folder").tap()
        seen("Let them know about onboarding or hardware")
    }
    private func find(_ start: String, maxY: Double = 0.85) -> XCUIElement {
        let b = button(start)
        for _ in 0..<16 { if b.exists, b.isHittable, b.frame.midY > 20, b.frame.midY < app.frame.height * maxY { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(b.exists, "\(start) is not on the screen")
        return b
    }
    private func back() { app.buttons["BackButton"].firstMatch.tap() }
    private func waitGone(_ text: String) { XCTAssert(app.staticTexts[text].firstMatch.waitForNonExistence(timeout: patience), "\(text) still on the screen") }

    private func openReply() {
        tapFirst(button("Reply: Let them know"), until: button("Join in Hamburg"))
    }
    /// Back to the Chats list, and down to its Timetable row: drags the middle of the screen to avoid the tall bottom bar at AX5.
    private func toChats() {
        let gear = app.navigationBars.buttons["Settings"].firstMatch
        for _ in 0..<4 where !gear.exists {
            let b = app.buttons["BackButton"].firstMatch
            if b.exists && b.isHittable { b.tap(); _ = gear.waitForExistence(timeout: 2) } else { break }
        }
        XCTAssert(gear.waitForExistence(timeout: patience), "Chats is not on the screen")
        let t = button("Timetable")
        let topBound: CGFloat = 110
        let bottomBound = app.frame.height - 180
        for step in 0..<24 {
            if t.exists {
                if t.isHittable && t.frame.minY >= topBound && t.frame.maxY <= bottomBound { return }
                let (from, to) = t.frame.minY < topBound ? (0.35, 0.55) : (0.55, 0.35)
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: from)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: to)))
            } else {
                let (from, to) = step < 10 ? (0.30, 0.65) : (0.60, 0.30)
                app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: from)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: to)))
            }
        }
        XCTAssert(t.waitForExistence(timeout: patience) && t.isHittable, "Timetable is not on the screen")
    }
    /// Reopens New job from Chats, opening All folders when Your turn hides it from the home shelf (Slice 19).
    private func openNewJob() {
        let folder = button("New job"), all = button("All folders")
        for step in 0..<20 {
            if folder.exists && folder.isHittable { folder.tap(); break }
            if all.exists && all.isHittable {
                all.tap()
                for _ in 0..<12 {
                    if folder.exists && folder.isHittable { break }
                    app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.60)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.30)))
                }
                XCTAssert(folder.waitForExistence(timeout: patience), "New job is not on the Folders page")
                folder.tap()
                break
            }
            let (from, to) = step < 10 ? (0.60, 0.30) : (0.30, 0.65)
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: from)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: to)))
        }
        XCTAssert(app.buttons["Reply: Let them know about onboarding or hardware"].waitForExistence(timeout: patience), "New job did not open")
    }

    func testReplyFromTimetableWithTwoOpenSteps() throws {
        try start(sends: true)
        let summary = "2 open steps. Your turn: Let them know about onboarding or hardware, by \(FolderReplyUITests.longDay(1))."
        XCTAssert(app.staticTexts[summary].waitForExistence(timeout: patience), "the summary names open steps once")
        XCTAssertFalse(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'open steps. Two steps'")).firstMatch.exists, "the count is not said twice")
        XCTAssert(app.buttons["Reply: Let them know about onboarding or hardware"].exists)
        shot("reply-folder-light-normal")
        // Both steps are rows on the Timetable.
        toChats()
        tapFirst(button("Timetable"), until: button("Reply"))
        seen("E-sign the employment contract")
        seen("Let them know about onboarding or hardware")
        shot("reply-timetable-light-normal")
        // Back to the folder and its reply.
        back()
        openNewJob()
        openReply()
        seen("Send the hardware to Munich"); seen("Something else")
        shot("reply-options-light-normal")
        tap("Join in Hamburg"); tap("Write")
        seen("Change the choice")
        let draftField = app.textViews["Mail"].exists ? app.textViews["Mail"] : app.textFields["Mail"]
        XCTAssertTrue((draftField.value as? String ?? "").contains("Dear Northwind"), "the draft wrote the answer")
        settled(draftField)
        shot("reply-draft-light-normal")
        seen("From")
        let toField = app.textFields["To"].exists ? app.textFields["To"] : app.textViews["To"]
        XCTAssertEqual(toField.value as? String, "hr@northwind-jobs.example", "the sheet names the sender it answers")
        XCTAssertTrue(app.buttons["Send it"].waitForExistence(timeout: patience), "the sheet's button sends it")
        XCTAssertTrue(app.buttons["Always for this tool"].exists, "Always for this tool stays on the sheet")
        tap("Send it")
        XCTAssertFalse(app.staticTexts["Send this email?"].waitForExistence(timeout: 2), "no second gate for a mail just read")
        seen("Sent")
        XCTAssertEqual(mail.sent.count, 1, "the reply went out")
    }

    /// The same folder with Send off in all four appearances, for the fallback.
    func testNoSendFallbackInFourAppearances() throws {
        let variants = [("light", "normal", "UICTContentSizeCategoryL"), ("dark", "normal", "UICTContentSizeCategoryL"), ("light", "largest", "UICTContentSizeCategoryAccessibilityXXXL"), ("dark", "largest", "UICTContentSizeCategoryAccessibilityXXXL")]
        for v in variants {
            app.terminate()
            XCUIDevice.shared.appearance = v.0 == "dark" ? .dark : .light
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", v.2]
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            app.launchEnvironment["CABOOSE_UNDO_SECONDS"] = "15"
            try start(sends: false)
            let tag = "\(v.0)-\(v.1)"
            seen("2 open steps. Your turn: Let them know about onboarding or hardware, by \(FolderReplyUITests.longDay(1)).")
            seen("Let them know about onboarding or hardware")
            shot("reply-folder-\(tag)")
            toChats()
            tapFirst(button("Timetable"), until: button("Reply"))
            seen("E-sign the employment contract")
            shot("reply-timetable-\(tag)")
            back()
            openNewJob()
            openReply()
            shot("reply-options-\(tag)")
            tap("Join in Hamburg"); tap("Write")
            seen("Change the choice")
            seen("Sending is off for this mailbox. Turn it on in Connections.")
            shot("reply-nosend-\(tag)")
        }
    }
}
