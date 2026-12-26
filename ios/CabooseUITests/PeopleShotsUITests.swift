import XCTest

/// Your people by hand, from the first person to Put away, with pictures of every screen, light and dark, at the normal and the largest text. All
/// people are invented, see `Debug.seedPeople`. The same as `PeopleUiTest` of the Android app.
final class PeopleShotsUITests: BillsWalk {
    override var album: String { "people-shots" }
    private func start(_ mode: String, _ text: String) { open("", text, ["CABOOSE_SEED_PEOPLE": mode]) }
    private func press(_ name: String) { let b = name.hasPrefix("Done: ") ? app.switches[name].firstMatch : app.buttons[name].firstMatch; if !b.waitForExistence(timeout: patience) || !b.isHittable { bring(b) }; b.tap() }
    private func type(_ field: String, _ text: String) {
        let f = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@ AND (elementType == %d OR elementType == %d)", field, XCUIElement.ElementType.textField.rawValue, XCUIElement.ElementType.textView.rawValue)).firstMatch
        XCTAssert(f.waitForExistence(timeout: patience), "\(field) is not there"); f.tap(); f.typeText(text)
    }
    /// The first field of a form takes what is typed without a tap.
    private func ready(_ field: String) {
        let f = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@ AND hasKeyboardFocus == true", field)).firstMatch
        XCTAssert(f.waitForExistence(timeout: patience), "\(field) is not ready")
    }
    private func seen(_ text: String) { XCTAssert(any(text).waitForExistence(timeout: patience), "\(text) is not there") }
    private func gone(_ text: String) { XCTAssert(with(text).waitForNonExistence(timeout: patience), "\(text) is still there") }
    private func add() { app.navigationBars.buttons["Add"].firstMatch.tap() }

    /// The first person: a name is enough.
    private func first(_ size: String) {
        tag = size; start("empty", "Nobody here yet"); shot("01-first")
        press("Add a person"); seen("Someone new"); ready("Name"); shot("02-form")
        type("Name", "Lea Brandt"); type("Who is this to you?", "my sister"); type("Birthday or age", "14 June 1990"); seen("14 June 1990, "); shot("03-form-filled")
        press("Keep"); seen("Your sister"); seen("Nothing else is written here yet"); bring(with("What they like")); shot("04-new-person")
        tap("Someone close", then: "Someone close to Lea"); type("Who is this to Lea?", "Son"); type("Birthday or age", "3"); seen("Caboose counts on from today"); press("Keep"); seen("Son, 3")
        add(); seen("Add to Lea Brandt"); shot("05-add-person"); tap("Open between you", then: "What is open"); ready("What is open"); type("What is open", "I have her umbrella"); shot("06-step"); press("Keep"); seen("I have her umbrella")
        press("Done: I have her umbrella"); gone("I have her umbrella"); press("Undo"); seen("I have her umbrella")
        add(); tap("For next time", then: "What to ask or tell"); type("What to ask or tell", "Ask about the garden"); press("Keep"); tap("Ask about the garden, ", then: "Take it out"); shot("07-line")
        press("Take it out"); gone("Ask about the garden"); press("Undo"); seen("Ask about the garden")
        press("More for Lea Brandt"); seen("Take Lea Brandt out"); shot("09-menu"); tap("Take Lea Brandt out", then: "Nobody here yet"); press("Undo"); seen("Lea Brandt"); seen("Your people")
    }
    /// The list, the page of a person, Put away and the search.
    private func list(_ size: String) {
        tag = size; start("list", "Coming up"); shot("10-list"); bring(with("Put away")); shot("11-list-end")
        start("list", "Coming up"); add(); seen("A name is enough"); shot("12-add"); tap("For next time, a promise", then: "Who is it about?"); shot("13-who"); tap("Bruno Keller", then: "A note about Bruno"); shot("14-note")
        tap("For next time", then: "What to ask or tell"); type("What to ask or tell", "Which songs for spring"); press("Keep"); seen("Which songs for spring"); back()
        type("Find someone by name, or by what you wrote", "drill"); XCTAssert(!app.buttons["Undo"].exists, "Undo lies over what is found"); seen("Sam Okafor"); gone("Ada Lindner"); shot("15-find")
        tap("Sam Okafor", then: "Born "); shot("16-person"); bring(with("Dark chocolate")); shot("17-person-end")
        start("list", "Coming up"); tap("Turns 39", then: "Born "); press("Done: Ask how the interview went"); gone("Ask how the interview went"); shot("18-ticked"); app.swipeUp()
        bring(with("Done, 1")); press("Done, 1"); seen("Ticked off"); shot("19-done"); back()
        press("More for Sam Okafor"); tap("Put away", then: "Put away Sam Okafor"); back(); gone("Sam Okafor"); bring(with("Put away")); with("Put away").tap(); seen("They are off the list"); shot("20-away"); back()
        press("More for this folder"); seen("Delete folder"); shot("21-menu"); XCTAssert(!with("Tidy").exists && !with("Share as PDF").exists && !with("Where to look").exists)
        tap("Close folder", then: "Your people"); for _ in 0..<4 where !any("Nothing can be added.").isHittable { app.swipeDown() }; seen("This folder is closed. Nothing can be added."); XCTAssert(!app.navigationBars.buttons["Add"].exists); shot("22-closed")
    }
    func testFirstNormal() { first("normal") }
    func testFirstLargest() { first("large") }
    func testListNormal() { list("normal") }
    func testListLargest() { list("large") }
    func testDatesNormal() { dates("normal") }
    func testDatesLargest() { dates("large") }
    func testChatNormal() { chat("normal") }
    func testChatLargest() { chat("large") }

