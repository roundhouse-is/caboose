import CoreImage.CIFilterBuiltins
import UIKit
import XCTest

/// The card of a bill after the bank app: one question, and It did not work under it. Shots in light and dark, normal and largest text.
final class BillAnswerUITests: ScreenTest {
    override func setUpWithError() throws {
        try super.setUpWithError()
        // Text-only models, so the phone reads the drawn page and nothing goes to the server.
        server.models(StandIn.models.replacing(#","image""#, with: ""))
    }
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot(), env = ProcessInfo.processInfo.environment
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        guard let path = env["SHOTS_DIR"] ?? env["SIMULATOR_HOST_HOME"].map({ "\($0)/bill-answer-shots" }) else { return }
        let folder = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }
    private func page() throws -> String {
        let box = CGRect(x: 0, y: 0, width: 1_240, height: 1_754), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString).jpg"), format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let f = CIFilter.qrCodeGenerator()
        f.message = Data("BCD\n002\n1\nSCT\n\nMusterstrom\nDE71110220330123456789\nEUR84.30\n\nRF18539007547034".utf8); f.correctionLevel = "M"
        let code = f.outputImage!.transformed(by: .init(scaleX: 5, y: 5))
        try UIGraphicsImageRenderer(size: box.size, format: format).jpegData(withCompressionQuality: 0.9) { c in
            UIColor(white: 0.94, alpha: 1).setFill(); c.fill(box)
            for (i, l) in ["Musterstrom", "Rechnungsbetrag   84,30 €"].enumerated() { (l as NSString).draw(at: CGPoint(x: 130, y: 150 + i * 56), withAttributes: [.font: UIFont.systemFont(ofSize: 25)]) }
            UIImage(cgImage: CIContext().createCGImage(code, from: code.extent)!).draw(at: CGPoint(x: 820, y: 1_300))
        }.write(to: file)
        return file.path()
    }
    /// The card once the person is back: the details were copied, which counts as having been in the bank app.
    private func back(_ before: () -> Void = {}) throws {
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_CAMERA"] = try page()
        open()
        turnOn("Scan a bill or letter"); tap("Take a photo")
        seen("Pay Musterstrom")
        tap("Not now")
        before()
        bring("Copy details"); app.buttons["Copy details"].firstMatch.tap(); seen("Copy one at a time")
        app.navigationBars["Copy details"].buttons["Close"].tap()
        XCTAssert(app.staticTexts["Did you pay it?"].waitForExistence(timeout: patience))
    }
    /// Brings the button up from under the message box.
    private func bring(_ name: String) {
        let b = app.buttons[name].firstMatch
        for _ in 0..<8 where !(b.exists && b.isHittable && b.frame.maxY < app.frame.height - 130) { app.swipeUp(velocity: .slow) }
        XCTAssert(b.exists && b.isHittable, "\(name) is not on the screen")
        settled(b)
    }

    func testTheCardAsksOnlyWhetherItIsPaid() throws {
        try back()
        XCTAssertFalse(app.buttons["It opened without the details"].exists, "no question about the details is left")
        bring("It did not work")
        let not = app.buttons["It did not work"].firstMatch.frame, paid = app.buttons["Paid"].firstMatch.frame
        XCTAssertLessThan(app.buttons["Not yet"].firstMatch.frame.minX, paid.minX)
        XCTAssertGreaterThanOrEqual(not.minY, paid.maxY)
        XCTAssertGreaterThanOrEqual(not.height, 44)
        tap("It did not work")
        seen("Try another way"); seen("Save picture"); seen("Send the original bill")
        XCTAssertFalse(app.staticTexts["Did your bank app open without the details?"].exists)
        app.buttons["Close"].firstMatch.tap()
        XCTAssert(app.buttons["Save picture"].waitForNonExistence(timeout: patience))
        tap("Paid"); seen("Noted as paid on")
    }
    /// A bill that the person made private goes to no other app without the screen lock.
    func testTheOriginalOfAPrivateBillAsksForTheLock() throws {
        app.launchEnvironment.merge(["CABOOSE_LOCK": "on", "CABOOSE_LOCK_PROMPT": "no"]) { $1 }
        try back {
            bring("More for this bill"); tap("More for this bill"); tap("Show the bill"); tap("More for the bill"); tap("Make private")
            XCTAssert(app.navigationBars["Bill"].waitForNonExistence(timeout: patience), "the pages of the bill are open without the lock")
        }
        bring("It did not work"); tap("It did not work"); tap("Send the original bill")
        XCTAssertFalse(app.otherElements["ActivityListView"].waitForExistence(timeout: 3), "the bill goes out without the lock")
    }
    /// Both looks. The ground is checked too, because a page can keep the old look for a moment.
    private func looks(_ name: String, _ size: String) {
        lightAndDark { ground(isDark: $0 == "dark"); shot("ios-bill-\(name)-\($0)-\(size)") }
        switchLook("light"); ground(isDark: false)
    }
    func testShots() throws {
        for size in ["normal", "largest"] {
            app.terminate()
            app.launchArguments = textSize(size)
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            try back {
                seen("Pick the code from your photos.")
                // At the largest text the steps are below the fold, so their button is brought to the top.
                let open = app.buttons["Open in my bank app"].firstMatch
                for _ in 0..<12 where size == "largest" && open.frame.minY > 160 {
                    app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.6)).press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: .init(dx: 0.5, dy: 0.45)), withVelocity: .slow, thenHoldForDuration: 0.1)
                }
                looks("steps", size)
            }
            bring("It did not work")
            looks("question", size)
            tap("It did not work"); seen("Try another way")
            looks("not-worked", size)
        }
    }
}
