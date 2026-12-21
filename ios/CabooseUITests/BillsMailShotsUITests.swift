import UIKit
import XCTest

/// Screenshots for Your bills slice 7 (Mail and statements), light and dark, normal and largest text.
/// Captures all 9 states and checks that no `@` email address appears as a source on list, case, or statement screens.
final class BillsMailShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "bills-mail-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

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

    private func launch(_ size: String, _ mode: String) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size == "large" ? "largest" : size)
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchEnvironment["CABOOSE_SEED_BILL"] = mode
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        for k in ["CABOOSE_SEED_HEALTH", "CABOOSE_CAMERA"] { app.launchEnvironment[k] = nil }
        app.launch()
    }

    private func assertNoEmailSource() {
        let hit = app.descendants(matching: .staticText).matching(NSPredicate(format: "label CONTAINS '@'")).firstMatch
        XCTAssertFalse(hit.exists, "Unexpected email address on screen: \(hit.exists ? hit.label : "")")
    }

    private func label(_ start: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch
    }

    private func bring(_ e: XCUIElement) {
        for _ in 0..<12 where !(e.exists && e.isHittable && e.frame.maxY < app.frame.height - 100) { app.swipeUp() }
        XCTAssert(e.exists && e.isHittable, "\(e) is not on the screen")
    }

    private func run(size: String) {
        let tag = size == "large" ? "largest" : size

        // mail-list (+ scrolled MAILS section)
        launch(size, "mail")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Mail checked today'")).firstMatch.waitForExistence(timeout: patience))
        assertNoEmailSource()
        lightAndDark { shot("ios-mail-list-\($0)-\(tag)") }
        let mailsHead = label("Mails")
        let paymentRem = label("Payment reminder 2026-118804")
        for _ in 0..<14 where !(paymentRem.exists && paymentRem.isHittable && paymentRem.frame.maxY < app.frame.height - 60) { app.swipeUp() }
        XCTAssertTrue(mailsHead.exists || paymentRem.exists, "Mails section is visible")
        assertNoEmailSource()
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Zahlungserinnerung Invoice")).firstMatch.exists, "squashed mail body should not show")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Thank you for your payment")).firstMatch.exists, "squashed receipt body should not show")
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Reminder, 189.90")).firstMatch.exists, "model-read mail line should show")
        lightAndDark { shot("ios-mail-list-mails-\($0)-\(tag)") }

        // mail-slow
        launch(size, "mail-slow")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Gmail is slow'")).firstMatch.waitForExistence(timeout: patience))
        assertNoEmailSource()
        lightAndDark { shot("ios-mail-slow-\($0)-\(tag)") }

        // where-to-look (both on, then Posteo turned off)
        launch(size, "mail-where")
        XCTAssertTrue(app.staticTexts["Where to look"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-where-to-look-\($0)-\(tag)") }
        let posteo = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Posteo,'")).firstMatch
        if !posteo.isHittable { bring(posteo) }
        posteo.tap()
        XCTAssertTrue(app.staticTexts["Off"].waitForExistence(timeout: patience) || app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'switch, off'")).firstMatch.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-where-to-look-\($0)-\(tag)-off") }

        // statement (2 matches, reading, empty, error)
        launch(size, "statement")
        XCTAssertTrue(app.staticTexts["From your statement"].waitForExistence(timeout: patience))
        assertNoEmailSource()
        lightAndDark { shot("ios-statement-\($0)-\(tag)") }
        if size == "large" {
            let cancelBtn = app.buttons["Cancel"]
            bring(cancelBtn)
            lightAndDark { shot("ios-statement-buttons-\($0)-\(tag)") }
        }

        launch(size, "statement-reading")
        XCTAssertTrue(app.staticTexts["Reading your statement"].waitForExistence(timeout: patience))
        assertNoEmailSource()
        lightAndDark { shot("ios-statement-reading-\($0)-\(tag)") }

        launch(size, "statement-empty")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'No open bills matched'")).firstMatch.waitForExistence(timeout: patience))
        assertNoEmailSource()
        lightAndDark { shot("ios-statement-empty-\($0)-\(tag)") }

        launch(size, "statement-error")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Your server did not answer'")).firstMatch.waitForExistence(timeout: patience))
        assertNoEmailSource()
        lightAndDark { shot("ios-statement-error-\($0)-\(tag)") }

        // case-paid-mail
        launch(size, "mail")
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience))
        let strom = label("Stromwerk Beispiel")
        bring(strom); strom.tap()
        XCTAssertTrue(app.staticTexts["Payment confirmation"].waitForExistence(timeout: patience) || label("Amount paid").exists)
        assertNoEmailSource()
        lightAndDark { shot("ios-case-paid-mail-\($0)-\(tag)") }

        // case-paid-statement
        launch(size, "mail")
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience))
        let funk = label("Funkwelle Mobil")
        bring(funk); funk.tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'in your statement'")).firstMatch.waitForExistence(timeout: patience))
        assertNoEmailSource()
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Not in the papers yet'")).firstMatch.exists, "How to end it should say Not in the papers yet")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'End date not known'")).firstMatch.exists, "End date not known should not appear on subscription card")
        lightAndDark { shot("ios-case-paid-statement-\($0)-\(tag)") }

        // case-again + paid-write + confirm
        launch(size, "mail")
        XCTAssertTrue(app.staticTexts["To pay next"].waitForExistence(timeout: patience))
        let muster = label("Praxis Dr. Muster")
        bring(muster); muster.tap()
        let writeBtn = app.buttons["I paid, write to them"]
        XCTAssertTrue(writeBtn.waitForExistence(timeout: patience))
        bring(writeBtn)
        assertNoEmailSource()
        lightAndDark { shot("ios-case-again-\($0)-\(tag)") }
        writeBtn.tap()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Write to Praxis Dr. Muster'")).firstMatch.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-paid-write-\($0)-\(tag)") }
        let sendMailBtn = app.buttons["Send mail"]
        bring(sendMailBtn)
        sendMailBtn.tap()
        XCTAssertTrue(app.staticTexts["Send this mail?"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-paid-write-confirm-\($0)-\(tag)") }

        // start-mail (+ scrolled stacked buttons at largest)
        launch(size, "start-mail")
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label CONTAINS 'Start without mail' OR label CONTAINS 'Look in'")).firstMatch.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-start-mail-\($0)-\(tag)") }
        if size == "large" {
            let backBtn = app.buttons["Back"]
            bring(backBtn)
            lightAndDark { shot("ios-start-mail-buttons-\($0)-\(tag)") }
        }
    }

    func testNormal() { run(size: "normal") }
    func testLargest() { run(size: "large") }
}