    /// The search on Chats finds a person by their name, or by the name of somebody close to them.
    func testSearchNormal() { search("normal") }
    func testSearchLargest() { search("large") }
    private func search(_ size: String) {
        tag = size; open("", "working on", ["CABOOSE_SEED_PEOPLE": "search"]); back()
        let field = app.searchFields["Search chats, files, About me"].firstMatch; XCTAssert(field.waitForExistence(timeout: patience)); field.tap(); field.typeText("Sam")
        seen("Your people \u{B7} 1"); shot("30-search", page: false); with("Sam Okafor").tap(); seen("Close to Sam")
    }

    /// People from the picker of iOS, with their birthdays, and no permission is asked. The simulator has these two by itself.
    func testContactsNormal() {
        tag = "normal"; start("empty", "Nobody here yet"); with("From your contacts").tap()
        for name in ["Kate Bell", "Anna Haro"] { let c = any(name); XCTAssert(c.waitForExistence(timeout: slowPatience), "\(name) is not in the picker"); c.tap() }
        shot("27-contacts", page: false); app.buttons["Done"].firstMatch.tap(); seen("Added "); seen("and 1 more"); seen("Kate Bell"); shot("28-from-contacts"); with("Kate Bell").tap(); seen("20 Jan, turns "); shot("29-with-birthday"); XCTAssertFalse(question("Allow").exists)
    }

    /// Birthdays of the calendar are offered and come in by a tap only, and a birthday is in Your turn once.
    private func dates(_ size: String) {
        tag = size; start("empty", "Nobody here yet"); bring(with("From your contacts")); shot("22-first-rows")
        start("dates", "Coming up"); bring(with("No thanks")); seen("3 birthdays in your calendar"); shot("23-offer"); press("Choose")
        seen("Kofi"); shot("24-calendar"); let kofi = app.switches.matching(NSPredicate(format: "label CONTAINS %@", "Kofi")).firstMatch; bring(kofi); kofi.tap(); press("Add 2"); seen("Added Bruno Keller and 1 more"); gone("No thanks")
        XCTAssert(!any("Kofi").exists); bring(app.switches.firstMatch); seen("The evening before a birthday"); shot("25-reminders")
        for _ in 0..<12 where !with("Turns 39").isHittable { app.swipeDown() }
        tap("Turns 39", then: "Born "); bring(with("Gift ideas")); shot("26-gifts"); with("Gift ideas").tap(); seen("Gift ideas for Sam Okafor's birthday")
    }

