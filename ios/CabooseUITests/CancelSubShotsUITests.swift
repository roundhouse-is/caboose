import XCTest

/// Pictures of the page of a provider that ends a subscription, opened from its bill, with the panel that leads back.
final class CancelSubShotsUITests: BillsWalk {
    override var album: String { "cancel-browser-iphone-shots" }
    private func run(_ size: String) {
        tag = size
        open("subscriptions", "To pay next", served: true); bill("StreamBox", then: "How to end it")
        tap("Write to cancel StreamBox", then: "Do what the page asks, then go back to the bill.")
        XCTAssert(app.buttons["Back to the bill"].waitForExistence(timeout: patience), "the panel does not lead back to the bill")
        XCTAssertFalse(any("in the chat").exists || any("Back to the chat").exists, "the words of a chat are shown"); shot("cancel-panel", page: false)
        app.buttons["Back to the bill"].tap(); XCTAssert(with("Write to cancel StreamBox").waitForExistence(timeout: patience), "the bill is back")
    }

    func testNormal() { run("normal") }
    func testLargest() { run("large") }
}
