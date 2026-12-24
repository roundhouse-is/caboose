import XCTest

/// Pictures of the subscriptions of Your bills: the list, one with its contract and how to end it, the mail that ends one, the sheet that adds a
/// contract, and the row in Your turn that says until when to cancel.
final class BillsSubsShotsUITests: BillsWalk {
    override var album: String { "bills6-iphone-shots" }
    private func run(_ size: String) {
        tag = size
        open("subscriptions", "To pay next", served: true); shot("subs"); bring(with("All bills")); shot("subs-2")
        bill("StreamBox", then: "How to end it"); shot("sub")
        for quote in ["Mindestlaufzeit: 12 Monate", "Kündigungsfrist: 1 Monat", "Verlängerung: 12 Monate"] { XCTAssert(any(quote).exists, "\(quote) of the contract is not on the page") }
        bring(with("Write to cancel StreamBox")); shot("sub-end"); back()
        bill("Kraftraum Studio", then: "How to end it"); tap("Write to cancel Kraftraum Studio", then: "Send it"); whole("cancel")
        // A subscription that names no contract can get one.
        open("page", "To pay next"); bill("StreamBox"); tap("Add the contract", then: "Add a photo or file"); shot("add-contract")
        // Your turn with the last day to cancel, and Keep it.
        open("subscriptions_turn", "Cancel Kraftraum Studio by", served: true); shot("turn")
        let keep = app.buttons["Keep it"].firstMatch, write = app.buttons["Write to cancel"].firstMatch
        XCTAssert(keep.waitForExistence(timeout: patience) && write.exists, "the row offers both")
        if size == "large" { XCTAssertLessThanOrEqual(write.frame.maxY, keep.frame.minY, "Write to cancel stands above Keep it at the largest text") } else { XCTAssertLessThan(keep.frame.midX, write.frame.midX, "Keep it sits left of Write to cancel") }
        bring(keep); keep.tap()
        XCTAssert(app.buttons["Undo"].waitForExistence(timeout: patience), "Keep it can be undone"); XCTAssertFalse(any("Cancel Kraftraum Studio by").exists, "Keep it ends the row"); shot("turn-kept")
    }

    func testNormal() { run("normal") }
    func testLargest() { run("large") }
}
