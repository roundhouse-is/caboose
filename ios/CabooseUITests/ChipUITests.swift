import XCTest

/// Exact strings of an answer as chips: a tap copies, a hold opens their sheet, a hold on other words picks words as before.
/// See docs/design/tap-to-copy.md. The train, codes and address are invented.
enum Trip {
    static let question = "Which train do I take tomorrow, and where do I go?"
    static let answer = """
    Your trip on Fri 8 Jan:

    - Train `IC 2417`, leaves **08:42** from **platform 5** at Velmora Central
    - Arrives **11:15** at Kessling Harbour, platform 2
    - Ticket desk: counters 14 to 18, upstairs
    - Booking `KX7-QM4P`
    - It comes in as `RE 3310` from Orlen. If that one runs late, so does yours.
    - Harbour exit: `42 Harbour Road, Kessling, CA 94110`
    """
}

extension ScreenTest {
    /// A chip reads as a link in plain words.
    func chip(_ words: String) -> XCUIElement { app.links.matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch }
}

final class ChipUITests: ScreenTest {
    func testATapCopiesAndAHoldOpensTheSheet() {
        server.add(.words(Trip.answer))
        open()
        say(Trip.question)
        let train = chip("IC 2417")
        XCTAssert(train.waitForExistence(timeout: patience), "the train number is a link for VoiceOver")
        XCTAssertFalse(train.label.lowercased().contains("code"))
        train.tap()
        let note = app.descendants(matching: .any)["chip-copied"]
        XCTAssert(note.waitForExistence(timeout: patience))
        XCTAssertEqual(note.label, "Copied IC 2417")
        XCTAssert(note.waitForNonExistence(timeout: patience), "the note goes by itself")

        chip("KX7-QM4P").press(forDuration: 1.2)
        let head = app.staticTexts.matching(NSPredicate(format: "label == %@", "KX7-QM4P")).firstMatch
        XCTAssert(head.waitForExistence(timeout: patience))
        for row in ["Copy", "Ask about this", "Select text"] { XCTAssert(app.buttons[row].exists, row) }
        XCTAssertFalse(app.buttons["Call"].exists || app.buttons["Open in Maps"].exists, "a booking code is no kind of the phone")
        app.buttons["Ask about this"].tap()
        seen("About this part")
        XCTAssert(app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "About this part: KX7-QM4P")).firstMatch.waitForExistence(timeout: patience))
    }

    func testAHoldOnOtherWordsStillPicksWords() {
        server.add(.words(Trip.answer))
        open()
        say(Trip.question)
        let desk = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Ticket desk")).firstMatch
        XCTAssert(desk.waitForExistence(timeout: patience))
        desk.press(forDuration: 1.2)
        XCTAssert(app.navigationBars["Pick the words"].waitForExistence(timeout: patience))
    }
}
