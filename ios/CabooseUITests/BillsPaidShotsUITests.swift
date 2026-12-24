import XCTest

/// Pictures of what a paper can be: an invoice to pay, a direct debit, two receipts, and a paper that gave no bill. All bills shows the paid
/// ones, and the search for a missed mail shows the paper without a bill.
final class BillsPaidShotsUITests: BillsWalk {
    override var album: String { "bills-paid-iphone-shots" }
    private func run(_ size: String) {
        tag = size
        open("bills-paid", "To pay next", served: true); shot("paid")
        XCTAssertFalse(any("No bills yet").exists, "papers were found, so the folder is not empty")
        tap("All bills", then: "One-off bills"); bring(with("Kraftraum Studio")); shot("paid-all")
        XCTAssert(with("Kraftraum Studio").label.contains("Paid"), "a receipt is a paid bill: \(with("Kraftraum Studio").label)")
        bring(with("Telefon Beispiel GmbH")); XCTAssert(with("Telefon Beispiel GmbH").label.contains("Collected"), "a direct debit is collected: \(with("Telefon Beispiel GmbH").label)")
        tap("Telefon Beispiel GmbH", then: "Nothing to do"); shot("paid-debit")
    }

    func testNormal() { run("normal") }
    func testLargest() { run("large") }
}
