import XCTest

/// Adding a mailbox with an app password, finding and reading a mail, and sending one once that is allowed.
final class MailUITests: ScreenTest {
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    func testAMailboxIsAddedSearchedAndSentFrom() throws {
        let mail = try MailStandIn(password: "abcdefghijklmnop", "From: Dana <dana@friends.example>\nTo: alex@gmail.com\nSubject: Soup on Friday\nDate: Fri, 11 Dec 2026 10:00:00 +0000\n\nShall I bring bread?\n")
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        server.add(.call("email_search", #"{"from":"dana"}"#), .call("email_read", #"{"id":"1-i1"}"#), .words("Dana asks whether to bring bread."),
                   .call("email_send", #"{"to":"dana@friends.example","subject":"Re: Soup on Friday","body":"Yes please.","reply_to_id":"1-i1"}"#), .words("It is on its way."))
        open()
        openSettings()
        openAddMail()
        write("alex@gmail.com", into: mailAddressField)
        tap("Continue")
        tap("I have one already")
        app.secureTextFields["App password"].tap(); app.typeText("wrongwrongwrongw")
        tap("Connect")
        seen("refused the password")
        tap("Try again")
        app.secureTextFields["App password"].tap(); app.typeText("abcd efgh ijkl mnop")
        tap("Connect")
        seen("What Caboose may do")
        XCTAssertEqual(app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Send'")).firstMatch.value as? String, "0", "sending is off at first")
        tapSheetDone()
        seen("Connected")
        app.buttons["Done"].tap()
        app.buttons["New chat"].tap()

        say("What does Dana want?")
        seen("Dana asks whether to bring bread.")
        XCTAssertFalse(mail.commands.contains { $0.contains("STORE") || $0.hasPrefix("SELECT") }, "reading changes nothing in the mailbox")
        XCTAssertFalse(try XCTUnwrap(server.chats.first).body.contains("email_send"), "a tool that is off is not offered")

        openSettings()
        tap("Connections")
        tap("alex@gmail.com")
        let send = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Send'")).firstMatch
        XCTAssert(send.waitForExistence(timeout: patience))
        send.switches.firstMatch.tap()
        if (send.value as? String) != "1" { send.tap() }
        let ask = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Ask about addresses from mail")).firstMatch
        if !ask.waitForExistence(timeout: 5) { app.swipeUp() }
        seen("Ask about addresses from mail")
        app.buttons["BackButton"].firstMatch.tap()
        app.buttons["Done"].tap()
        tap("What does Dana want?")

        say("Tell her yes")
        seen("From: alex@gmail.com")
        XCTAssert(mail.sent.isEmpty, "nothing goes out before the answer")
        app.buttons["Allow once"].tap()
        seen("It is on its way.")
        XCTAssertEqual(mail.sent.count, 1)
        XCTAssert(mail.sent[0].contains("To: dana@friends.example\r\nSubject: Re: Soup on Friday") && mail.sent[0].contains(Data("Yes please.".utf8).base64EncodedString()))
    }

    /// A mail names its attachment, and the file is loaded only when the question is about it.
    func testAnAttachmentIsOpenedWhenAskedAbout() throws {
        let page = CGRect(x: 0, y: 0, width: 595, height: 842)
        let lease = UIGraphicsPDFRenderer(bounds: page).pdfData { c in
            c.beginPage()
            ("The lease ends on 31 March 2027. Notice: three months." as NSString).draw(at: CGPoint(x: 60, y: 80), withAttributes: [.font: UIFont.systemFont(ofSize: 16)])
        }
        let mail = try MailStandIn(password: "abcdefghijklmnop", "From: Dana <dana@friends.example>\nTo: alex@gmail.com\nSubject: The flat\nDate: Fri, 11 Dec 2026 10:00:00 +0000\n\nThe lease is attached.\n",
                                   files: [.init(name: "Lease.pdf", type: "application/pdf", data: lease)])
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        server.add(.call("email_read", #"{"id":"1-i1"}"#), .words("Dana sent the lease."), .call("email_read", #"{"id":"1-i1","attachment":"Lease.pdf"}"#), .words("It ends on 31 March 2027."))
        open(); openSettings(); openAddMail()
        write("alex@gmail.com", into: mailAddressField); tap("Continue"); tap("I have one already")
        app.secureTextFields["App password"].tap(); app.typeText("abcd efgh ijkl mnop"); tap("Connect"); tapSheetDone()
        seen("Connected")
        app.buttons["Done"].tap(); app.buttons["New chat"].tap()

        say("What did Dana send?")
        seen("Dana sent the lease.")
        XCTAssertFalse(mail.commands.contains { $0.contains("PEEK[2]") }, "nothing is loaded to name it")
        say("When does the lease end?")
        seen("It ends on 31 March 2027.")
        XCTAssert(mail.commands.contains { $0.contains("PEEK[2]") } && server.chats[3].body.contains("Notice: three months."))
        shot("mail-attachment")
    }

    /// Gmail's password is made in Safari. Coming back, by the hand-off, from the Home Screen or after iOS closed Caboose, finds the same
    /// step and address. Closing the setup ends it.
    func testGmailSetupSurvivesLeavingTheApp() {
        open(); openSettings(); openAddMail()
        write("alex@gmail.com", into: mailAddressField)
        tap("Continue")
        tap("Open Google app passwords")
        XCTAssert(app.wait(for: .runningBackground, timeout: patience), "Safari did not open")
        app.activate()
        seen("Have you copied it?")
        XCUIDevice.shared.press(.home)
        XCTAssert(app.wait(for: .runningBackground, timeout: patience))
        app.activate()
        seen("Have you copied it?")
        XCUIDevice.shared.press(.home)
        XCTAssert(app.wait(for: .runningBackground, timeout: patience))
        app.terminate()
        app.launchEnvironment["CABOOSE_FRESH"] = nil
        app.launch()
        seen("Have you copied it?")
        tap("Back")
        seen("Sign in to Google as alex@gmail.com")
        tap("Back")
        tap("Close")
        app.terminate()
        app.launch()
        seen("What are we working on?")
        XCTAssertFalse(mailAddressField.exists, "a closed setup does not come back")
    }

    /// Shows the address step for Gmail, Outlook, Kagi, Proton (nothing to tap), and the Microsoft sign-in screen.
    func testAddAccountAddressAndMicrosoftSignIn() {
        let cases: [(seed: String, waitFor: String, name: String, proton: Bool)] = [
            ("address:sam@gmail.com", "Gmail", "address-gmail", false),
            ("address:sam@outlook.com", "Outlook", "address-outlook", false),
            ("address:sam@kagimail.com", "Kagi Mail", "address-kagi", false),
            ("address:sam@proton.me", "Proton Bridge", "address-proton", true),
            ("microsoft:sam@outlook.com", "Allow sending", "microsoft-signin", false),
        ]
        for c in cases {
            app.launchEnvironment["CABOOSE_MAIL_ADD_SEED"] = c.seed
            app.launch()
            seen(c.waitFor)
            if c.proton {
                XCTAssertFalse(app.buttons["Continue"].exists, "Proton must offer nothing to tap")
                XCTAssertFalse(app.buttons["Sign in with Microsoft"].exists, "Proton must offer nothing to tap")
            }
            if c.seed.hasPrefix("microsoft:") {
                seen("Asks you before each mail")
                seen("Other ways to sign in")
                XCTAssertFalse(app.buttons["Use my own Microsoft client"].exists)
            }
            shot(c.name)
            if c.seed.hasPrefix("microsoft:") {
                tap("Other ways to sign in")
                seen("organisations whose IT requires their own app registration")
            }
            app.terminate()
        }
    }
}
