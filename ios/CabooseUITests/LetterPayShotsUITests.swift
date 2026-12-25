import XCTest

/// Shots of the payment reminder letter card with Pay it and the sentence that holds the amount, and of the compare card for two amounts.
final class LetterPayShotsUITests: ScreenTest {
    override func setUpWithError() throws {
        try super.setUpWithError()
        server.models(StandIn.models.replacing(#","image""#, with: ""))
    }
    private var folder: URL {
        let env = ProcessInfo.processInfo.environment
        let path = env["SHOTS_DIR"] ?? env["SIMULATOR_HOST_HOME"].map { "\($0)/letter-pay-shots" } ?? NSTemporaryDirectory()
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }
    private func day(_ days: Int, _ format: String) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "de_DE"); f.dateFormat = format
        return f.string(from: Calendar.current.date(byAdding: .day, value: days, to: .now)!)
    }
    private func quoted(_ s: String) -> String { String(decoding: try! JSONEncoder().encode(s), as: UTF8.self) }
    private var last: String { day(26, "dd.MM.yyyy") }
    private var appointment: String { day(30, "dd.MM.yyyy") }
    private func page(_ compare: Bool) -> [String] {
        ["Amt Beispielstadt", "Beispielweg 4, 12345 Beispielstadt", "Empfänger: Amt Beispielstadt",
         compare ? "Bitte zahlen Sie 25,00 EUR Gebühr und 78,50 EUR Gesamtbetrag bis \(last)." : "Bitte zahlen Sie die Rechnung bis \(last).",
         compare ? "" : "Gesamtbetrag 84,30 EUR", "Termin am \(appointment).", "IBAN DE89 3704 0044 0532 0130 00"].filter { !$0.isEmpty }
    }
    private func said(_ compare: Bool) -> String {
        let quote = compare ? "Bitte zahlen Sie 25,00 EUR Gebühr und 78,50 EUR Gesamtbetrag bis \(last)." : "Bitte zahlen Sie die Rechnung bis \(last)."
        let pay = "{\"kind\":\"do\",\"words\":\"Pay the invoice\",\"label\":\"pay\",\"last_day\":\"\(day(26, "yyyy-MM-dd"))\",\"quote\":\(quoted(quote))}"
        let visit = "{\"kind\":\"appointment\",\"words\":\"Talk at the office\",\"value\":\"\(day(30, "yyyy-MM-dd"))\",\"quote\":\(quoted("Termin am \(appointment)."))}"
        return "{\"sender\":\"Amt Beispielstadt\",\"about\":\"It asks for payment.\",\"items\":[\(pay),\(visit)]}"
    }
    private func scan(_ compare: Bool) throws {
        let lines = page(compare)
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor(white: 0.94, alpha: 1).setFill(); c.fill(box)
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 90, y: 140 + i * 60), withAttributes: [.font: UIFont.systemFont(ofSize: 25)]) }
        }.write(to: file)
        app.launchEnvironment["CABOOSE_CAMERA"] = file.path()
        server.add(.words(said(compare)))
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay the invoice"); seen("Pay it"); seen(compare ? "Letter. Compare" : "Letter. Check")
        if !compare { seen("Confirm this amount with your letter. It says: \"Gesamtbetrag 84,30 EUR\""); seen("Confirm €84.30") }
        XCTAssertFalse(app.buttons["It is right"].exists)
    }
    private func run(_ compare: Bool, _ name: String) throws {
        for size in ["normal", "largest"] {
            app.terminate()
            app.launchArguments = textSize(size)
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
            try scan(compare)
            for look in ["light", "dark"] {
                switchLook(look); ground(isDark: look == "dark"); screenAtRest()
                shot("ios-\(name)-\(look)-\(size)")
                if !compare { shot("ios-letter-confirm-one-\(look)-\(size)") }
            }
            if !compare {
                switchLook("light"); ground(isDark: false)
                tap("Confirm €84.30")
                seen("It asks for €84.30."); seen("Pay it"); seen("Change amount")
                XCTAssertFalse(app.staticTexts["It asks for payment."].exists)
                shot("ios-letter-pay-after-light-\(size)")
                switchLook("dark"); ground(isDark: true); screenAtRest()
                shot("ios-letter-pay-after-dark-\(size)")
            }
        }
    }
    private func scanBill() throws {
        let lines = ["Musterstrom GmbH", "Rechnungsnummer: RE-2026-01", "Rechnungsdatum: 10.12.2026", "Gesamtbetrag 84,30 EUR", "Zahlbar bis \(last)", "Empfänger: Musterstrom GmbH", "IBAN DE89 3704 0044 0532 0130 00"]
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor(white: 0.94, alpha: 1).setFill(); c.fill(box)
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 90, y: 140 + i * 60), withAttributes: [.font: UIFont.systemFont(ofSize: 25)]) }
        }.write(to: file)
        app.launchEnvironment["CABOOSE_CAMERA"] = file.path()
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay Musterstrom GmbH")
    }
    private func scanSure() throws {
        let lines = page(false), quotePay = "Bitte zahlen Sie die Rechnung bis \(last).", quoteMoney = "Gesamtbetrag 84,30 EUR"
        let pay = "{\"kind\":\"do\",\"words\":\"Pay the invoice\",\"label\":\"pay\",\"last_day\":\"\(day(26, "yyyy-MM-dd"))\",\"quote\":\(quoted(quotePay))}"
        let money = "{\"kind\":\"money\",\"words\":\"\",\"value\":\"84.30 EUR\",\"label\":\"asked\",\"quote\":\(quoted(quoteMoney))}"
        let visit = "{\"kind\":\"appointment\",\"words\":\"Talk at the office\",\"value\":\"\(day(30, "yyyy-MM-dd"))\",\"quote\":\(quoted("Termin am \(appointment)."))}"
        let said = "{\"sender\":\"Amt Beispielstadt\",\"about\":\"It asks for payment.\",\"items\":[\(pay),\(money),\(visit)]}"
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor(white: 0.94, alpha: 1).setFill(); c.fill(box)
            for (i, l) in lines.enumerated() { (l as NSString).draw(at: CGPoint(x: 90, y: 140 + i * 60), withAttributes: [.font: UIFont.systemFont(ofSize: 25)]) }
        }.write(to: file)
        app.launchEnvironment["CABOOSE_CAMERA"] = file.path()
        server.add(.words(said))
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay the invoice"); seen("It asks for €84.30."); seen("It asks for payment.")
    }
    func testPayCard() throws { try run(false, "letter-pay-before") }
    func testCompareCard() throws { try run(true, "letter-compare") }
    func testSureSumKeepsTheSentence() throws {
        for size in ["normal", "largest"] {
            app.terminate()
            app.launchArguments = textSize(size)
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
            try scanSure()
            for look in ["light", "dark"] {
                switchLook(look); ground(isDark: look == "dark"); screenAtRest()
                shot("ios-letter-sure-sentence-\(look)-\(size)")
            }
        }
    }
    func testBillCardHeadingLargest() throws {
        for look in ["light", "dark"] {
            app.terminate()
            app.launchArguments = textSize("largest")
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
            try scanBill()
            switchLook(look); ground(isDark: look == "dark"); screenAtRest()
            shot("ios-bill-heading-\(look)-largest")
        }
    }
}
