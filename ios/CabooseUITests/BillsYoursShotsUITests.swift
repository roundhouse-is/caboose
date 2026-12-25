import CoreImage.CIFilterBuiltins
import UIKit
import XCTest

/// Pictures of how a bill comes into Your bills and goes: marked paid and back, the row of New folder that starts it, the folder of one scanned
/// bill with and without a changed account, and a scanned bill that goes into Your bills by itself.
final class BillsYoursShotsUITests: BillsWalk {
    override var album: String { "bills3-iphone-shots" }
    override func setUpWithError() throws {
        try super.setUpWithError()
        // Text-only models, so the phone reads the drawn bill and the server does not answer it with words of its own.
        server.models(StandIn.models.replacing(#","image""#, with: ""))
    }
    private func page(_ lines: [String], code: String) throws -> String {
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor(white: 0.94, alpha: 1).setFill(); c.fill(box)
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 130, y: 150 + i * 56), withAttributes: [.font: UIFont.systemFont(ofSize: 25)]) }
            let f = CIFilter.qrCodeGenerator()
            f.message = Data(code.utf8); f.correctionLevel = "M"
            let o = f.outputImage!.transformed(by: .init(scaleX: 5, y: 5))
            UIImage(cgImage: CIContext().createCGImage(o, from: o.extent)!).draw(at: CGPoint(x: 820, y: 1_300))
        }.write(to: file)
        return file.path()
    }

    private func run(_ size: String) {
        tag = size
        open("yours", "To pay next", served: true)
        bill("Stromwerk Beispiel"); shot("case-open"); tap("I paid it", then: "Marked paid"); shot("case-paid")
        app.buttons["More for this bill"].tap(); XCTAssert(with("Not paid after all").waitForExistence(timeout: patience), "a paid bill can be opened again"); shot("case-paid-more")
        tap("Not paid after all", then: "I paid it")
        // New folder, step 1, before Your bills is started.
        open("", "Step 1 of 3", ["CABOOSE_SEED_HEALTH": "start"]); bring(with("Your bills. Bills and what is left to pay")); shot("newfolder")
        // A folder made from a scanned bill, and the same with a mail that names another account.
        for seed in ["folder", "changed"] { open(seed, "Where it stands", served: true); whole("bill-\(seed)") }
        // A scanned bill goes into Your bills by itself: the invented test bill of the seed `kept` of Android.
        let epc = "BCD\n002\n1\nSCT\n\nMuster Praxis GmbH\nDE89370400440532013000\nEUR1.00\n\n\nTEST 4711"
        guard let camera = try? page(["Muster Praxis GmbH", "Rechnungsbetrag   1,00 EUR", "Verwendungszweck: TEST 4711"], code: epc) else { return XCTFail("no page was drawn") }
        open("yours", "To pay next", served: true, ["CABOOSE_CAMERA": camera])
        back(); tapFirst(app.buttons["New chat"], until: app.buttons["Add to your message"])
        turnOn("Scan a bill or letter"); super.tap("Take a photo")
        XCTAssert(any("Kept in your bills.").waitForExistence(timeout: slowPatience), "the bill went into Your bills by itself")
        XCTAssertFalse(any("Keep Muster Praxis GmbH").exists, "a kept bill does not ask to keep its payee")
        XCTAssert(app.buttons["More for this bill"].waitForExistence(timeout: slowPatience), "the rest is under More"); shot("card")
    }

    func testNormal() { run("normal") }
    func testLargest() { run("large") }
}
