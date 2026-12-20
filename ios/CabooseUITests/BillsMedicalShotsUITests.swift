import UIKit
import XCTest

/// Pictures of the medical section of Your bills, light and dark, normal and largest text: the visit lines over their bills, and the page of a
/// bill that a billing service sent for a practice, with its link to the visit in Your health.
final class BillsMedicalShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "bills5-iphone-shots").path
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
        launch(theme, size, ["CABOOSE_SEED_BILL": "medical", "CABOOSE_SERVER_URL": server.url])
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience), "the page is drawn by its recipe")
        pages("medical", tag, ["Medical"])
        let case1 = label("Praxis Dr. Muster. ")
        bring(case1)
        case1.tap()
        XCTAssertTrue(app.buttons["See the visit in Your health"].waitForExistence(timeout: patience), "the case links to the visit")
        pages("case", tag, ["Visit", "Pay to", "Steps"])
        for _ in 0..<14 { app.swipeDown() }
        let visit = app.buttons["See the visit in Your health"]
        bring(visit)
        visit.tap()
        // Your health is behind its lock: it opens on its appointment, or on the lock that guards it.
        XCTAssertTrue(label("Appointment at Praxis Dr. Muster").waitForExistence(timeout: patience) || app.buttons["Unlock"].exists, "Your health opens")
        shot("iphone-visit-\(tag)")
    }

    func testLightNormal() throws { try run(theme: "light", size: "normal") }
    func testDarkNormal() throws { try run(theme: "dark", size: "normal") }
    func testLightLarge() throws { try run(theme: "light", size: "large") }
    func testDarkLarge() throws { try run(theme: "dark", size: "large") }
}
