import UIKit
import XCTest

/// What the picture walks of Your bills share: a seed is opened, a row is tapped, and each screen is kept light and dark. All companies, sums
/// and mails are invented.
@MainActor class BillsWalk: ScreenTest {
    var tag = ""
    /// The folder of the pictures in Documents of the test runner.
    var album: String { "bills-page-shots" }
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: album).path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }
    /// `page` false: the middle of the screen is a page of a provider, which has its own colours.
    func shot(_ name: String, page: Bool = true) {
        lightAndDark { look in
            // On a busy Mac two pictures in a row can be the same before the page is drawn in its new look: its edge tells.
            let late = Date.now + patience
            var image = XCUIScreen.main.screenshot()
            while page, isDark(image) != (look == "dark"), Date.now < late { image = XCUIScreen.main.screenshot() }
            if page { XCTAssertEqual(isDark(image), look == "dark", "\(name) is not drawn \(look)") }
            let a = XCTAttachment(screenshot: image)
            a.name = "iphone-\(name)-\(tag)-\(look)"; a.lifetime = .keepAlways; add(a)
            try? image.pngRepresentation.write(to: folder.appending(path: "iphone-\(name)-\(tag)-\(look).png"))
        }
        switchLook("light")
    }
    /// The colour of the page at its left edge, half way down.
    private func isDark(_ shot: XCUIScreenshot) -> Bool {
        guard let whole = shot.image.cgImage, let dot = whole.cropping(to: CGRect(x: 6, y: whole.height / 2, width: 1, height: 1)) else { return false }
        var rgba = [UInt8](repeating: 0, count: 4)
        let space = CGColorSpaceCreateDeviceRGB()
        CGContext(data: &rgba, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)?.draw(dot, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return rgba[0] < 128
    }
    /// Starts the app on the seed `mode` and waits for `text`. The stand-in server answers only when the walk needs it.
    func open(_ mode: String, _ text: String, served: Bool = false, _ more: [String: String] = [:]) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(tag == "large" ? "largest" : "normal")
        app.launchEnvironment["CABOOSE_FRESH"] = "1"; app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"; app.launchEnvironment["CABOOSE_SEED_BILL"] = mode; app.launchEnvironment["CABOOSE_SERVER_URL"] = served ? server.url : nil
        // Each launch has only its own seed.
        for k in ["CABOOSE_SEED_HEALTH", "CABOOSE_CAMERA", "CABOOSE_LOCK", "CABOOSE_LOCK_PROMPT", "CABOOSE_SEED_PEOPLE"] { app.launchEnvironment[k] = more[k] }
        app.launch()
        // In the largest text the first card fills the screen, and what stands below it is drawn only when the list gets there.
        var down = 0
        if !any(text).waitForExistence(timeout: tag == "large" ? 3 : patience), tag == "large" { while down < 8, !any(text).exists { app.swipeUp(velocity: .slow); down += 1 } }
        XCTAssert(any(text).waitForExistence(timeout: patience), "\(text) is not there")
        for _ in 0..<down { app.swipeDown() }
        let allow = question("Allow")
        if allow.waitForExistence(timeout: 1) { allow.tap() }
    }
    func any(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", text)).firstMatch }
    func with(_ text: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label CONTAINS[c] %@", text)).firstMatch }
    func bring(_ e: XCUIElement) {
        // A row above the screen is not drawn, so a list that was scrolled past it is searched upwards too.
        for step in 0..<30 where !(e.exists && e.isHittable && e.frame.minY > 110 && e.frame.maxY < app.frame.height - 110) { if e.exists ? e.frame.minY < 110 : step >= 15 { app.swipeDown(velocity: .slow) } else { app.swipeUp(velocity: .slow) } }
        XCTAssert(e.exists && e.isHittable, "\(e) is not on the screen")
    }
    func tap(_ text: String, then next: String) {
        let b = with(text)
        XCTAssert(b.waitForExistence(timeout: patience) || { bring(b); return b.exists }(), "\(text) is not there")
        bring(b); b.tap()
        XCTAssert(any(next).waitForExistence(timeout: patience), "\(next) did not come after \(text)")
    }
    /// What the server sees is read before a mailbox can be turned on.
    func wordsAbove(_ mailbox: String) {
        let words = any("Your server sees who wrote to you"), row = any(mailbox)
        XCTAssert(words.exists && (!row.exists || words.frame.maxY <= row.frame.minY + 1), "the words stand under the mailboxes")
    }
    func back() { app.navigationBars.buttons.element(boundBy: 0).tap() }
    /// Opens a bill from the first page. The ones after the third are behind "2 more".
    func bill(_ name: String, then next: String = "Papers") {
        let row = with(name), more = app.buttons.matching(NSPredicate(format: "label MATCHES '[0-9]+ more.*'")).firstMatch
        // The page is where the last look left it, and a row above that is not drawn.
        for _ in 0..<4 where !row.exists { app.swipeDown() }
        for _ in 0..<12 where !row.exists { if more.exists, more.isHittable, more.frame.maxY < app.frame.height - 110 { more.tap() } else { app.swipeUp(velocity: .slow) } }
        tap(name, then: next)
    }
    /// The page from its top and from its end, for pages of more than one screen.
    func whole(_ name: String) { shot(name); app.swipeUp(); shot("\(name)-2") }
}
