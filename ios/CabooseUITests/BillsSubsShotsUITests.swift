import UIKit
import XCTest

/// Pictures of subscriptions in Your bills, light and dark, normal and largest text: the section with its total and rows, a subscription case
/// with its contract, the cancellation mail sheet, the 14-day cancel row in Your turn, and the Add the contract sheet.
final class BillsSubsShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "bills6-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func noAlert() {
        let board = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let deny = board.buttons["Don't Allow"].firstMatch
        if deny.waitForExistence(timeout: 1) { deny.tap() }
        let allow = board.buttons["Allow"].firstMatch
        if allow.waitForExistence(timeout: 1) { allow.tap() }
        XCTAssertFalse(allow.exists || deny.exists, "a system alert covers the page")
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
        for k in ["CABOOSE_SEED_BILL", "CABOOSE_SEED_HEALTH", "CABOOSE_CAMERA", "CABOOSE_SERVER_URL", "CABOOSE_SEED_SCREEN", "CABOOSE_SEED_ACTIONS"] { app.launchEnvironment[k] = nil }
        for (k, v) in env { app.launchEnvironment[k] = v }
        app.launch()
    }

    private func label(_ start: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch }
    private func bring(_ e: XCUIElement) {
        let origin = app.coordinate(withNormalizedOffset: .zero)
        for _ in 0..<24 where !(e.exists && e.isHittable && e.frame.maxY < app.frame.height - 80) {
            origin.withOffset(CGVector(dx: app.frame.midX, dy: app.frame.height * 0.72))
                .press(forDuration: 0.05, thenDragTo: origin.withOffset(CGVector(dx: app.frame.midX, dy: app.frame.height * 0.32)), withVelocity: .slow, thenHoldForDuration: 0.4)
        }
        XCTAssert(e.exists && e.isHittable, "\(e) is not on the screen")
    }
    /// The bottom of the bar on top, under which nothing is read.
    private var barBottom: CGFloat { max(app.navigationBars.firstMatch.frame.maxY, 110) }
    /// Puts the start of a section just under the bar, in slow drags that stop before they let go, so that the list does not run on.
    @discardableResult private func toTop(_ e: XCUIElement) -> Bool {
        for _ in 0..<12 where !(e.exists && e.isHittable && e.frame.maxY < app.frame.height - 140) { app.swipeUp() }
        XCTAssert(e.exists, "\(e) is not on the page")
        let target = barBottom + 4, origin = app.coordinate(withNormalizedOffset: .zero)
        var slop: CGFloat = 0
        for _ in 0..<6 {
            let y = e.frame.minY, rest = y - target
            if abs(rest) < 6 { return true }
            let finger = rest + (rest > 0 ? slop : -slop), from = rest > 0 ? y + 4 : target + 4 - finger
            origin.withOffset(CGVector(dx: 30, dy: from)).press(forDuration: 0.05, thenDragTo: origin.withOffset(CGVector(dx: 30, dy: from - finger)), withVelocity: .slow, thenHoldForDuration: 0.6)
            let moved = y - e.frame.minY
            if abs(moved) < 2 {
                if abs(finger) > 150 { return false }
                slop += 40
                continue
            }
            slop = max(0, abs(finger) - abs(moved))
        }
        return abs(e.frame.minY - target) < 12
    }
    private func clear(_ tag: String) {
        for f in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where f.lastPathComponent.hasSuffix("-\(tag).png") { try? FileManager.default.removeItem(at: f) }
    }

    private func run(theme: String, size: String) throws {
        let tag = "\(theme)-\(size == "large" ? "largest" : size)"
        clear(tag)
        // The subscription section, a case, the cancellation mail and the Add the contract sheet, in one launch.
        launch(theme, size, ["CABOOSE_SEED_BILL": "subscriptions", "CABOOSE_SERVER_URL": server.url])
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience), "the page is drawn by its recipe")
        shot("iphone-subs-top-\(tag)")
        let heading = app.staticTexts["Subscriptions and contracts"].firstMatch
        for _ in 0..<12 where !heading.exists { app.swipeUp() }
        XCTAssertTrue(heading.exists, "the subscriptions section is on the page")
        toTop(heading)
        shot("iphone-subs-\(tag)")

        // A subscription case with its contract.
        let stream = label("StreamBox, streaming.")
        bring(stream)
        stream.tap()
        XCTAssertTrue(app.buttons["Write to cancel StreamBox"].waitForExistence(timeout: patience), "the subscription case opens")
        shot("iphone-case-\(tag)")
        if size == "large" {
            let term = label("Term")
            toTop(term)
            XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Mindestlaufzeit: 12 Monate")).firstMatch.exists, "the term quote is visible")
            XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Kündigungsfrist: 1 Monat")).firstMatch.exists, "the notice quote is visible")
            XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Verlängerung: 12 Monate")).firstMatch.exists, "the renewal quote is visible")
            shot("iphone-case-contract-\(tag)")
            bring(app.buttons["Write to cancel StreamBox"])
            shot("iphone-case-cancel-\(tag)")
        } else {
            toTop(app.staticTexts["Subscription"].firstMatch)
            shot("iphone-case-contract-\(tag)")
            bring(app.buttons["Write to cancel StreamBox"])
            shot("iphone-case-cancel-\(tag)")
        }
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(label("Kraftraum Studio, gym.").waitForExistence(timeout: patience), "the folder is back")
        for _ in 0..<12 { app.swipeDown() }

        // The cancellation mail sheet.
        let gym = label("Kraftraum Studio, gym.")
        bring(gym)
        gym.tap()
        XCTAssertTrue(app.buttons["Write to cancel Kraftraum Studio"].waitForExistence(timeout: patience), "the gym case opens")
        bring(app.buttons["Write to cancel Kraftraum Studio"])
        app.buttons["Write to cancel Kraftraum Studio"].tap()
        XCTAssertTrue(app.buttons["Send it"].waitForExistence(timeout: patience), "the cancellation mail sheet opens")
        shot("iphone-cancel-\(tag)")
        let copyBtn = app.buttons["Copy"].firstMatch
        bring(copyBtn)
        shot("iphone-cancel-actions-\(tag)")
        let close = app.buttons["Close"].firstMatch
        if close.waitForExistence(timeout: 2) { close.tap() }
        XCTAssertFalse(app.buttons["Send it"].waitForExistence(timeout: 2), "the cancellation sheet closes")
        if app.navigationBars.buttons.element(boundBy: 0).waitForExistence(timeout: 2) { app.navigationBars.buttons.element(boundBy: 0).tap() }

        // The Add contract sheet.
        let add = app.buttons["Add Funkwelle Mobil contract"]
        bring(add)
        shot("iphone-subs-contract-\(tag)")
        bring(add)
        add.tap()
        XCTAssertTrue(app.staticTexts["Add a photo or file"].waitForExistence(timeout: patience), "the add paper sheet opens")
        shot("iphone-add-contract-\(tag)")

        // Your turn with the 14-day cancel row, and Keep it.
        launch(theme, size, ["CABOOSE_SEED_BILL": "subscriptions_turn", "CABOOSE_SERVER_URL": server.url])
        let row = label("Cancel Kraftraum Studio by")
        XCTAssertTrue(row.waitForExistence(timeout: patience), "the cancel row is in Your turn")
        shot("iphone-turn-\(tag)")
        let keep = app.buttons["Keep it"].firstMatch
        let write = app.buttons["Write to cancel"].firstMatch
        XCTAssertTrue(keep.waitForExistence(timeout: patience), "Keep it is on the cancel row")
        XCTAssertTrue(write.waitForExistence(timeout: patience), "Write to cancel is on the cancel row")
        if size == "large" {
            XCTAssertLessThanOrEqual(write.frame.maxY, keep.frame.minY, "Write to cancel stands above Keep it at largest text")
        } else {
            XCTAssertLessThan(keep.frame.midX, write.frame.midX, "Keep it sits left of Write to cancel")
        }
        // At the largest text the stacked pair ends below the screen.
        bring(keep)
        keep.tap()
        XCTAssertTrue(app.buttons["Undo"].waitForExistence(timeout: patience), "the Undo bar shows after Keep it")
        XCTAssertFalse(row.exists, "Keep it ends the row")
        shot("iphone-turn-kept-\(tag)")
    }

    func testLightNormal() throws { try run(theme: "light", size: "normal") }
    func testLightLargest() throws { try run(theme: "light", size: "large") }
    func testDarkNormal() throws { try run(theme: "dark", size: "normal") }
    func testDarkLargest() throws { try run(theme: "dark", size: "large") }
}
