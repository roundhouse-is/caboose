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
        press("Done, 1"); seen("Ticked off"); shot("19-done"); back()
        press("More for Sam Okafor"); tap("Put away", then: "Put away Sam Okafor"); back(); gone("Sam Okafor"); bring(with("Put away")); with("Put away").tap(); seen("They are off the list"); shot("20-away"); back()
        press("More for this folder"); seen("Delete folder"); shot("21-menu"); XCTAssert(!with("Tidy").exists && !with("Share as PDF").exists && !with("Where to look").exists)
        tap("Close folder", then: "Your people"); for _ in 0..<4 where !any("Nothing can be added.").isHittable { app.swipeDown() }; seen("This folder is closed. Nothing can be added."); XCTAssert(!app.navigationBars.buttons["Add"].exists); shot("22-closed")
    }
    func testFirstNormal() { first("normal") }
    func testFirstLargest() { first("large") }
    func testListNormal() { list("normal") }
    func testListLargest() { list("large") }
}
