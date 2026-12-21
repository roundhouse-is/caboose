import XCTest

/// End-to-end UI & screenshot test covering folder editing and trip expenses on iOS:
/// receipt in chat, trip day view, unified Add sheet, entry edit form, and expenses list
/// in both normal and largest Dynamic Type (and light/dark via simulator appearance).
final class FolderEditUITests: ScreenTest {
    private var mail: MailStandIn!

    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name
        a.lifetime = .keepAlways
        add(a)
    }

    private func makeMail(subject: String, from: String, fromName: String, dayIso: String, id: String, body: String) -> String {
        let at = ISO8601DateFormatter().date(from: dayIso)!
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = "EEE, d MMM yyyy HH:mm:ss Z"
        return "From: \(fromName) <\(from)>\nTo: alex@gmail.com\nSubject: \(subject)\nMessage-ID: <\(id)>\nDate: \(f.string(from: at))\nContent-Type: text/plain; charset=utf-8\n\n\(body)\n"
    }

    nonisolated private static func reply(_ r: StandIn.Request) -> StandIn.Reply {
        func json(_ o: Any) -> String { String(decoding: (try? JSONSerialization.data(withJSONObject: o)) ?? Data(), as: UTF8.self) }
        if r.body.contains("You read a chat between a person") {
            return .words(#"{"name":"Lisbon trip","search":["Miradouro","Tejo"]}"#)
        }
        if r.body.contains("You give the matter of a mail a name") {
            return .words(#"{"name":"Lisbon trip","number":""}"#)
        }
        if r.body.contains("You tell a person where") {
            return .words("Your trip to Lisbon has Hotel Miradouro and Harbour Summit.")
        }
        if r.body.contains("You look through what a search found") {
            var rows: [[String: String]] = []
            let count = r.body.components(separatedBy: "<email_data").count - 1
            for i in 1...max(1, count) {
                rows.append(["mail": "\(i)", "fits": "yes", "number": ""])
            }
            return .words(json(["mails": rows]), chunk: 400)
        }
        if r.body.contains("You read mails for a folder") {
            var entries: [[String: Any]] = []
            let chunks = r.body.components(separatedBy: "<email_data").dropFirst()
            for (idx, chunk) in chunks.enumerated() {
                let m = "\(idx + 1)"
                if chunk.contains("Hotel Miradouro") {
                    entries.append([
                        "mail": m, "kind": "plan", "type": "stay", "words": "Hotel Miradouro",
                        "start": "2027-03-18T15:00", "until": "2027-03-21T11:00",
                        "at": "Hotel Miradouro", "address": "Rua das Flores 18, Lisbon",
                        "quote": "Hotel Miradouro check-in 18 March 2027 15:00, check-out 21 March 2027 11:00."
                    ])
                    entries.append([
                        "mail": m, "kind": "money", "label": "paid", "words": "Hotel Miradouro",
                        "value": "450.30 EUR", "merchant": "Hotel Miradouro", "day": "2027-03-18",
                        "quote": "Total paid: 450.30 EUR."
                    ])
                } else if chunk.contains("Taxis Tejo") {
                    entries.append([
                        "mail": m, "kind": "money", "label": "paid", "words": "Taxis Tejo",
                        "value": "23.40 EUR", "merchant": "Taxis Tejo", "day": "2027-03-18",
                        "quote": "Total paid: 23.40 EUR."
                    ])
                } else if chunk.contains("Harbour Summit") {
                    entries.append([
                        "mail": m, "kind": "plan", "type": "other", "words": "Harbour Summit",
                        "start": "2027-03-18T09:00", "until": "2027-03-18T17:30",
                        "at": "Harbour Summit", "address": "Pavilion of the River, Rua das Gaivotas 12, Lisbon",
                        "quote": "Harbour Summit starts Thursday 18 March 2027 at 09:00 and runs until 17:30."
                    ])
                }
            }
            return .words(json(["entries": entries]), chunk: 400)
        }
        // Folder edit / add flow
        if r.body.contains("Add the SPRIND winter summit email") {
            if r.body.contains(#""action":"add""#) || r.body.contains("Added to ") {
                return .words("Added Harbour Summit to your Lisbon trip.")
            }
            if r.body.contains(#""name":"email_search""#) || r.body.contains("Harbour Summit"),
               let range = r.body.range(of: #"id=\\?"[0-9]+-[a-z][0-9]+\\?""#, options: .regularExpression),
               let idRange = r.body[range].range(of: #"[0-9]+-[a-z][0-9]+"#, options: .regularExpression) {
                let mailId = String(r.body[idRange])
                // An empty name picks no folder, so the call names the trip the person means.
                return .call("folder", #"{"action":"add","name":"Lisbon trip","mail":"\#(mailId)"}"#)
            }
            return .call("email_search", #"{"text":"summit","all":true}"#)
        }
        if r.body.contains("Keep track of") {
            return r.body.contains(#""role":"tool""#)
                ? .words("I started a folder for your Lisbon trip.")
                : .call("folder", #"{"action":"start","name":"Lisbon trip","search":"Miradouro, Tejo"}"#)
        }
        return .words("Okay.")
    }

    private func find(_ start: String, maxY: Double = 0.8) -> XCUIElement {
        let b = button(start)
        for _ in 0..<14 { if b.exists, b.isHittable, b.frame.midY > 20, b.frame.midY < app.frame.height * maxY { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(b.exists, "\(start) is not on the screen")
        return b
    }

    private func scrollToField(_ label: String) -> XCUIElement {
        for _ in 0..<10 {
            let tv = app.textViews[label]
            let tf = app.textFields[label]
            let el = tv.exists ? tv : tf
            if el.exists {
                if el.isHittable && el.frame.midY.isFinite && el.frame.midY > 140 && el.frame.midY < app.frame.height * 0.6 { return el }
                if !el.frame.midY.isFinite || el.frame.midY <= 140 { app.swipeDown(velocity: .slow); continue }
                app.swipeUp(velocity: .slow)
            } else {
                app.swipeUp(velocity: .slow)
            }
        }
        let tv = app.textViews[label]
        return tv.exists ? tv : app.textFields[label]
    }

    private func findLast(_ start: String) -> XCUIElement {
        let q = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", start))
        for _ in 0..<14 {
            if let hit = q.allElementsBoundByIndex.last, hit.exists {
                if hit.isHittable, hit.frame.midY.isFinite, hit.frame.midY > 140, hit.frame.midY < app.frame.height * 0.72 { return hit }
                if !hit.frame.midY.isFinite || hit.frame.midY <= 140 { app.swipeDown(velocity: .slow); continue }
            }
            app.swipeUp(velocity: .slow)
        }
        let hit = q.allElementsBoundByIndex.last ?? button(start)
        XCTAssert(hit.exists && hit.isHittable, "\(start) is not hittable on the screen")
        return hit
    }

    private func runFlow(sizeTag: String) throws {
        let hotelRaw = makeMail(
            subject: "Your stay: Hotel Miradouro", from: "desk@stays.example", fromName: "Hotel Miradouro",
            dayIso: "2027-03-10T10:00:00Z", id: "hotel1@stays.example",
            body: "Hotel Miradouro check-in 18 March 2027 15:00, check-out 21 March 2027 11:00.\nAddress: Rua das Flores 18, Lisbon.\nTotal paid: 450.30 EUR."
        )
        let taxiRaw = makeMail(
            subject: "Your Thursday evening trip", from: "receipts@rides.example", fromName: "Rides",
            dayIso: "2027-03-18T21:15:00Z", id: "ride1@rides.example",
            body: "Thank you for riding with Taxis Tejo on 18 March 2027.\nTotal paid: 23.40 EUR."
        )
        let summitRaw = makeMail(
            subject: "Your ticket: Harbour Summit", from: "tickets@events.example", fromName: "Harbour Summit",
            dayIso: "2026-12-02T10:00:00Z", id: "summit1@events.example",
            body: "Harbour Summit starts Thursday 18 March 2027 at 09:00 and runs until 17:30.\nVenue: Pavilion of the River, Rua das Gaivotas 12, Lisbon."
        )
        mail = try MailStandIn(password: "abcdefghijklmnop", mails: [hotelRaw, taxiRaw, summitRaw], sifts: true)
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        server.on("/v1/chat/completions") { Self.reply($0) }

        open(); openSettings(); openAddMail()
        write("alex@gmail.com", into: mailAddressField); tap("Continue"); tap("I have one already")
        app.secureTextFields["App password"].tap(); app.typeText("abcd efgh ijkl mnop"); tap("Connect"); tapSheetDone()
        seen("Connected")
        app.buttons["Done"].tap(); app.buttons["New chat"].tap()

        say("Keep track of my Lisbon trip")
        seen("Not kept yet")
        find("Keep this folder").tap()
        seen("Hotel Miradouro")
        let acceptTaxi = button("Belongs here: Your Thursday")
        for _ in 0..<8 where !acceptTaxi.exists { app.swipeUp(velocity: .fast) }
        if acceptTaxi.exists { acceptTaxi.tap() }

        // Back to the folder chat and add the summit mail
        app.navigationBars.buttons.firstMatch.tap()
        say("Add the SPRIND winter summit email to this trip please Along with the event address")
        seen("Added to Lisbon trip")
        seen("Add to calendar")
        shot("ios-\(sizeTag)-receipt")

        // Open trip page via newest folder row card
        findLast("Lisbon trip").tap()
        seen("Lisbon trip")

        // Open Add sheet first while Add sits near the top (at largest text it may sit just below TripTop)
        let addBtn = app.buttons.matching(NSPredicate(format: "label == 'Add'")).firstMatch
        for _ in 0..<8 { if addBtn.exists, addBtn.isHittable, addBtn.frame.midY < app.frame.height * 0.85 { break }; app.swipeUp(velocity: .slow) }
        XCTAssert(addBtn.waitForExistence(timeout: patience), "Add button is not on the screen")
        addBtn.tap()
        seen("Add to Lisbon trip")
        seen("An expense")
        shot("ios-\(sizeTag)-add-sheet")

        // Add typed GBP expense so Expenses shows both EUR and GBP
        tap("An expense")
        seen("Merchant")
        write("Gatwick Express", into: scrollToField("Merchant"))
        write("18.50", into: scrollToField("Amount"))
        if app.keyboards.firstMatch.exists { app.swipeUp(velocity: .slow) }
        find("GBP", maxY: 0.55).tap()
        find("Save", maxY: 0.85).tap()
        seen("Lisbon trip")

        // Scroll to the Thursday 18 March trip day card (Harbour Summit is the first row with Open the mail)
        _ = find("Open the mail", maxY: 0.9)
        seen("Harbour Summit")
        seen("Pavilion of the River, Rua das Gaivotas 12, Lisbon")
        shot("ios-\(sizeTag)-trip-day")

        // Open Edit form on Harbour Summit stop row
        findLast("More for Harbour Summit").tap()
        let editBtn = button("Edit")
        if editBtn.waitForExistence(timeout: 3) { editBtn.tap() } else { tap("Not right") }
        seen("What is right?")
        seen("Address")
        shot("ios-\(sizeTag)-edit-form")
        find("Cancel").tap()

        // Scroll to Expenses list
        _ = find("Share for an expense claim")
        seen("Gatwick Express")
        seen("473.70 EUR")
        seen("18.50 GBP")
        _ = findLast("Add an expense")
        shot("ios-\(sizeTag)-expenses")
    }

    func testFolderEditNormal() throws {
        try runFlow(sizeTag: "normal")
    }

    func testFolderEditLargest() throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        try runFlow(sizeTag: "largest")
    }
}