    private static let models = #"{"object":"list","data":[{"id":"small-9b","owned_by":"roundhouse","modality":"text","context_length":32768,"supported_parameters":["tools"],"roundhouse":{"kind":"model"}},{"id":"decision-1","owned_by":"roundhouse-alias","modality":"decision","context_length":8192,"roundhouse":{"kind":"alias","caps":{"decision":true}}}]}"#
    private nonisolated static func note(_ person: String, _ kind: String, _ words: String, name: String = "", secret: Bool = false, asked: Bool = false) -> String {
        #"{"notes":[{"person":"\#(person)","whose":"","who":"known","kind":"\#(kind)","words":"\#(words)","name":"\#(name)","day":""}],"private":\#(secret),"joke":false,"asked":\#(asked)}"#
    }
    private nonisolated static func reply(_ r: StandIn.Request) -> StandIn.Reply {
        guard r.body.contains("Answer with JSON only: {") else { return .words("All right.") }
        let read = ["Ada likes tulips": note("Ada", "like", "Tulips"), "Sam's son is called Tobi": note("Sam", "close", "son", name: "Tobi"),
                    "Remind me to ask Lea about the interview": note("Lea", "next", "Ask about the interview", asked: true), "Anna likes liquorice": note("Anna", "like", "Liquorice"),
                    "My friend Nora likes black tea": note("Nora", "like", "Black tea"), "Nora collects old maps": note("Nora", "like", "Old maps"), "Note that Lea is allergic to nuts": note("Lea", "like", "Allergic to nuts", secret: true, asked: true)]
        return .words(read.first { r.body.contains($0.key) }?.value ?? #"{"notes":[]}"#)
    }
    /// What a chat tells about somebody goes to their page: the card with Undo and Open, and each question it asks first.
    private func chat(_ size: String) {
        tag = size; server.models(Self.models)
        server.on("/v1/systemone") { _ in .json(200, #"{"answers":{"other":{"noul":0.1},"worth":{"noul":0.9},"private":{"noul":0.1},"doubt":{"noul":0.1}}}"#) }
        server.on("/v1/chat/completions") { Self.reply($0) }
        // The first message is read only when its answer is on the screen.
        server.hold("/v1/systemone")
        open("", "What are we working on?", served: true, ["CABOOSE_SEED_PEOPLE": "chat"])
        say("Ada likes tulips"); seen("All right."); XCTAssert(server.chats.contains { $0.body.contains("Ada Berg: in the user's folder") }); server.release("/v1/systemone"); seen("Noted about Ada Berg"); shot("chat-1-noted")
        press("Undo, take this back from Ada Berg"); seen("Taken out again"); shot("chat-2-undone")
        again("Sam's son is called Tobi"); seen("Noted about Sam Okafor"); XCTAssert(server.chats.contains { $0.body.contains("took back what was noted about Ada Berg") || $0.body.contains("taken back what was noted about Ada Berg") })
        again("Remind me to ask Lea about the interview"); seen("Noted about Lea Brandt"); shot("chat-3-next")
        again("Anna likes liquorice"); seen("Which Anna?"); shot("chat-4-which"); press("Note it for Anna Vogt"); seen("Noted about Anna Vogt")
        again("My friend Nora likes black tea"); seen("Nora is not in Your people"); shot("chat-5-new"); press("Add Nora"); seen("Noted about Nora")
        // Undo leaves what came to the page since.
        again("Nora collects old maps"); seen("Old maps"); let undo = app.buttons.matching(NSPredicate(format: "label == %@", "Undo, take this back from Nora")).element(boundBy: 0); bring(undo); undo.tap(); seen("Nora stays in Your people"); shot("chat-8-stays")
        again("Note that Lea is allergic to nuts"); seen("Note this about Lea Brandt?"); shot("chat-6-private"); press("Keep it"); XCTAssert(app.buttons["Keep it"].waitForNonExistence(timeout: patience))
        let open = app.buttons.matching(NSPredicate(format: "label == %@", "Open the page of Lea Brandt")); let last = open.element(boundBy: open.count - 1); bring(last); last.tap(); seen("Likes"); seen("Allergic to nuts"); shot("chat-7-page")
    }
    /// The next message of the chat, when the answer before is whole.
    private func again(_ text: String) {
        XCTAssert(app.buttons["Stop"].waitForNonExistence(timeout: patience))
        let f = app.descendants(matching: .any).matching(NSPredicate(format: "elementType == %d OR elementType == %d", XCUIElement.ElementType.textField.rawValue, XCUIElement.ElementType.textView.rawValue)).firstMatch
        focus(f); send(text)
    }
}
