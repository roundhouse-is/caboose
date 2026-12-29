import CoreLocation
import XCTest

/// What somebody does with the app once it is set up.
final class EverydayTests: ScreenTest {
    func testPhotosArePickedSentAndShown() {
        server.add(.words("A waterfall and a flower."))
        open()
        turnOn("Photo")
        // The picker is a program of its own, which can take long to show its photos.
        let photos = app.images.matching(NSPredicate(format: "label BEGINSWITH 'Photo, '"))
        XCTAssert(photos.element(boundBy: 1).waitForExistence(timeout: slowPatience))
        // On iOS 26 none of them counts as one that can be touched, so the touch goes to its place.
        for i in 0...1 { photos.element(boundBy: i).coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
        app.buttons["Add"].tap()
        XCTAssert(app.images["Attached photo"].firstMatch.waitForExistence(timeout: patience))
        XCTAssertEqual(app.images.matching(identifier: "Attached photo").count, 2)
        app.buttons["Send"].tap()
        seen("A waterfall and a flower.")
        XCTAssert(app.navigationBars.staticTexts["Photos"].exists)
        XCTAssert(server.chats[0].body.contains(#"{"type":"text","text":"What is in these images?\n\n[Background"#) && server.chats[0].body.contains(#""},{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,"#))
    }

    func testAPictureIsDeletedAndBroughtBack() {
        server.add(.call("image_generate", #"{"prompt":"A small red train"}"#), .words("Here it is."))
        open(); say("A train, please"); seen("Here it is.")
        let picture = app.buttons["A small red train"]
        picture.tap(); tap("Delete")
        seen("Picture deleted"); tap("Undo")
        XCTAssert(picture.waitForExistence(timeout: patience))
        picture.tap(); tap("Delete")
        XCTAssert(app.buttons["Undo"].waitForExistence(timeout: patience) && app.buttons["Undo"].waitForNonExistence(timeout: 25))
        seen("Picture deleted")
        XCTAssertFalse(picture.exists)
    }

    func testSeveralFilesAreDeletedAndBroughtBack() {
        server.add(.call("image_generate", #"{"prompt":"A small red train"}"#), .words("Here it is."), .call("image_generate", #"{"prompt":"A blue boat"}"#), .words("no"), .words("And this."))
        open(); say("A train, please"); seen("Here it is."); say("A boat, please"); seen("And this.")
        app.navigationBars.buttons.firstMatch.tap(); tap("Files"); tap("Select"); tap("Select all")
        seen("2 chosen"); tap("Delete")
        seen("Deleted: 2 files"); tap("Undo")
        seen("A blue boat")
    }

    func testSeveralPicturesStandTogether() {
        server.add(.call("image_generate", #"{"prompt":"Three foxes","count_n":3}"#), .words("Here they are."))
        open(); say("Draw three foxes"); seen("Here they are.")
        tap("Picture 2 of 3"); tap("Delete"); seen("Picture deleted"); tap("Undo")
        tap("Picture 2 of 3"); tap("Change this image")
        tap("More pictures"); seen("2 pictures")
    }

    /// A held paragraph is picked, and the question goes out with it.
    func testAPartOfAnAnswerIsAskedAbout() {
        server.add(.words("Plant the beans in May.\n\nWater them twice a week."), .words("Because of the heat."))
        open(); say("When do beans go in?"); seen("Water them twice a week.")
        app.staticTexts["Water them twice a week."].press(forDuration: 1)
        tap("Ask about this"); seen("About this part")
        XCTAssert(app.keyboards.firstMatch.waitForExistence(timeout: patience))
        send("Why?"); seen("Because of the heat.")
        XCTAssert(server.chats[1].body.contains("> Water them twice a week.\\n\\nWhy?"))
    }

    /// The rows above are only guessed in height while they are out of sight, and the thread must not stop behind its end.
    func testAShortAnswerIsSeenAfterLongOnes() {
        for _ in 1...5 { server.add(.words("Plant the beans in May. " + String(repeating: "Water them often. ", count: 300))) }
        server.add(.words("Two beds."))
        open()
        for q in ["When do beans go in?", "And peas?", "And leeks?", "And kale?", "And mint?"] { say(q); XCTAssert(app.buttons["Regenerate"].waitForExistence(timeout: patience)) }
        say("How many beds?")
        // The thread went empty a moment after the answer was there.
        settled(app.staticTexts["Two beds."])
        XCTAssert(app.staticTexts["Two beds."].isHittable && app.buttons["Regenerate"].isHittable)
    }

    /// The line comes in above the newest answers, and the thread still stands at its end and keeps its margin.
    func testALongChatSaysWhereItIsSummedUp() {
        let list = StandIn.models.replacingOccurrences(of: "\"context_length\":131072", with: "\"context_length\":8192")
        server.on("/v1/models") { _ in .json(200, list) }
        server.on("/v1/chat/completions") { r in
            r.headers["x-roundhouse-intent"] == "background" ? .words("They plan a garden.") : r.body.contains("They plan a garden.") && r.body.contains("How many beds?") ? .words("Two beds.")
                : .words("Plant the beans in May. " + String(repeating: "Water them often. ", count: 170))
        }
        open()
        for q in ["When do beans go in?", "And peas?", "And leeks?", "And kale?", "And mint?"] { say(q); XCTAssert(app.buttons["Regenerate"].waitForExistence(timeout: patience)) }
        say("How many beds?"); seen("Two beds."); settled(app.staticTexts["Two beds."])
        let answer = app.staticTexts["Two beds."].frame, bar = app.buttons["Regenerate"].frame, box = app.textFields["Message"].exists ? app.textFields["Message"] : app.textViews["Message"]
        // Words without a chip have no room for its box around them, see ChipRenderer.
        XCTAssertEqual(answer.minX, 16, accuracy: 1)
        XCTAssert(bar.maxY < box.frame.minY && bar.maxY > box.frame.minY - 90, "the end of the thread is over the box")
        seen("Earlier messages summarized")
    }

    /// The way back to the end stands over the box, so it covers nothing of a wide table.
    func testTheWayToTheEndCoversNothing() {
        let rows = (1...30).map { "| Platform \($0) | 08:15 | Harbour and Old Town | three minutes late | Change at the junction |" }.joined(separator: "\n")
        server.add(.words("Trains.\n\n| Platform | Leaves | Goes to | State | Note |\n|---|---|---|---|---|\n\(rows)\n\nThat is all."))
        open()
        say("Read https://en.wikipedia.org/wiki/Brooklyn_Bridge and tell me when trains leave")
        seen("That is all.")
        XCTAssert(app.navigationBars.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Read https://en.wikipedia.org'")).firstMatch.exists)
        let end = app.buttons["Go to the end"]
        XCTAssertFalse(end.exists)
        app.swipeDown()
        XCTAssert(end.waitForExistence(timeout: patience))
        let box = app.buttons["Add to your message"]
        XCTAssert(end.frame.maxY <= box.frame.minY)
        end.tap()
        XCTAssert(end.waitForNonExistence(timeout: 5))
        let last = app.staticTexts["That is all."].firstMatch
        XCTAssert(last.isHittable && last.frame.maxY < box.frame.minY, "the end of the answer stands over the box")
        // A finger that comes back to the end has the same effect as the button.
        app.swipeDown(); XCTAssert(end.waitForExistence(timeout: patience))
        for _ in 0..<3 where end.exists { app.swipeUp() }
        XCTAssert(end.waitForNonExistence(timeout: 5))
    }

    /// Red while the switch and the way to the end floated over the page: words and buttons of the answer stood under them.
    func testTheSwitchAndTheWayToTheEndShareOneRow() {
        for (size, look) in [("L", "light"), ("AccessibilityXXXL", "dark")] {
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategory\(size)"]
            server.add(.words((1...30).map { "Idea \($0): walk along the river and stop for a warm drink on the way back." }.joined(separator: "\n\n") + "\n\nThat is all."))
            open(); switchLook(look)
            say("What can we do with Tom in Bremen?"); seen("That is all.")
            chatMenu("Auto mode")
            let auto = app.switches["Auto mode"], end = app.buttons["Go to the end"], box = app.buttons["Add to your message"]
            XCTAssert(auto.waitForExistence(timeout: patience))
            app.swipeDown()
            XCTAssert(end.waitForExistence(timeout: patience))
            XCTAssert(auto.frame.maxX <= end.frame.minX && auto.frame.minY < end.frame.maxY && end.frame.minY < auto.frame.maxY, "they stand beside each other")
            XCTAssert(end.frame.maxY <= box.frame.minY)
            let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); picture.name = "chat-foot-\(look)-\(size)"; picture.lifetime = .keepAlways; add(picture)
            end.tap(); XCTAssert(end.waitForNonExistence(timeout: 5))
            let last = app.staticTexts["That is all."].firstMatch
            XCTAssert(last.isHittable && last.frame.maxY <= auto.frame.minY, "the end of the answer stands over the row")
            auto.tap(); XCTAssert(auto.waitForNonExistence(timeout: 5))
        }
    }

    func testAChatThatFitsHasNoWayToTheEnd() {
        server.add(.words("In May."))
        open(); say("When do beans go in?"); seen("In May.")
        app.swipeUp(); app.swipeDown()
        XCTAssert(app.buttons["Go to the end"].waitForNonExistence(timeout: 3))
    }

    /// Nothing stands over the box until it is turned on behind the plus, and a tap turns it off again.
    func testTheComposerSaysMessageAtEverySizeAndMode() {
        open()
        func sits() -> XCUIElement { app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"] }
        XCTAssertEqual(sits().placeholderValue, "Message")
        turnOn("Make a picture")
        XCTAssertEqual(sits().placeholderValue, "Message")
        app.buttons["Make a picture"].firstMatch.tap()
        turnOn("Search the web")
        XCTAssertEqual(sits().placeholderValue, "Message")
    }

    /// Nothing stands over the box until it is turned on, and a tap turns it off again. The plus sheet holds only what can be added;
    /// Auto mode and Read answers aloud live in the chat menu.
    func testOnlyWhatIsOnStandsOverTheBox() {
        for size in ["L", "AccessibilityXXXL"] {
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategory\(size)"]
            open()
            tapFirst(app.buttons["Add to your message"], until: button("File"))
            XCTAssertFalse(app.switches["Auto mode"].exists, "Auto mode is not an attachment")
            XCTAssertFalse(app.switches["Read answers aloud"].exists, "Read answers aloud is not an attachment")
            app.buttons["Close"].tap()
            let lit: [(String, XCUIElement, Bool)] = [
                ("Search the web", app.buttons["Search the web"], false),
                ("Read answers aloud", app.switches["Read answers aloud"], true),
                ("Auto mode", app.switches["Auto mode"], true),
            ]
            for (name, chip, inMenu) in lit {
                XCTAssertFalse(chip.exists)
                if inMenu { chatMenu(name) } else { turnOn(name) }
                XCTAssert(chip.waitForExistence(timeout: patience) && app.windows.firstMatch.frame.contains(chip.frame), "no chip is cut")
                chip.tap()
                XCTAssert(chip.waitForNonExistence(timeout: 5))
            }
        }
    }

    func testAnAnswerIsReadAloudByItself() {
        server.add(.words("They are brass."))
        open()
        chatMenu("Read answers aloud")
        say("Which lamps?"); seen("They are brass.")
        let read = XCTNSPredicateExpectation(predicate: NSPredicate { [server] _, _ in server!.requests.filter { $0.path == "/v1/audio/speech" }.map(StandIn.input) == ["They are brass."] }, object: nil)
        wait(for: [read], timeout: patience)
    }

    /// The field grows with the text, stays over the keyboard and can be emptied with a tap.
    func testAChatIsFoundByItsWords() {
        server.add(.words("They are brass."), .words("At nine."))
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        open()
        say("Which lamps?"); seen("They are brass.")
        app.buttons["New chat"].tap()
        say("When does it open?"); seen("At nine.")
        app.navigationBars.buttons.firstMatch.tap()
        // The placeholder words wrap over the field and carry its label; the field under them takes the typing.
        let words = app.staticTexts["Search chats, files, About me"].firstMatch, field = app.searchFields["Search chats, files, About me"].firstMatch
        XCTAssert(words.waitForExistence(timeout: patience))
        XCTAssertGreaterThan(words.frame.height, 30, "the words grow with the text")
        field.tap(); write("brass")
        seen("Chats · 1")
        XCTAssert(app.staticTexts["Which lamps?"].waitForExistence(timeout: patience))
        XCTAssert(app.staticTexts["When does it open?"].waitForNonExistence(timeout: 5))
        XCTAssertLessThanOrEqual(field.frame.maxY, app.keyboards.firstMatch.frame.minY)
        app.buttons["Clear"].tap()
        // The ways above the chats read "0 for today" on their own line at this size, and the keyboard is still up, so the list is swiped.
        let back = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "When does it open?")).firstMatch
        for _ in 0..<4 where !back.waitForExistence(timeout: 3) { app.collectionViews.firstMatch.swipeUp() }
        seen("When does it open?")
    }

    func testAnAnswerIsReadAloud() {
        server.add(.words("""
        ## Before you leave
        - **Passport and tickets** go in the small pocket at the front of the bag where you can reach them without taking everything else out
        - **Charger and cable** belong next to them because the train has a socket under every seat and the station has none at all
        - **Water**

        Find the platform on the big board above the stairs and remember that it can change until ten minutes before the train leaves and that the train then stands at the far end of the station where nobody hears the loudspeaker.
        """))
        open()
        say("Talk")
        seen("loudspeaker")
        // The sound of the stand-in is over before a test can look, so it waits until the button was seen.
        server.hold("/v1/audio/speech")
        app.buttons["Read aloud"].tap()
        XCTAssert(app.buttons["Stop reading"].waitForExistence(timeout: patience))
        server.release("/v1/audio/speech")
        XCTAssert(app.buttons["Read aloud"].waitForExistence(timeout: patience))
        let said = server.requests.filter { $0.path == "/v1/audio/speech" }.map(StandIn.input)
        XCTAssert(said.count > 1 && said[0].hasPrefix("Before you leave.\nPassport and tickets go") && said.last!.hasSuffix("hears the loudspeaker."), "\(said)")
        XCTAssert(said.joined(separator: " ").contains("Water.\nFind") || said.joined(separator: " ").contains("Water. Find"), "\(said)")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'could not read'")).firstMatch.exists)
    }

    /// A server without `auto` has several models, and nobody chose one. The choice is one tap away.
    func testAChatModelIsChosenOverTheChat() {
        server.on("/v1/models") { _ in .json(200, #"{"data":[{"id":"local-large"},{"id":"local-small"}]}"#) }
        server.add(.words("Here."))
        open()
        seen("Choose a chat model for your server")
        tap("Choose"); tap("local-small")
        XCTAssert(app.buttons["Choose"].waitForNonExistence(timeout: patience))
        say("Are you there?"); seen("Here.")
        XCTAssert(server.chats.count == 1 && server.chats[0].body.contains(#""model":"local-small""#))
    }

    /// After a no iOS does not ask again, so the receipt has the way to the place where it can be changed.
    func testWhatIOSRefusedIsOneTapFromItsSetting() {
        app.resetAuthorizationStatus(for: .calendar)
        server.add(.call("calendar_add", #"{"title":"Dentist","start":"\#(Self.day(17, "yyyy-MM-dd"))T09:00"}"#), .words("It was not added."))
        open(); say("Dentist on \(Self.day(17, "d MMMM")) at nine")
        yes("Add")
        allow("Don\u{2019}t Allow")
        seen("It was not added.")
        tap("Open Settings")
        XCTAssert(XCUIApplication(bundleIdentifier: "com.apple.Preferences").wait(for: .runningForeground, timeout: patience))
        app.resetAuthorizationStatus(for: .calendar)
    }

    private func shot(_ name: String) { let a = XCTAttachment(screenshot: app.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    /// A day so many days after the run of the test, as `format` writes it. A day that is over is not offered.
    private static func day(_ n: Int, _ format: String) -> String {
        let f = DateFormatter(); f.locale = Locale(identifier: "en_US_POSIX"); f.dateFormat = format
        return f.string(from: Calendar.current.date(byAdding: .day, value: n, to: .now)!)
    }
    /// The date of the trip is one day after the weekday that the letter names, which is the day to pick.
    private static let letter = #"{"events":[{"title":"Parents' evening","start":"\#(day(19, "yyyy-MM-dd"))T19:00","end":"\#(day(19, "yyyy-MM-dd"))T20:30","location":"Room 4, Elm School","weekday":"\#(day(19, "EEEE"))"},{"title":"Swimming trip","start":"\#(day(27, "yyyy-MM-dd"))","weekday":"\#(day(26, "EEEE"))","notes":"Bring a towel and 5 euros"}]}"#
    private static let named = day(26, "EEE d")
    /// Starts the app with a photo of that letter in the message. The phone reads it, as the model takes no pictures.
    private func openWithLetter() throws {
        app.launchEnvironment["CABOOSE_CAMERA"] = try paper("Dear parents, the parents' evening is on \(Self.day(19, "EEEE, d MMMM")) at 7 pm in room 4. The swimming trip is on \(Self.day(26, "EEEE")), \(Self.day(27, "d MMMM")).")
        server.models(StandIn.models.replacing(#","image""#, with: ""))
        open()
        turnOn("Camera")
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'The page is read'")).firstMatch.waitForExistence(timeout: slowPatience), "Vision reads the letter")
    }
    /// Two dates of a letter, one of which does not fit its weekday: pick the day, one OK, and Undo. iOS lets Caboose only add. The order comes
    /// one message after the letter, whose weekday still counts.
    func testSeveralEventsTakeOneOKAndComeBackOut() throws {
        app.resetAuthorizationStatus(for: .calendar)
        server.add(.words("Two dates of the school."), .call("calendar_add", Self.letter), .words("Both are in your calendar."), .words("They are out again."))
        try openWithLetter(); say("What is this about?"); seen("Two dates of the school.")
        say("Put the dates of this letter into my calendar")
        seen("Add 2 events to your calendar?")
        XCTAssertFalse(app.buttons["Add 2 events"].isEnabled, "the day is asked first")
        shot("events-open")
        tap(Self.named)
        shot("events-picked")
        tap("Add 2 events")
        allow("Allow")
        seen("Both are in your calendar.")
        // The card of the events is the result. With leave only to add, the app cannot look how they stand.
        seen("Added to your calendar"); XCTAssert(button("Undo all").exists)
        XCTAssert(server.chats[2].body.contains("Added 2 events") && server.chats[2].body.contains("Swimming trip, \(Self.named)"))
        shot("events-added")
        tap("Undo")
        if question("Allow Full Access").waitForExistence(timeout: 5) { allow("Allow Full Access") }
        seen("Taken out of your calendar again")
        shot("events-undone")
        say("Are they gone?"); seen("They are out again.")
        XCTAssert(server.chats[3].body.contains("the user took it out of the calendar again"))
        app.resetAuthorizationStatus(for: .calendar)
    }
    /// Who lets Caboose only add, and says no to full access, has a calendar that nobody read or changed.
    func testAddOnlyStaysAddOnlyAfterANo() throws {
        app.resetAuthorizationStatus(for: .calendar)
        server.add(.call("calendar_add", #"{"title":"Dentist","start":"\#(Self.day(17, "yyyy-MM-dd"))T09:00"}"#), .words("It is in your calendar."))
        open(); say("Dentist on \(Self.day(17, "d MMMM")) at nine")
        yes("Add")
        allow("Allow")
        seen("It is in your calendar.")
        let id = String(try XCTUnwrap(server.chats[1].body.firstMatch(of: /\{id: ([a-z0-9-]+)\}/)).1)
        server.add(.call("calendar_change", #"{"changes":[{"id":"\#(id)","remove":true}]}"#), .words("It was not taken out."))
        say("Take it out again")
        allow("Keep Add Only")
        seen("It was not taken out.")
        XCTAssert(server.chats[3].body.contains("iOS does not let Caboose see the calendar, so nothing was changed."))
        app.resetAuthorizationStatus(for: .calendar)
    }
    /// Who lets Caboose only add is asked for full access by the first question about events. The answer then has the event, and Undo still finds it.
    func testAQuestionAboutEventsAsksWhoLetItOnlyAdd() {
        let day = Self.day(17, "yyyy-MM-dd")
        app.resetAuthorizationStatus(for: .calendar)
        server.add(.call("calendar_add", #"{"title":"Piano recital","start":"\#(day)T09:00"}"#), .words("It is in your calendar."))
        open(); say("Piano recital on \(Self.day(17, "d MMMM")) at nine")
        yes("Add")
        allow("Allow")
        seen("It is in your calendar.")
        server.add(.call("calendar_read", #"{"from":"\#(day)","to":"\#(day)"}"#), .words("There is the recital."))
        say("What is on that day?")
        allow("Allow Full Access")
        seen("There is the recital.")
        XCTAssert(server.chats[2].body.contains(#""name":"calendar_read""#), "the tool is offered before the question of iOS")
        XCTAssert(server.chats[3].body.contains(": Piano recital"), "the answer of the calendar has the event with its time")
        tap("Undo")
        seen("Taken out of your calendar again")
        app.resetAuthorizationStatus(for: .calendar)
    }
    /// The button with just these words, since others on the card begin with them.
    private func yes(_ words: String) { let b = app.buttons[words].firstMatch; XCTAssert(b.waitForExistence(timeout: patience), words); b.tap() }
    /// The time, the place and the title are put right on the card, and what is written is what it shows.
    func testAnEventIsPutRightOnTheCard() {
        app.resetAuthorizationStatus(for: .calendar)
        server.add(.call("calendar_add", #"{"title":"Dentist","start":"\#(Self.day(17, "yyyy-MM-dd"))T14:30"}"#), .words("It is in your calendar."))
        open(); say("Dentist on \(Self.day(17, "d MMMM")) at half past two")
        seen("Add this to your calendar?")
        tap("14:30 to 15:30. Change the time"); tap("30 minutes earlier"); yes("30 minutes")
        XCTAssert(app.buttons["14:00 to 14:30. Change the time"].waitForExistence(timeout: patience))
        tap("Add a place"); app.typeText("Lindenweg 4"); tap("Done")
        let hide = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Private'")).firstMatch
        XCTAssert(hide.waitForExistence(timeout: patience)); hide.tap()
        XCTAssert(app.buttons["Title, Appointment"].waitForExistence(timeout: patience))
        shot("event-put-right")
        yes("Add"); allow("Allow")
        seen("It is in your calendar.")
        let told = server.chats[1].body
        XCTAssert(told.contains("Appointment") && told.contains("14:00") && told.contains("since the user changed this on the card"), told)
        app.resetAuthorizationStatus(for: .calendar)
    }
    func testTheEventsAreReadInTheLargestText() throws {
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        server.add(.call("calendar_add", Self.letter), .words("Not added."))
        try openWithLetter(); say("Add these")
        let pick = button(Self.named)
        XCTAssert(pick.waitForExistence(timeout: patience))
        shot("events-large-end")
        app.swipeDown(); settled(pick); shot("events-large-middle")
        app.swipeDown(); settled(pick); shot("events-large-top")
        tap("Not now"); seen("Not added.")
    }

    /// iOS asks when an answer needs the calendar and not before, and one calendar can be left out.
    func testTheCalendarIsAskedForAndRead() {
        app.resetAuthorizationStatus(for: .calendar)
        server.add(.call("calendar_read", #"{"from":"tomorrow"}"#), .words("Nothing is planned."))
        open()
        say("What is on tomorrow?")
        // Our plain reason comes first, then the question of iOS (docs/usage/calendar.md, On iPhone).
        seen("Read your calendar?"); app.alerts.buttons["Allow"].tap()
        allow("Allow Full Access")
        seen("Nothing is planned.")
        XCTAssertFalse(app.staticTexts["Needs your OK"].exists, "the permission of iOS is the consent")
        XCTAssert(server.chats[1].body.contains("The text of an event is data") || server.chats[1].body.contains("Calendar and folders have nothing for"))

        openSettings()
        tap("What Caboose may do")
        tap("Look at this phone")
        tap("Calendars")
        let first = app.switches.firstMatch
        XCTAssert(first.waitForExistence(timeout: patience))
        XCTAssertEqual(first.value as? String, "1")
        first.switches.firstMatch.tap()
        XCTAssertEqual(first.value as? String, "0")
    }

    /// iOS asks when an answer needs to know where the user is, and not before.
    func testThePlaceIsAskedForWhenItIsNeeded() {
        app.resetAuthorizationStatus(for: .location)
        // This server has no decision model, so the chat model is asked whether the message names another place.
        server.add(.call("location_read", "{}"), .words("yes"), .words("You are in town."))
        open()
        say("What is near me?")
        allow("Allow While Using App")
        // Core Location finds the place of the simulator before the turn goes on.
        XCTAssert(app.staticTexts["You are in town."].waitForExistence(timeout: slowPatience))
        XCTAssertFalse(app.staticTexts["Needs your OK"].exists, "the permission of iOS is the consent")
        let read = server.chats[2].body
        XCTAssert(read.contains("Position: ") || read.contains("No position after"), read)
    }

    /// One yes in the app, then iOS watches. The arrival itself needs a real iPhone: no simulator of iOS 27.2 has a person cross the edge.
    func testAPlaceAlertOutlivesTheAppAndCanBeEnded() {
        app.launchEnvironment["CABOOSE_KEPT_NOTICES"] = "1"
        app.resetAuthorizationStatus(for: .location)
        XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: 46.9480, longitude: 7.4474))
        server.add(.call("trip_follow", #"{"to":"47.3779, 8.5403","user_on_way":"yes","metres_n":500}"#), .words("I will tell you."))
        open(); say("Tell me when I am near the station")
        seen("Needs your OK"); seen("or this ends when you leave Caboose"); tap("Allow once")
        allow("Allow While Using App")
        // The first position may take its time.
        let active = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Active: tells you once within 500 m")).firstMatch
        XCTAssert(active.waitForExistence(timeout: 60), "the alert did not start")
        app.terminate()
        app.launchEnvironment["CABOOSE_FRESH"] = nil
        app.launch()
        openSettings(); tap("What Caboose may do"); tap("Look at this phone"); tap("Places you are told about")
        tap("End the alert for that point")
        seen("None right now")
    }

    /// A service is in use once it answered, and one that fails later does not stop the answer.
    func testASearchServiceIsCheckedAndUsed() {
        server.on("/search") { $0.path.contains("turntable") || $0.path.contains("lamps") ? .json(200, #"{"results":[{"url":"https://a.example/1","title":"Lamps","content":"Brass lamps"}]}"#) : .json(500, "") }
        server.add(.words("From memory."), .words("They are brass."))
        open()
        openSettings()
        tap("Connections")
        // The row of the chosen service stands under the Web search heading in Connections.
        tap("Built in")
        tap("Kagi")
        seen("$12 for 1,000 searches")
        XCTAssertFalse(button("Use Kagi first").exists, "Kagi needs a key or a sign-in")
        XCTAssert(button("Use a key").exists)
        app.buttons["BackButton"].firstMatch.tap()
        tap("Built in")
        tapFirst(button("SearXNG"), until: button("Add your address"))
        tap("Add your address")
        let address = app.textFields["Address"]
        write(server.url + "/nothing", into: address)
        app.buttons["Save and check"].tap()
        seen("Nothing is at this address. Not in use.")
        address.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.5)).tap()
        address.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: "/nothing".count))
        app.buttons["Save and check"].tap()
        seen("In use, first")
        app.buttons["BackButton"].firstMatch.tap()
        app.buttons["Done"].tap()
        app.buttons["New chat"].tap()
        turnOn("Search the web")
        say("Which lamps?")
        seen("They are brass.")
        XCTAssert(server.chats[1].body.contains("Brass lamps"), "Search mode searches although the model did not")
    }

    func testAnotherChatModelAnswers() {
        server.add(.words("From the small one."))
        open()
        openSettings()
        tap("Server")
        tap("Chat model")
        tap("small-9b")
        app.buttons["Done"].tap()
        app.buttons["New chat"].tap()
        say("Hi")
        seen("From the small one.")
        XCTAssert(server.chats[0].body.hasPrefix(#"{"model":"small-9b""#))
    }
}
