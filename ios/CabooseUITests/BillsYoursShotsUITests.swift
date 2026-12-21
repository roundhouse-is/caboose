import CoreImage.CIFilterBuiltins
import UIKit
import XCTest

/// Pictures of Your bills, light and dark, normal and largest text: its page with five invented bills, the page of a case before and after Paid,
/// the row of New folder that starts it, the folder of one scanned bill with and without a changed account, and a scanned bill that goes into
/// Your bills by itself.
final class BillsYoursShotsUITests: ScreenTest {
    override func setUp() async throws {
        try await super.setUp()
        // Text-only models, so the phone reads the drawn bill and the server does not answer it with words of its own.
        server.models(StandIn.models.replacing(#","image""#, with: ""))
    }
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "bills3-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    /// iOS asks about notifications once for each install; a shot under that alert shows nothing of the page.
    private func noAlert() {
        let allow = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Allow"]
        if allow.waitForExistence(timeout: 2) { allow.tap() }
        XCTAssertFalse(allow.exists, "a system alert covers the page")
    }

    private func shot(_ name: String) {
        noAlert()
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(_ theme: String, _ size: String, _ env: [String: String]) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size == "large" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launchEnvironment["CABOOSE_FRESH"] = "1"; app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        // Each launch has only its own seed.
        for k in ["CABOOSE_SEED_BILL", "CABOOSE_SEED_HEALTH", "CABOOSE_CAMERA", "CABOOSE_SERVER_URL"] { app.launchEnvironment[k] = nil }
        for (k, v) in env { app.launchEnvironment[k] = v }
        app.launch()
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

    private func label(_ start: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }
    private func bring(_ e: XCUIElement) {
        into(e, 120)
        XCTAssert(e.exists && e.isHittable, "\(e) is not on the screen")
    }
    /// Brings `e` between the bar and `room` above the bottom edge in slow drags, either way. A swipe moves a page of the largest text further
    /// than one row, so it can pass a row by, and a row that has gone off the top is no longer there to be found.
    private func into(_ e: XCUIElement, _ room: CGFloat) {
        let origin = app.coordinate(withNormalizedOffset: .zero), h = app.frame.height
        func drag(_ from: CGFloat, _ to: CGFloat) {
            origin.withOffset(CGVector(dx: app.frame.midX, dy: h * from)).press(forDuration: 0.05, thenDragTo: origin.withOffset(CGVector(dx: app.frame.midX, dy: h * to)), withVelocity: .slow, thenHoldForDuration: 0.4)
        }
        for _ in 0..<24 {
            if e.exists, e.isHittable, e.frame.minY >= barBottom, e.frame.maxY < h - room { return }
            if e.exists, e.frame.minY < barBottom { drag(0.40, 0.60) } else { drag(0.72, 0.42) }
        }
    }
    /// The bottom of the bar on top, under which nothing is read.
    private var barBottom: CGFloat { max(app.navigationBars.firstMatch.frame.maxY, 110) }
    /// Puts the start of a section just under the bar, in slow drags that stop before they let go, so that the list does not run on. False when
    /// the page ends before it gets there.
    @discardableResult private func toTop(_ e: XCUIElement) -> Bool {
        into(e, 140)
        XCTAssert(e.exists, "\(e) is not on the page")
        let target = barBottom + 4, origin = app.coordinate(withNormalizedOffset: .zero)
        // The list moves only once the finger has gone some way, so each drag goes that much further than the list has to.
        var slop: CGFloat = 0
        for _ in 0..<6 {
            let y = e.frame.minY, rest = y - target
            if abs(rest) < 6 { return true }
            let finger = rest + (rest > 0 ? slop : -slop), from = rest > 0 ? y + 4 : target + 4 - finger
            origin.withOffset(CGVector(dx: 30, dy: from)).press(forDuration: 0.05, thenDragTo: origin.withOffset(CGVector(dx: 30, dy: from - finger)), withVelocity: .slow, thenHoldForDuration: 0.6)
            let moved = y - e.frame.minY
            if abs(moved) < 2 {
                // A long drag that moves nothing is the end of the page.
                if abs(finger) > 150 { return false }
                slop += 40
                continue
            }
            slop = max(0, abs(finger) - abs(moved))
        }
        return abs(e.frame.minY - target) < 12
    }
    /// The page from its top, then from each heading that the page can bring to the top. Where the page ends first, the end is shot once, and
    /// only when it shows more than the shot before.
    private func pages(_ name: String, _ tag: String, _ headings: [String]) {
        shot("iphone-\(name)-\(tag)")
        var n = 2
        for h in headings {
            let e = app.staticTexts[h].firstMatch
            let before = e.exists ? e.frame.minY : nil
            for _ in 0..<10 where !e.exists { app.swipeUp() }
            guard e.exists else { continue }
            let top = toTop(e)
            if !top, let before, abs(before - e.frame.minY) < 120 { break }
            shot("iphone-\(name)-\(n)-\(tag)"); n += 1
            if !top { break }
        }
    }
    private func clear(_ tag: String) {
        for f in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where f.lastPathComponent.hasSuffix("-\(tag).png") { try? FileManager.default.removeItem(at: f) }
    }

    private func run(theme: String, size: String) throws {
        let tag = "\(theme)-\(size)"
        clear(tag)
        // The page, seeded with one bill of each state.
        launch(theme, size, ["CABOOSE_SEED_BILL": "yours", "CABOOSE_SERVER_URL": server.url])
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience), "the page is drawn by its recipe")
        XCTAssertFalse(label("Your turn").exists, "Your bills has no Your turn on top")
        pages("yours", tag, ["To pay next", "Bills", "Papers"])
        // The case of the bill due soon, then Paid.
        // Back to the top, where the case is: at the largest text the page is long, and a row far above is not there to be found.
        let next = app.staticTexts["To pay next"].firstMatch
        for _ in 0..<14 where !(next.exists && next.isHittable) { app.swipeDown() }
        let soon = label("Stromwerk Beispiel. ")
        bring(soon)
        soon.tap()
        let paid = app.buttons["Paid, mark it paid"]
        XCTAssertTrue(paid.waitForExistence(timeout: patience) || label("Amount now").exists, "the case page opens")
        pages("case-open", tag, ["Pay to", "Steps"])
        bring(paid)
        paid.tap()
        XCTAssertTrue(app.buttons["Not paid after all"].waitForExistence(timeout: patience), "Paid marks the bill paid")
        XCTAssertTrue(label("Marked paid").exists, "the receipt says so")
        // The name of the bill on top, with the receipt under it.
        for _ in 0..<4 { app.swipeDown() }
        shot("iphone-case-paid-\(tag)")
        // New folder, step 1, with the row of Your bills, before Your bills is started.
        launch(theme, size, ["CABOOSE_SEED_HEALTH": "start"])
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Your bills. Bills and what is left to pay")).firstMatch
        XCTAssertTrue(app.staticTexts["Step 1 of 3"].waitForExistence(timeout: patience), "New folder is open")
        bring(row)
        shot("iphone-newfolder-\(tag)")
        // A folder made from a scanned bill, and the same with a mail that names another account.
        for seed in ["folder", "changed"] {
            launch(theme, size, ["CABOOSE_SEED_BILL": seed, "CABOOSE_SERVER_URL": server.url])
            XCTAssertTrue(app.staticTexts["Where it stands"].waitForExistence(timeout: patience), "the folder of the bill is open")
            pages("bill-\(seed)", tag, ["Numbers and people", "Timeline", "Papers"])
        }
        // A scanned bill goes into Your bills by itself: the invented test bill of Android's seed_bill=kept.
        let epc = "BCD\n002\n1\nSCT\n\nMuster Praxis GmbH\nDE89370400440532013000\nEUR1.00\n\n\nTEST 4711"
        launch(theme, size, ["CABOOSE_SEED_BILL": "yours", "CABOOSE_SERVER_URL": server.url,
                             "CABOOSE_CAMERA": try page(["Muster Praxis GmbH", "Rechnungsbetrag   1,00 EUR", "Verwendungszweck: TEST 4711"], code: epc)])
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience), "Your bills is there")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        tapFirst(app.buttons["New chat"], until: app.buttons["Add to your message"])
        turnOn("Scan a bill or letter"); tap("Take a photo")
        let kept = app.staticTexts["Kept in your bills."]
        XCTAssertTrue(kept.waitForExistence(timeout: patience), "the bill went into Your bills by itself")
        XCTAssertFalse(label("Keep Muster Praxis GmbH").exists, "a kept bill does not ask to keep its payee")
        XCTAssertTrue(app.buttons["More for this bill"].exists, "the rest is under More")
        let head = label("Bill. ")
        for _ in 0..<8 where !(head.exists && head.isHittable) { app.swipeDown() }
        toTop(head)
        shot("iphone-card-\(tag)")
        toTop(kept)
        shot("iphone-card-2-\(tag)")
    }

    func testLightNormal() throws { try run(theme: "light", size: "normal") }
    func testDarkNormal() throws { try run(theme: "dark", size: "normal") }
    func testLightLarge() throws { try run(theme: "light", size: "large") }
    func testDarkLarge() throws { try run(theme: "dark", size: "large") }
}
