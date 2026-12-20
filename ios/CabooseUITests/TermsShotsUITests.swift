import XCTest

/// Shots of the flight terms summary, All terms, the source sheet and the games-console chat answer, light and dark, normal and largest.
final class TermsShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "terms-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func label(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }
    private func starts(_ text: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", text)).firstMatch }

    private func folder(theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "terms"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        let title = label("What your ticket allows")
        XCTAssert(title.waitForExistence(timeout: patience), "The terms card did not show")
        if large { scrollTo(title) }
        shot("flight-summary-\(tag)")
        let all = starts("All terms (")
        if large {
            scrollTo(all)
            shot("flight-summary-\(tag)-end")
        }
        tapFirst(all, until: label("Key terms"))
        shot("all-terms-\(tag)")
        if large {
            let asks = app.buttons.matching(NSPredicate(format: "label == %@", "Ask about this"))
            var reached = false
            for _ in 0..<16 {
                if asks.allElementsBoundByIndex.contains(where: { $0.exists && $0.isHittable && $0.frame.maxY < app.frame.height - 50 }) { reached = true; break }
                app.swipeUp()
            }
            if reached { shot("all-terms-\(tag)-end") }
            let back = app.navigationBars.buttons["Close"].firstMatch
            XCTAssert(back.waitForExistence(timeout: patience), "No way back from All terms")
            back.tap()
        } else {
            let back = app.navigationBars.buttons["Close"].firstMatch
            XCTAssert(back.waitForExistence(timeout: patience), "No way back from All terms")
            back.tap()
        }
        let bag = starts("Checked bag")
        XCTAssert(bag.waitForExistence(timeout: patience), "No Checked bag row")
        if large { scrollTo(bag, up: false) }
        tapFirst(bag, until: label("In the paper"))
        shot("source-sheet-\(tag)")
        if large {
            let close = app.buttons["Close"].firstMatch
            scrollTo(close, up: true)
            shot("source-sheet-\(tag)-end")
        }
    }

    private func chat(theme: String, large: Bool) {
        let tag = "\(theme)-\(large ? "largest" : "normal")"
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "termschat"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        XCTAssert(label("I did not find any rule").waitForExistence(timeout: patience), "The chat answer did not show")
        shot("chat-answer-\(tag)")
        if large {
            for _ in 0..<6 { app.swipeDown() }
            shot("chat-answer-\(tag)-top")
            for _ in 0..<3 { app.swipeUp() }
            shot("chat-answer-\(tag)-quote")
        }
    }

    func testLightNormal() { folder(theme: "light", large: false) }
    func testDarkNormal() { folder(theme: "dark", large: false) }
    func testLightLargest() { folder(theme: "light", large: true) }
    func testDarkLargest() { folder(theme: "dark", large: true) }
    func testChatLightNormal() { chat(theme: "light", large: false) }
    func testChatDarkNormal() { chat(theme: "dark", large: false) }
    func testChatLightLargest() { chat(theme: "light", large: true) }
    func testChatDarkLargest() { chat(theme: "dark", large: true) }
}
