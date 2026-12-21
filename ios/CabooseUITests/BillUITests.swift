import CoreImage.CIFilterBuiltins
import UIKit
import XCTest

/// A bill from the camera to the share list. Drawn pages stand in for the camera, which a simulator does not have.
final class BillUITests: ScreenTest {
    override func setUp() async throws {
        try await super.setUp()
        // Text-only models, so the phone reads the drawn page and nothing goes to the server, which would answer it with words of its own.
        server.models(StandIn.models.replacing(#","image""#, with: ""))
    }
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        if let dir = ProcessInfo.processInfo.environment["SHOTS_DIR"] {
            let url = URL(filePath: dir, directoryHint: .isDirectory)
            try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            try? image.pngRepresentation.write(to: url.appending(path: "\(name).png"))
        }
    }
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
    private var musterstrom: String { epc.replacingOccurrences(of: "Musterstrom GmbH", with: "Musterstrom") }
    private func drag(_ up: Bool, _ span: CGFloat = 0.36, slow: Bool = false) {
        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.94, dy: up ? 0.32 + span : 0.40))
        let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.94, dy: up ? 0.32 : 0.40 + span))
        if slow { from.press(forDuration: 0.05, thenDragTo: to, withVelocity: .slow, thenHoldForDuration: 0.4) } else { from.press(forDuration: 0.05, thenDragTo: to) }
    }
    private func scroll(_ up: Bool) { drag(up, 0.36) }
    private func reveal(_ text: String) {
        let e = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        for _ in 0..<12 {
            if e.exists, e.isHittable, e.frame.midY > 130, e.frame.midY < app.frame.height * 0.60 { return }
            scroll(true)
        }
        XCTAssert(e.exists && e.isHittable, "\(text) is not on the screen")
    }
    private func bring(_ start: String) {
        let b = button(start)
        for _ in 0..<15 {
            if b.exists, b.isHittable, b.frame.minY > 110, b.frame.maxY < app.frame.height - 150 { return }
            scroll(true)
        }
        XCTAssert(b.exists && b.isHittable, "\(start) is not on the screen")
    }
    private let craft = ["Handwerk Beispiel GmbH", "Rechnungsnummer: RE-2026-0417", "Arbeitszeit 2 Stunden   120,00 €", "Material   45,50 €", "MwSt. 19 %   31,45 €", "Gesamtbetrag   196,95 €", "Kontoinhaber: Handwerk Beispiel GmbH", "IBAN: DE89 3704 0044 0532 0130 00"]

    func testABillGoesToTheBankApp() throws {
        app.launchEnvironment["CABOOSE_CAMERA"] = try page(["Musterstrom GmbH", "Rechnungsbetrag   84,30 €"], code: epc)
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay Musterstrom GmbH")
        XCTAssert(button("Open in my bank app").waitForExistence(timeout: patience))
        seen("Keep Musterstrom GmbH and this account for next time?")
        shot("card")
        tap("Keep")
        XCTAssert(app.staticTexts["Keep Musterstrom GmbH and this account for next time?"].waitForNonExistence(timeout: patience))
        tap("Open in my bank app"); seen("If it is missing, tap Save Image"); shot("first-time")
        tap("Go on")
        XCTAssert(app.cells["Save Image"].firstMatch.waitForExistence(timeout: patience)); shot("share-list")
        share("Save Image")
        let ask = question("Allow")
        if ask.waitForExistence(timeout: 5) { ask.tap() }
        seen("Did you pay it?"); shot("did-you-pay")
        tap("Paid"); seen("Noted as paid on"); shot("paid")
        app.navigationBars.firstMatch.buttons.element(boundBy: 0).tap()
        button("Memory").tap(); seen("Kept payees"); seen("Musterstrom GmbH"); shot("payees")
        tap("Forget: Musterstrom GmbH")
        XCTAssert(app.staticTexts["Musterstrom GmbH"].waitForNonExistence(timeout: patience))
        XCTAssert(server.chats.isEmpty, "nothing was sent")
    }
    func testKeepQuestionAndKeptPayees() throws {
        let tag = ProcessInfo.processInfo.environment["SHOT_TAG"] ?? "light-normal"
        let theme = tag.hasPrefix("dark") ? "dark" : "light"
        if let size = ProcessInfo.processInfo.environment["CABOOSE_TEXT_SIZE"] { app.launchArguments += ["-UIPreferredContentSizeCategoryName", size] }
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_CAMERA"] = try page(["Musterstrom", "Rechnungsbetrag   84,30 €"], code: musterstrom)
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay Musterstrom")
        seen("Keep Musterstrom and this account for next time?")
        bring("Keep")
        let q = app.staticTexts["Keep Musterstrom and this account for next time?"].firstMatch
        if q.exists, q.frame.minY < 155 { drag(false, 0.10, slow: true) }
        shot("bill-card-question-\(tag)")
        bring("Keep")
        button("Keep").tap()
        if !q.waitForNonExistence(timeout: 3) { button("Keep").tap() }
        XCTAssert(q.waitForNonExistence(timeout: patience))
        app.navigationBars.buttons.firstMatch.tap()
        let memory = button("Memory")
        for _ in 0..<4 { if memory.exists && memory.isHittable { break }; scroll(false) }
        if !memory.exists || !memory.isHittable { bring("Memory") }
        memory.tap()
        reveal("Kept payees")
        reveal("Musterstrom")
        shot("bill-kept-payees-\(tag)")
    }
    /// The card of a bill with no link, with the line that says what to do in the bank app, for shots.
    func testCardWithTheBankAppLineForShots() throws {
        let tag = ProcessInfo.processInfo.environment["SHOT_TAG"] ?? "light-normal"
        let theme = tag.hasPrefix("dark") ? "dark" : "light"
        if let size = ProcessInfo.processInfo.environment["CABOOSE_TEXT_SIZE"] { app.launchArguments += ["-UIPreferredContentSizeCategoryName", size] }
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_CAMERA"] = try page(["Musterstrom", "Rechnungsbetrag   84,30 €"], code: musterstrom)
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay Musterstrom")
        seen("Your bank app opens empty.")
        reveal("Your bank app opens empty.")
        shot("bill-card-code-line-\(tag)")
    }
    func testCopyingParticularsPutsExactlyThatValueOnTheClipboard() throws {
        let nz = ["Example Power Limited", "Amount due: NZD 184.50", "Due date: 28.12.2026", "Payee: Example Power Limited", "Account number: 01-902-0068389-00", "Particulars: POWER 417", "Code: 0402", "Reference: 2026-0417"]
        app.launchEnvironment["CABOOSE_CAMERA"] = try page(nz)
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay Example Power Limited")
        let match = button("They match")
        if match.waitForExistence(timeout: 8) { bring("They match"); match.tap() }
        bring("Copy particulars")
        button("Copy particulars").tap()
        seen("Copied")
        let box = app.textFields["Message"].exists ? app.textFields["Message"] : app.textViews["Message"]
        XCTAssert(box.waitForExistence(timeout: patience))
        box.press(forDuration: 1.2)
        let paste = app.menuItems["Paste"].firstMatch
        XCTAssert(paste.waitForExistence(timeout: patience)); paste.tap()
        let pasted = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "POWER 417"), object: box)
        XCTAssertEqual(XCTWaiter.wait(for: [pasted], timeout: patience), .completed, "\(box.value ?? "nothing")")
    }
    func testCountryCardsForShots() throws {
        let tag = ProcessInfo.processInfo.environment["SHOT_TAG"] ?? "light-normal"
        let theme = tag.hasPrefix("dark") ? "dark" : "light"
        if let size = ProcessInfo.processInfo.environment["CABOOSE_TEXT_SIZE"] { app.launchArguments += ["-UIPreferredContentSizeCategoryName", size] }
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        let nz = ["Example Power Limited", "Amount due: NZD 184.50", "Due date: 28.12.2026", "Payee: Example Power Limited", "Account number: 01-902-0068389-00", "Particulars: POWER 417", "Code: 0402", "Reference: 2026-0417"]
        let au = ["Example Energy Australia", "BPAY", "Biller code: 75556", "Ref: 123456789012", "Amount due: AUD 245.00", "Due date: 28.12.2026", "Payee: Example Energy Australia"]
        let upi = "upi://pay?pa=merchant%40pspbank&pn=MyNameHere&tr=15330175804633937&tn=Test%20deposit%2015330175804633937%20DH0490&am=5000&cu=INR&mc=621"
        let cases: [(String, [String], String?)] = [("nz", nz, nil), ("au", au, nil), ("upi", ["Example Shop", "Total: INR 5,000.00", "Due date: 28.12.2026"], upi)]
        for (name, lines, code) in cases {
            app.terminate()
            app.launchEnvironment["CABOOSE_CAMERA"] = try page(lines, code: code)
            open()
            turnOn("Scan a bill or letter"); tap("Take a photo")
            if name == "upi" { seen("Pay MyNameHere") } else if name == "nz" { seen("Pay Example Power Limited") } else { seen("Pay Example Energy Australia") }
            let match = button("They match")
            if match.waitForExistence(timeout: 8) { bring("They match"); match.tap() }
            let ready = name == "upi" ? button("Open in my bank app") : button("Copy details")
            XCTAssert(ready.waitForExistence(timeout: patience))
            if !tag.hasSuffix("largest") {
                let notNow = button("Not now")
                if notNow.waitForExistence(timeout: 3) { notNow.tap() }
            }
            for _ in 0..<5 { app.swipeDown() }
            seen(name == "upi" ? "Pay MyNameHere" : name == "nz" ? "Pay Example Power Limited" : "Pay Example Energy Australia")
            shot("bill-\(name)-\(tag)")
        }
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
        // The card has grown past the message box, which would take a tap at its bottom.
        bring("Show the code"); tap("Show the code"); XCTAssert(app.images["Payment code"].waitForExistence(timeout: patience)); shot("code")
    }
}
