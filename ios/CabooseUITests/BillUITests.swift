import CoreImage.CIFilterBuiltins
import XCTest

/// A bill from the camera to the share list. Drawn pages stand in for the camera, which a simulator does not have.
final class BillUITests: ScreenTest {
    private func shot(_ name: String) { let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = name; a.lifetime = .keepAlways; add(a) }
    private func page(_ lines: [String], code: String? = nil) throws -> String {
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor(white: 0.94, alpha: 1).setFill(); c.fill(box)
            c.cgContext.rotate(by: 0.015)
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 130, y: 150 + i * 56), withAttributes: [.font: UIFont.systemFont(ofSize: 25)]) }
            guard let code else { return }
            let f = CIFilter.qrCodeGenerator()
            f.message = Data(code.utf8); f.correctionLevel = "M"
            let o = f.outputImage!.transformed(by: .init(scaleX: 5, y: 5))
            UIImage(cgImage: CIContext().createCGImage(o, from: o.extent)!).draw(at: CGPoint(x: 820, y: 1_300))
        }.write(to: file)
        return file.path()
    }
    private let epc = "BCD\n002\n1\nSCT\n\nMusterstrom GmbH\nDE71110220330123456789\nEUR84.30\n\nRF18539007547034"
    private let craft = ["Handwerk Beispiel GmbH", "Rechnungsnummer: RE-2026-0417", "Arbeitszeit 2 Stunden   120,00 €", "Material   45,50 €", "MwSt. 19 %   31,45 €", "Gesamtbetrag   196,95 €", "Kontoinhaber: Handwerk Beispiel GmbH", "IBAN: DE89 3704 0044 0532 0130 00"]

    func testABillGoesToTheBankApp() throws {
        app.launchEnvironment["CABOOSE_CAMERA"] = try page(["Musterstrom GmbH", "Rechnungsbetrag   84,30 €"], code: epc)
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay Musterstrom GmbH")
        XCTAssert(button("Open in my bank app").waitForExistence(timeout: patience))
        XCTAssertFalse(button("Go to the end").exists, "the whole card is on the screen")
        shot("card")
        tap("Open in my bank app"); seen("If it is missing, tap Save Image"); shot("first-time")
        tap("Go on")
        XCTAssert(app.cells["Save Image"].firstMatch.waitForExistence(timeout: patience)); shot("share-list")
        share("Save Image")
        let ask = question("Allow")
        if ask.waitForExistence(timeout: 5) { ask.tap() }
        seen("Did you pay it?"); shot("did-you-pay")
        tap("Paid"); seen("Noted as paid on"); shot("paid")
        app.navigationBars.firstMatch.buttons.element(boundBy: 0).tap()
        button("Memory").tap(); seen("Musterstrom GmbH"); shot("payees")
        XCTAssert(server.chats.isEmpty, "nothing was sent")
    }
    func testInTheLargestTextTheCardStartsWithWhomAndHowMuch() throws {
        app.launchEnvironment["CABOOSE_CAMERA"] = try page(["Musterstrom GmbH", "Rechnungsbetrag   84,30 €"], code: epc)
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay Musterstrom GmbH"); shot("largest-start")
        XCTAssert(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Pay Musterstrom'")).firstMatch.isHittable, "the top of the card is on the screen")
    }
    func testABillWithoutACodeIsCompared() throws {
        app.launchEnvironment["CABOOSE_CAMERA"] = try page(craft)
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Compare the amber lines with your bill."); shot("compare")
        tap("They match"); XCTAssert(button("Open in my bank app").waitForExistence(timeout: patience)); shot("matched")
        tap("Show the code"); XCTAssert(app.images["Payment code"].waitForExistence(timeout: patience)); shot("code")
    }
}
