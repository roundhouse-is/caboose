import XCTest

/// The order of the buttons of the Rename folder sheet.
final class FolderRenameUITests: ScreenTest {
    private var mail: MailStandIn!

    nonisolated private static func renameReply(_ r: StandIn.Request) -> StandIn.Reply {
        func json(_ o: Any) -> String { String(decoding: (try? JSONSerialization.data(withJSONObject: o)) ?? Data(), as: UTF8.self) }
        if r.body.contains("You read a chat between a person") { return .words(#"{"name":"Employment contract","search":["contract"]}"#) }
        if r.body.contains("You look through what a search found") { return .words(json(["mails": [["mail": "1", "fits": "yes", "number": ""]]]), chunk: 400) }
        if r.body.contains("You read mails for a folder") { return .words(json(["entries": []]), chunk: 400) }
        if r.body.contains("Keep track of") {
            return r.body.contains(#""role":"tool""#) ? .words("Noted.") : .call("folder", #"{"action":"start","name":"Employment contract","search":"contract"}"#)
        }
        return .words("Okay.")
    }
    private func openRename() throws {
        let at = Date.now - 86_400
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "EEE, d MMM yyyy HH:mm:ss Z"
        let raw = "From: Desk <desk@example.org>\nTo: alex@gmail.com\nSubject: Your employment contract\nMessage-ID: <contract@example.org>\nDate: \(f.string(from: at))\nContent-Type: text/plain; charset=utf-8\n\nThe employment contract is ready.\n"
        mail = try MailStandIn(password: "abcdefghijklmnop", mails: [raw], sifts: true)
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        server.on("/v1/chat/completions") { Self.renameReply($0) }
        open()
        let back = app.buttons["BackButton"].firstMatch
        XCTAssert(back.waitForExistence(timeout: patience), "the chat goes back to Chats")
        back.tap()
        let gear = app.navigationBars.buttons["Settings"].firstMatch
        XCTAssert(gear.waitForExistence(timeout: patience), "Chats has Settings")
        gear.tap()
        XCTAssert(button("Server").waitForExistence(timeout: patience), "Settings opens")
        openAddMail()
        write("alex@gmail.com", into: mailAddressField); tap("Continue"); tap("I have one already")
        app.secureTextFields["App password"].tap(); app.typeText("abcd efgh ijkl mnop"); tap("Connect")
        tapSheetDone()
        seen("Connected")
        app.buttons["Done"].tap(); app.buttons["New chat"].tap()
        say("Keep track of my employment contract")
        seen("Not kept yet")
        find("Keep this folder").tap()
        seen("Employment contract")
        tap("More for this folder"); tap("Rename")
        seen("Rename folder")
    }
    private func find(_ start: String) -> XCUIElement {
        let b = button(start)
        for _ in 0..<14 { if b.exists, b.isHittable, b.frame.midY > 20, b.frame.midY < app.frame.height * 0.8 { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(b.exists, "\(start) is not on the screen")
        return b
    }

    func testCancelSitsLeftOfSave() throws {
        try openRename()
        let title = app.staticTexts["Rename folder"].firstMatch
        title.tap()
        XCTAssert(app.keyboards.firstMatch.waitForNonExistence(timeout: patience), "the keyboard goes before the check")
        let cancel = app.buttons["Cancel"].firstMatch
        let save = app.buttons["Save"].firstMatch
        XCTAssert(cancel.waitForExistence(timeout: patience), "Cancel is on the sheet")
        XCTAssert(save.waitForExistence(timeout: patience), "Save is on the sheet")
        XCTAssertLessThan(cancel.frame.midX, save.frame.midX, "Cancel sits left of Save")
    }
}
