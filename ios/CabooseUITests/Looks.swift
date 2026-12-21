import XCTest

/// What the shot tests share: a shot test launches once per text size and takes light and dark inside that launch.
extension ScreenTest {
    /// The launch arguments for the text size of a shot, `normal` or `largest`.
    func textSize(_ size: String) -> [String] {
        ["-UIPreferredContentSizeCategoryName", size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
    }

    /// Runs `take` with `light` and then with `dark`, switching the app's look in place (see `DebugLook` in the app). The app is launched light:
    /// `CABOOSE_SEED_THEME=light` where a seed reads it, and the simulator stays light.
    func lightAndDark(_ file: StaticString = #filePath, _ line: UInt = #line, _ take: (String) throws -> Void) rethrows {
        for look in ["light", "dark"] {
            switchLook(look, file, line)
            try take(look)
        }
    }

    /// Sets the app's look and waits until the screen shows it. Asking for the look the app has already is cheap.
    func switchLook(_ look: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let prefix = "is.roundhouse.caboose.debug.look."
        let done = XCTDarwinNotificationExpectation(notificationName: prefix + "done")
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName((prefix + look) as CFString), nil, nil, true)
        XCTAssertEqual(XCTWaiter.wait(for: [done], timeout: 10), .completed, "the app did not switch to \(look)", file: file, line: line)
        screenAtRest()
    }

    /// Waits until two screenshots in a row are the same, so a picture is not taken halfway through a redraw. Each screenshot takes a
    /// round trip to the simulator, so the loop needs no pause of its own. A screen with a spinner never rests: the app said that it took
    /// the look before this, so after 2 s the picture is taken anyway.
    func screenAtRest() {
        let deadline = Date.now + 2
        var last = XCUIScreen.main.screenshot().pngRepresentation
        while Date.now < deadline {
            let now = XCUIScreen.main.screenshot().pngRepresentation
            if now == last { return }
            last = now
        }
    }
}
