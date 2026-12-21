import UIKit
import XCTest

/// Pictures of the sections and the month of Your bills, light and dark, normal and largest text: its page with eight invented bills, the month
/// line opened, and the page of a case that the model was not sure of, before and after it is moved.
final class BillsSectionsShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "bills4-iphone-shots").path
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

    private func launch(_ size: String, _ env: [String: String]) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size == "large" ? "largest" : "normal")
        app.launchEnvironment["CABOOSE_FRESH"] = "1"; app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        // Each launch has only its own seed.
        for k in ["CABOOSE_SEED_BILL", "CABOOSE_SEED_HEALTH", "CABOOSE_CAMERA", "CABOOSE_SERVER_URL"] { app.launchEnvironment[k] = nil }
        for (k, v) in env { app.launchEnvironment[k] = v }
        app.launch()
    }

    private func label(_ start: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }
    private func bring(_ e: XCUIElement) {
        for _ in 0..<12 where !(e.exists && e.isHittable && e.frame.maxY < app.frame.height - 120) { app.swipeUp() }
        XCTAssert(e.exists && e.isHittable, "\(e) is not on the screen")
    }
    /// The bottom of the bar on top, under which nothing is read.
    private var barBottom: CGFloat { max(app.navigationBars.firstMatch.frame.maxY, 110) }
    /// Puts the start of a section just under the bar, in slow drags that stop before they let go, so that the list does not run on. False when
    /// the page ends before it gets there.
    @discardableResult private func toTop(_ e: XCUIElement) -> Bool {
        for _ in 0..<12 where !(e.exists && e.isHittable && e.frame.maxY < app.frame.height - 140) { app.swipeUp() }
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
        lightAndDark { shot("iphone-\(name)-\($0)-\(tag)") }
        var n = 2
        for h in headings {
            let e = app.staticTexts[h].firstMatch
            let before = e.exists ? e.frame.minY : nil
            for _ in 0..<10 where !e.exists { app.swipeUp() }
            guard e.exists else { continue }
            let top = toTop(e)
            if !top, let before, abs(before - e.frame.minY) < 120 { break }
            lightAndDark { shot("iphone-\(name)-\(n)-\($0)-\(tag)") }; n += 1
            if !top { break }
        }
    }
    private func clear(_ tag: String) {
        for f in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where f.lastPathComponent.hasSuffix("-\(tag).png") { try? FileManager.default.removeItem(at: f) }
    }


    private func run(size: String) throws {
        let tag = size
        for look in ["light", "dark"] { clear("\(look)-\(tag)") }
        launch(size, ["CABOOSE_SEED_BILL": "yours", "CABOOSE_SERVER_URL": server.url])
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience), "the page is drawn by its recipe")
        pages("yours", tag, ["To pay next", "Medical", "Fines and fees", "Taxes"])
        // The month, from its line under To pay next.
        for _ in 0..<14 { app.swipeDown() }
        // The amount and its currency are kept together by a no-break space, see BillCasePage.keep.
        let line = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "EUR due")).firstMatch
        bring(line)
        line.tap()
        XCTAssertTrue(app.staticTexts["Not counted: check the amount"].waitForExistence(timeout: patience), "the month opens")
        lightAndDark { shot("iphone-month-\($0)-\(tag)") }
        app.buttons["Done"].tap()
        // The case that the model was not sure of, and the choice of another section.
        let maler = label("Malerbetrieb Lindner. ")
        bring(maler)
        maler.tap()
        XCTAssertTrue(app.staticTexts["Section not sure. Move it if it is wrong."].waitForExistence(timeout: patience), "the page says the section is not sure")
        pages("case", tag, ["Section", "Steps"])
        for _ in 0..<14 { app.swipeDown() }
        let move = app.buttons["Move to another section"]
        bring(move)
        move.tap()
        let fines = app.buttons["Move the bill to Fines and fees"]
        XCTAssertTrue(fines.waitForExistence(timeout: patience), "the other sections are offered")
        // The list is under the button: from the top, a swipe at a time until the row can be tapped.
        for _ in 0..<14 { app.swipeDown() }
        for _ in 0..<12 where !fines.isHittable { app.swipeUp() }
        XCTAssertTrue(fines.isHittable, "the row is on the screen")
        lightAndDark { shot("iphone-move-\($0)-\(tag)") }
        fines.tap()
        XCTAssertTrue(label("Moved to Fines and fees").waitForExistence(timeout: patience), "the receipt says where it went")
        for _ in 0..<4 { app.swipeDown() }
        lightAndDark { shot("iphone-moved-\($0)-\(tag)") }
    }

    func testNormal() throws { try run(size: "normal") }
    func testLarge() throws { try run(size: "large") }
}
