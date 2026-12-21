import XCTest

final class SkillUITests: ScreenTest {
    /// A way of doing something is proposed in a chat, read and saved, used by the next chat, and can go again.
    func testASkillIsSavedFromAChatAndUsed() {
        server.add(
            .call("skill", #"{"op":"draft","name":"pack-a-bag","description":"Pack a bag for a trip.","body":"1. Ask for the length.\n2. Write the list.","why":"You asked twice."}"#), .words("Here is a draft."),
            .call("skill", #"{"op":"load","name":"pack-a-bag"}"#), .words("How long is the trip?"))
        open(); say("Make this a skill"); seen("Here is a draft."); seen("New skill")
        tap("Read and save"); seen("Save this skill?"); app.navigationBars.buttons["Save"].tap()
        seen("Skill saved")
        tap("New chat"); say("Pack my bag"); seen("How long is the trip?")
        XCTAssert(server.chats[2].body.contains("- pack-a-bag: Pack a bag for a trip."))
        XCTAssert(server.chats[3].body.contains("[skill pack-a-bag v1 mine, "))
        openSettings()
        // The row of Settings, not "More for" of the chat behind the sheet.
        let more = app.buttons.matching(NSPredicate(format: "label == 'More' OR label BEGINSWITH 'More,'")).firstMatch
        XCTAssert(more.waitForExistence(timeout: patience), "Settings has its More row")
        more.tap(); tap("Skills"); tap("pack-a-bag"); seen("Write the list.")
        tap("Delete"); seen("Its older versions go too."); tap("Delete")
        XCTAssert(app.staticTexts["pack-a-bag"].waitForNonExistence(timeout: 5))
    }
}
