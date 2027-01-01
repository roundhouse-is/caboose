import XCTest

/// Pictures of the medical bills: the page of a bill that a billing service sent for a practice, and its link to the visit in Your health.
final class BillsMedicalShotsUITests: BillsWalk {
    override var album: String { "bills5-iphone-shots" }
    private func run(_ size: String) {
        tag = size
        open("medical", "To pay next", served: true); shot("medical")
        bill("Praxis Dr. Muster"); shot("medical-bill"); bring(with("See the visit in Your health")); shot("medical-bill-2"); with("See the visit in Your health").tap()
        // Your health is behind its lock: it opens on the lock that guards it, or on the hub whose Documents timeline holds the appointment.
        let gate = app.buttons.matching(NSPredicate(format: "label == 'Unlock' OR label BEGINSWITH 'Documents'")).firstMatch
        XCTAssert(gate.waitForExistence(timeout: patience), "Your health opens")
        if gate.label != "Unlock" {
            tap("Documents")
            XCTAssert(any("Appointment at Praxis Dr. Muster").waitForExistence(timeout: patience), "Your health opens")
        }
    }

    func testNormal() { run("normal") }
    func testLargest() { run("large") }
}
