import XCTest

/// Pictures of the sections of All bills, and of a bill whose section the model was not sure of, before and after it is moved.
final class BillsSectionsShotsUITests: BillsWalk {
    override var album: String { "bills4-iphone-shots" }
    private func run(_ size: String) {
        tag = size
        open("subscriptions", "To pay next", served: true)
        tap("All bills", then: "Power, phone, rent"); shot("sections"); bring(any("Fines and fees")); shot("sections-2"); back()
        bill("Malerbetrieb Lindner", then: "Section not sure"); shot("section-unsure")
        app.buttons["More for this bill"].tap(); tap("Move to another section", then: "Move the bill to Fines and fees"); shot("section-move")
        tap("Move the bill to Fines and fees", then: "Moved to Fines and fees"); shot("section-moved")
        XCTAssertFalse(any("Section not sure").exists, "the person said the section, so it is sure")
    }

    func testNormal() { run("normal") }
    func testLargest() { run("large") }
}
