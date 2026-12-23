import XCTest

/// Issue 140: Try again on the chat line, from the tap to the screen, against a stand-in server.
final class RetryLineUITests: ScreenTest {
    private func setup() -> RetryProbe {
        XCUIDevice.shared.appearance = .light
        return configureRetryServer()
    }
    private func away(_ probe: RetryProbe, _ text: String = "Hello") {
        open()
        probe.up = false
        say(text)
        seen("Your server is not answering.")
    }
    private func shown(_ text: String) -> Bool {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch.exists
    }

    func testOneTapShowsTryingThenStillAwayAndJoins() {
        let probe = setup()
        away(probe)
        seen("Try again")
        let standIn = server!
        let before = probe.checks
        server.hold("/v1/models")
        let button = app.buttons["Try again"]
        XCTAssert(button.waitForExistence(timeout: patience))
        button.doubleTap()
        seen("Trying...")
        waitTrue("the check reached the stand-in") { standIn.waiting("/v1/models") == 1 }
        XCTAssertEqual(server.waiting("/v1/models"), 1, "two quick taps make one check")
        XCTAssertTrue(shown("Your server is not answering."))
        XCTAssertFalse(app.buttons["Try again"].exists)
        XCTAssertEqual(probe.checks, before)
        probe.up = false
        server.release("/v1/models")
        seen("Still not answering. Tried just now.")
        seen("Try again")
        XCTAssertFalse(shown("Trying..."))
    }

    func testServerComingBackDuringCheckSendsWaitingMessageAtOnce() {
        let probe = setup()
        away(probe)
        seen("Waiting")
        server.hold("/v1/models")
        probe.up = true
        app.buttons["Try again"].tap()
        seen("Trying...")
        let standIn = server!
        waitTrue("the check reached the stand-in") { standIn.waiting("/v1/models") == 1 }
        server.release("/v1/models")
        seen("Back at once.")
        XCTAssert(app.staticTexts["Your server is not answering."].waitForNonExistence(timeout: patience))
        XCTAssertFalse(app.buttons["Try again"].exists)
    }

    func testAutomaticCheckLeavesTheLineAndButtonAlone() {
        let probe = setup()
        away(probe)
        let before = probe.checks
        server.hold("/v1/models")
        say("Another")
        let standIn = server!
        waitTrue("the automatic check reached the stand-in") { standIn.waiting("/v1/models") == 1 }
        seen("Try again")
        XCTAssertTrue(shown("Your server is not answering."))
        XCTAssertFalse(shown("Trying...") || shown("Still not answering. Tried just now."))
        probe.up = false
        server.release("/v1/models")
        waitTrue("the automatic check finished") { probe.checks > before && standIn.waiting("/v1/models") == 0 }
        seen("Try again")
        XCTAssertTrue(shown("Your server is not answering."))
        XCTAssertFalse(shown("Trying...") || shown("Still not answering. Tried just now."))
    }

    func testLargestTextKeepsTheLineAndTryAgainInView() {
        app.launchArguments = textSize("largest")
        let probe = setup()
        away(probe)
        let button = app.buttons["Try again"]
        XCTAssert(button.waitForExistence(timeout: patience) && button.isHittable)
        server.hold("/v1/models")
        button.tap()
        seen("Trying...")
        let standIn = server!
        waitTrue("the check reached the stand-in") { standIn.waiting("/v1/models") == 1 }
        XCTAssertTrue(shown("Your server is not answering."))
        probe.up = false
        server.release("/v1/models")
        seen("Still not answering. Tried just now.")
        XCTAssert(button.waitForExistence(timeout: patience) && button.isHittable)
    }
}
