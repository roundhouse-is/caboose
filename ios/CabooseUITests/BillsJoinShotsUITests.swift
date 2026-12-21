import UIKit
import XCTest

/// Pictures of reminders that joined their invoice, light and dark, normal and largest text: Your bills with the case of a reminder, the page of
/// that case with its steps, a case whose sum does not hold, and a paper to compare with its earlier one.
final class BillsJoinShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "bills-join-iphone-shots").path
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

    private func label(_ start: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }
    private func bring(_ e: XCUIElement) {
        for _ in 0..<12 where !(e.exists && e.isHittable && e.frame.maxY < app.frame.height - 120) { app.swipeUp() }
        XCTAssert(e.exists && e.isHittable, "\(e) is not on the screen")
    }
    /// Brings a row wholly between the bar and the bottom edge, in slow drags either way. A row whose middle is under the bottom edge counts as
    /// hittable, and a tap there opens nothing.
    private func whole(_ e: XCUIElement) {
        let origin = app.coordinate(withNormalizedOffset: .zero), h = app.frame.height
        func drag(_ from: CGFloat, _ to: CGFloat) {
            origin.withOffset(CGVector(dx: app.frame.midX, dy: h * from)).press(forDuration: 0.05, thenDragTo: origin.withOffset(CGVector(dx: app.frame.midX, dy: h * to)), withVelocity: .slow, thenHoldForDuration: 0.4)
        }
        for _ in 0..<24 {
            if e.exists, e.isHittable, e.frame.minY >= barBottom, e.frame.maxY <= h - 40 { return }
            if e.exists, e.frame.minY < barBottom { drag(0.40, 0.60) } else { drag(0.72, 0.42) }
        }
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
        shot("ios-\(name)-\(tag)")
        var n = 2
        for h in headings {
            let e = app.staticTexts[h].firstMatch
            let before = e.exists ? e.frame.minY : nil
            for _ in 0..<10 where !e.exists { app.swipeUp() }
            guard e.exists else { continue }
            let top = toTop(e)
            if !top, let before, abs(before - e.frame.minY) < 120 { break }
            shot("ios-\(name)-\(n)-\(tag)"); n += 1
            if !top { break }
        }
    }
    private func clear(_ tag: String) {
        for f in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where f.lastPathComponent.hasSuffix("-\(tag).png") { try? FileManager.default.removeItem(at: f) }
    }

    private func run(theme: String, size: String) throws {
        let tag = "\(theme)-\(size == "large" ? "largest" : size)"
        clear(tag)
        launch(theme, size, ["CABOOSE_SEED_BILL": "join", "CABOOSE_SERVER_URL": server.url])
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience), "the page is drawn by its recipe")
        pages("yours", tag, ["Bills", "Medical", "Subscriptions and contracts", "One-off bills"])
        for (name, prefix, headings) in [("case-reminder", "Praxis Dr. Muster. Reminder 1", ["Steps"]), ("case-sum", "Stromwerk Beispiel. Reminder 1", ["Steps"]), ("compare", "Malerbetrieb Lindner. Reminder 1", ["Is this the same bill?", "Steps"]), ("case-collector", "Kraftraum Studio. With Inkasso", ["Steps"]), ("case-final", "Funkwelle Mobil. Final notice", ["Steps"])] {
            launch(theme, size, ["CABOOSE_SEED_BILL": "join", "CABOOSE_SERVER_URL": server.url])
            XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience))
            let row = label(prefix)
            whole(row)
            row.tap()
            XCTAssertTrue(app.buttons["Paid, mark it paid"].waitForExistence(timeout: patience) || label("Amount now").exists, "the case page opens")
            pages(name, tag, headings)
            // The decision of Compare, and Pay with Paid, each brought into view.
            if name == "compare" { for _ in 0..<4 { app.swipeDown() }; bring(app.buttons["These papers are the same bill"]); shot("ios-compare-decision-\(tag)") }
            if name == "case-reminder" { for _ in 0..<4 { app.swipeDown() }; bring(app.buttons["Paid, mark it paid"]); shot("ios-case-reminder-pay-\(tag)") }
        }
    }

    /// The month page while a Compare is open: that case is not counted and the page says why.
    private func month(theme: String, size: String) throws {
        let tag = "\(theme)-\(size == "large" ? "largest" : size)"
        launch(theme, size, ["CABOOSE_SEED_BILL": "join", "CABOOSE_SERVER_URL": server.url])
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience))
        let line = app.buttons.matching(NSPredicate(format: "label CONTAINS 'waiting for your answer'")).firstMatch
        bring(line)
        line.tap()
        XCTAssertTrue(app.buttons["Done"].waitForExistence(timeout: patience), "the month opens")
        shot("ios-month-\(tag)")
        for i in 2...3 where app.buttons["Done"].exists { app.swipeUp(); shot("ios-month-\(i)-\(tag)") }
    }

    func testMonthLightNormal() throws { try month(theme: "light", size: "normal") }
    func testMonthLightLargest() throws { try month(theme: "light", size: "large") }
    func testMonthDarkNormal() throws { try month(theme: "dark", size: "normal") }
    func testMonthDarkLargest() throws { try month(theme: "dark", size: "large") }
    func testLightNormal() throws { try run(theme: "light", size: "normal") }
    func testLightLargest() throws { try run(theme: "light", size: "large") }
    func testDarkNormal() throws { try run(theme: "dark", size: "normal") }
    func testDarkLargest() throws { try run(theme: "dark", size: "large") }
}
