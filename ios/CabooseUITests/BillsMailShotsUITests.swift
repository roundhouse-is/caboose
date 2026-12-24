import XCTest

/// Pictures of Your bills with its mailboxes and with a statement of a bank: every state of them, a bill that a mail or a statement says is
/// paid, and the mail to a sender that asks again. No screen names a mail address as the place where something came from.
final class BillsMailShotsUITests: BillsWalk {
    override var album: String { "bills-mail-iphone-shots" }
    private func noAddress() {
        let hit = app.staticTexts.matching(NSPredicate(format: "label CONTAINS '@'")).firstMatch
        XCTAssertFalse(hit.exists, "a mail address is on the screen: \(hit.exists ? hit.label : "")")
    }
    private func run(_ size: String) {
        tag = size
        open("mail", "To pay next", served: true); shot("mail"); bring(any("Mail checked today")); noAddress(); shot("mail-2")
        open("mail-slow", "Gmail is slow", served: true); noAddress(); shot("mail-slow")
        open("mail-where", "Where to look", served: true); shot("where"); let posteo = any("Posteo,"); bring(posteo); posteo.tap()
        XCTAssert(any("Off").waitForExistence(timeout: patience), "Posteo is not turned off"); shot("where-off")
        for (seed, says) in [("statement", "From your statement"), ("statement-reading", "Reading your statement"), ("statement-empty", "No open bills matched"), ("statement-error", "Your server did not answer")] {
            open(seed, says, served: true); noAddress(); shot(seed)
        }
        open("mail", "To pay next", served: true); tap("All bills", then: "Power, phone, rent"); shot("mail-all")
        tap("Stromwerk Beispiel", then: "Payment confirmation"); noAddress(); shot("mail-paid"); back()
        tap("Funkwelle Mobil", then: "in your statement"); noAddress(); XCTAssertFalse(any("How to end it").exists, "a bill that names no contract says nothing of an end"); shot("mail-statement"); back(); back()
        bill("Praxis Dr. Muster", then: "I paid, write to them"); noAddress(); shot("mail-again")
        tap("I paid, write to them", then: "Write to Praxis Dr. Muster"); shot("mail-write"); tap("Send mail", then: "Send this mail?"); shot("mail-write-asks")
        open("start-mail", "Where to look?", served: true); wordsAbove("lena.hartwig@mail.example"); whole("start-mail")
    }

    func testNormal() { run("normal") }
    func testLargest() { run("large") }
}
