import XCTest

/// Pictures of bills with more than one paper: a reminder that joined its invoice, one whose lines do not make its total, one to compare, a
/// final notice, and a letter of a collector.
final class BillsJoinShotsUITests: BillsWalk {
    override var album: String { "bills-join-iphone-shots" }
    private func run(_ size: String) {
        tag = size
        for (name, who, says) in [("reminder", "Praxis Dr. Muster", "Reminder 1"), ("sum", "Stromwerk Beispiel", "add up"), ("final", "Funkwelle Mobil", "Final notice"), ("collector", "Kraftraum Studio", "Inkasso Beispiel GmbH")] {
            open("join", "To pay next", served: true); if name == "reminder" { shot("join") }
            bill(who); XCTAssert(any(says).exists, "the page of \(who) does not say \(says)"); whole("join-\(name)")
        }
        open("join", "To pay next", served: true); tap("May be the same bill as another one", then: "Is this the same bill?"); shot("join-compare")
        tap("These papers are the same bill", then: "Joined to the bill"); shot("join-joined")
    }

    func testNormal() { run("normal") }
    func testLargest() { run("large") }
}
