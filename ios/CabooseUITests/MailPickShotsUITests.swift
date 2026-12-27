import XCTest

/// The way of a mail into a folder and into a chat, in pictures: the newest, a search, one to read, what goes along, and what stands above the
/// message. The same as `MailPickShotsUiTest` of the Android app. The mailbox is a stand-in and all mails are invented.
final class MailPickShotsUITests: ScreenTest {
    private var mail: MailStandIn!, size = ""

    private static func letter(_ from: String, _ address: String, _ subject: String, _ hours: Double, _ words: String) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "EEE, d MMM yyyy HH:mm:ss Z"
        return "From: \(from) <\(address)>\nTo: Mara <mara@post.example>\nSubject: \(subject)\nMessage-ID: <\(Int(hours))@\(address.split(separator: "@")[1])>\nDate: \(f.string(from: .now - hours * 3_600))\nMIME-Version: 1.0\nContent-Type: text/plain; charset=utf-8\nContent-Transfer-Encoding: 8bit\n\n\(words)\n"
    }
    private func begin(_ size: String, _ seed: String = "mail") throws {
        self.size = size
        XCUIDevice.shared.appearance = .light
        mail = try MailStandIn(password: "abcdefghijklmnop", mails: [
            Self.letter("Harbour Ferries", "tickets@harbour.example", "Your crossing on 14 January", 3, "Hello Mara,\n\nyour crossing from Kornmark to Tejo leaves on Thursday 14 January at 07:40 from pier 3. Please be there 30 minutes before.\n\nYour booking number is HF 48213.\n\nHarbour Ferries"),
            Self.letter("Tejo Rooms", "stay@tejo.example", "Your room is booked", 26, "Dear Mara,\n\nyour room is ready from 15:00.\n\nTejo Rooms"),
            Self.letter("Jonas Müller", "jonas@post.example", "Which ferry do we take?", 50, "Shall we take the early one?"),
            Self.letter("Straßenbahn Café", "tisch@strassenbahn.example", "A table for two on Saturday, by the window as you asked", 74, "We keep the table until 19:30."),
            Self.letter("", "noreply@voltwerk.example", "Your order VW-418833", 100, "Thank you for your order.\nOrder number: VW-418833\nNimbus mini PC N5  229.00 EUR\nTotal 229.00 EUR")],
            each: [1: [.init(name: "Ticket HF 48213.txt", type: "text/plain", data: Data("Seat 14, car deck 2".utf8)), .init(name: "Timetable.txt", type: "text/plain", data: Data("07:40 and 12:10".utf8))]], sifts: true)
        server.on("/v1/chat/completions") { r in
            if seed == "mail-shopping" { return .words(#"{"kind":"order","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"ordered","words":"Thank you for your order.","items":[{"name":"Nimbus mini PC N5","qty":1,"amount":"229.00 EUR"}],"paid":{"amount":"229.00 EUR"}}"#) }
            if r.body.contains("You read mails for a folder") { return .words(#"{"entries":[]}"#) }
            if r.body.contains("came about the ferry"), !r.body.contains(#""role":"tool""#) || r.body.range(of: "came about the ferry")!.lowerBound > r.body.range(of: #""role":"tool""#, options: .backwards)!.lowerBound { return .call("email_search", #"{"limit":10}"#) }
            if r.body.contains("came about the ferry") { return .words("There are 5. Which ferry do we take, asks Jonas.") }
            if r.body.contains("lighthouse tour"), !r.body.contains(#""role":"tool""#) { return .call("email_search", #"{"text":"lighthouse tour"}"#) }
            if r.body.contains("lighthouse tour") { return .words("I found no mail about a lighthouse tour.") }
            return .words("At 07:10. The crossing leaves at 07:40 from pier 3, and they ask you to be there 30 minutes before.")
        }
        app.launchArguments += textSize(size)
        app.launchEnvironment.merge(["CABOOSE_SERVER_URL": server.url, "CABOOSE_LOCK": "off", "CABOOSE_SEED_TIDY": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_MAIL_PORTS": mail.ports]) { $1 }
        app.launch()
    }
    private func shot(_ name: String) { lightAndDark { t in let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "ios-pick-\(name)-\(size)-\(t)"; a.lifetime = .keepAlways; add(a) } }
    private func tick(_ from: String) {
        let b = app.buttons.matching(NSPredicate(format: "label CONTAINS %@ AND NOT (label BEGINSWITH 'Read this mail')", from)).firstMatch
        for _ in 0..<8 where !(b.exists && b.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssert(b.waitForExistence(timeout: patience), "no row \(from)"); above(b); b.tap()
    }
    /// Scrolls until the middle of `b` is not under the button at the foot of the page, which a tap would hit.
    private func above(_ b: XCUIElement) {
        let foot = app.buttons.matching(NSPredicate(format: "label MATCHES 'Add (this|[0-9]+) mails?'")).firstMatch
        for _ in 0..<4 where foot.exists && b.frame.midY > foot.frame.minY - 90 { app.swipeUp(velocity: .slow) }
    }
    private func top() { for _ in 0..<8 where !field.isHittable { app.swipeDown() } }
    private var field: XCUIElement { app.searchFields["Address or subject"].firstMatch }
    private func back() { app.buttons["BackButton"].firstMatch.tap() }

    private func folder() {
        seen("Nothing in here yet"); shot("01-empty-folder")
        tap("Add a mail"); seen("Harbour Ferries"); shot("02-newest")
        tick("Your crossing on 14"); seen("Add 1 mail"); shot("03-one-ticked")
        top(); write("tejo", into: field); seen("Only your mailbox"); shot("04-typing"); field.typeText("\n"); seen("Your room is booked"); shot("04-search")
        top(); tapFirst(app.buttons["Clear"].firstMatch, until: app.staticTexts["Harbour Ferries"].firstMatch)
        write("lighthouse", into: field); field.typeText("\n"); seen("Not in the last"); shot("05-nothing")
        top(); app.buttons["Clear"].firstMatch.tap()
        tap("Read this mail"); seen("pier 3"); shot("06-read")
        tap("Add this mail"); seen("Added 1 mail"); shot("07-added")
        tap("Is a mail missing"); seen("In this folder"); shot("08-there-already")
        // One that is read goes in together with those that are ticked.
        tick("Your room is booked"); tap("Read this mail: Which ferry"); seen("the early one"); tap("Add this mail"); seen("Add 2 mails"); shot("11-both")
        for _ in 0..<6 where !app.buttons["Look further back: Last month"].isHittable { app.swipeUp() }
        shot("12-further")
        app.buttons["Close"].firstMatch.tap()
    }
    private func chat() {
        back(); tap("New chat"); seen("What are we working on?")
        tap("Add to your message"); seen("One or several"); shot("20-add-sheet")
        tap("Mail"); seen("Harbour Ferries"); tap("Read this mail"); seen("Goes along"); shot("21-read-in-chat")
        let more = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Timetable.txt'")).firstMatch; above(more)
        more.tap(); seen("Stays in your mailbox"); back()
        tick("Your crossing on 14"); tick("Your room is booked"); seen("Add 2 mails"); shot("22-ticked-in-chat")
        tap("Add 2 mails"); seen("Harbour Ferries"); shot("23-cards")
        // In large text several mails are one short card, and it opens the list of them.
        let many = button("2 mails, 1 file"); if many.exists { many.tap(); seen("With Ticket HF 48213.txt"); shot("23-list") }
        tap("Mail from Harbour"); seen("Not with this message: Timetable.txt"); shot("24-open"); app.buttons["Close"].firstMatch.tap()
        say("When do I have to be at the pier?"); seen("At 07:10"); shot("27-sent")
        let sent = server.requests.last { $0.body.contains("When do I have to be at the pier?") }?.body ?? ""
        XCTAssert(sent.contains("a mail the user added to this message") && sent.contains("Seat 14, car deck 2") && !sent.contains("07:40 and 12:10"), "the mail and only the ticked file go along")
        say("Find the mail of the lighthouse tour"); seen("Look for it yourself"); shot("28-look-yourself")
        tap("Look for it yourself"); seen("Harbour Ferries"); app.buttons["Close"].firstMatch.tap()
        say("What came about the ferry?"); seen("Mail, 5 found"); shot("40-card")
        tap("Your crossing on 14 January, Harbour"); seen("pier 3"); shot("42-mail")
        tap("Add to a folder"); seen("Tejo in January"); shot("43-folders"); tap("Tejo in January"); seen("It is in Tejo in January already"); shot("44-kept"); app.buttons["Close"].firstMatch.tap()
        tap("Your room is booked, Tejo"); seen("Dear Mara"); tap("Add to a folder"); tap("Tejo in January"); seen("Kept in Tejo in January"); shot("46-kept-undo"); tap("Undo"); seen("Taken out of Tejo in January"); app.buttons["Close"].firstMatch.tap()
        tap("Your crossing on 14 January, Harbour"); seen("Ask about it")
        tap("Ask about it"); seen("With Ticket HF 48213.txt"); shot("45-ask")
    }
    /// A mail that became an order of Your shopping is there already, and its row says so.
    private func ordered() {
        // The person lets Your shopping look for orders, so nobody has to add this one.
        tap("Find them")
        seen("Nimbus mini PC N5"); tap("Keep 1 order"); seen("1 order kept"); tap("Done"); seen("Nimbus mini PC N5")
        tapFirst(app.buttons["Add"].firstMatch, until: app.staticTexts["Mail"].firstMatch); tap("Mail"); seen("Harbour Ferries")
        let mark = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'In an order'")).firstMatch
        for _ in 0..<8 where !(mark.exists && mark.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssert(mark.exists, "the row says where the mail is"); shot("13-in-an-order")
    }
    func testOrderNormal() throws { try begin("normal", "mail-shopping"); ordered() }
    func testOrderLargest() throws { try begin("largest", "mail-shopping"); ordered() }
    func testFolderNormal() throws { try begin("normal"); folder(); chat() }
    func testFolderLargest() throws { try begin("largest"); folder(); chat() }
}
