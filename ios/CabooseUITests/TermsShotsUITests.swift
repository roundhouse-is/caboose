import XCTest

/// Shots of the flight terms summary, All terms, the source sheet and the games-console chat answer, light and dark, normal and largest.
final class TermsShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "terms-ios-\(name)"; a.lifetime = .keepAlways; add(a)
    }
    private func label(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }
    private func starts(_ text: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", text)).firstMatch }

    /// Drags beside the rows: a drag that starts on one can open it on a slow machine.
    private func bring(_ el: XCUIElement, up: Bool = true) { scrollTo(el, up: up, x: 0.995) }

    private func folder(large: Bool) {
        func tag(_ look: String) -> String { "\(look)-\(large ? "largest" : "normal")" }
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "terms"
        // Two days before the invented flight. Once it is over, its card shows no lines.
        app.launchEnvironment["CABOOSE_SEED_TODAY"] = "2026-12-19"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(large ? "largest" : "normal")
        app.launch()
        let title = label("What your ticket allows")
        XCTAssert(title.waitForExistence(timeout: patience), "The terms card did not show")
        if large { bring(title) }
        lightAndDark { shot("flight-summary-\(tag($0))") }
        let all = starts("All terms (")
        if large {
            bring(all)
            lightAndDark { shot("flight-summary-\(tag($0))-end") }
        }
        tapFirst(all, until: label("Key terms"))
        lightAndDark { shot("all-terms-\(tag($0))") }
        if large {
            // Swiped and not dragged: a drag that rests on the card on top first opens it.
            let sources = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH[c] %@", "Sources checked")).firstMatch
            for _ in 0..<16 where !(sources.exists && sources.isHittable && sources.frame.maxY < app.frame.height - 60) { app.swipeUp(velocity: .slow) }
            XCTAssertTrue(sources.exists && sources.isHittable, "Sources checked did not come")
            lightAndDark { shot("all-terms-\(tag($0))-end") }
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
        if large { bring(bag, up: false) }
        tapFirst(bag, until: label("In the paper"))
        lightAndDark { shot("source-sheet-\(tag($0))") }
        if large {
            let close = app.buttons["Close"].firstMatch
            bring(close, up: true)
            lightAndDark { shot("source-sheet-\(tag($0))-end") }
        } else {
            // Compare closes All terms, which would else keep it behind until the person closes that.
            tapFirst(app.buttons["Close"].firstMatch, until: all); tapFirst(all, until: label("Key terms"))
            tapFirst(starts("Compare: "), until: app.buttons["Keep both"])
            XCTAssertFalse(label("Key terms").exists, "All terms is closed")
            lightAndDark { shot("compare-\(tag($0))") }
        }
    }

    private func chat(large: Bool) {
        func tag(_ look: String) -> String { "\(look)-\(large ? "largest" : "normal")" }
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_SEED_NAV"] = "termschat"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = "light"
        app.launchArguments += textSize(large ? "largest" : "normal")
        app.launch()
        XCTAssert(label("I did not find any rule").waitForExistence(timeout: patience), "The chat answer did not show")
        lightAndDark { shot("chat-answer-\(tag($0))") }
        if large {
            for _ in 0..<6 { app.swipeDown() }
            lightAndDark { shot("chat-answer-\(tag($0))-top") }
            for _ in 0..<3 { app.swipeUp() }
            lightAndDark { shot("chat-answer-\(tag($0))-quote") }
        }
    }

    func testNormal() { folder(large: false) }
    func testLargest() { folder(large: true) }
    func testChatNormal() { chat(large: false) }
    func testChatLargest() { chat(large: true) }
}
