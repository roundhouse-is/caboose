import XCTest

/// The names under several pictures for one change: a tap makes one the picture that is changed, and the cross takes it away.
final class SeveralPicturesUITests: ScreenTest {
    private func start(_ size: String, _ mode: String = "roles") {
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", size]
        app.launchEnvironment["CABOOSE_SEED_CHANGE"] = mode
        app.launch()
    }
    private func names(_ made: String, _ photo: String) {
        let a = app.buttons["Image of this chat: Two people on a park bench"], b = app.buttons["Your photo"]
        XCTAssert(a.waitForExistence(timeout: patience) && b.exists)
        XCTAssertEqual([a.value as? String, b.value as? String], [made, photo])
        XCTAssertEqual([a.isSelected, b.isSelected], [made == "Is changed", photo == "Is changed"])
    }
    private func swap() {
        names("Is changed", "Is used")
        app.buttons["Your photo"].tap(); names("Is used", "Is changed")
        app.buttons["Image of this chat: Two people on a park bench"].tap(); names("Is changed", "Is used")
        for name in ["Remove photo", "Do not use this image"] { let f = app.buttons[name].frame; XCTAssert(f.width >= 43.9 && f.height >= 43.9, "\(name) is \(f)") }
        app.buttons["Remove photo"].tap()
        XCTAssert(app.buttons["Do not change this image"].waitForExistence(timeout: patience), "with one picture all is as before")
        XCTAssertFalse(app.buttons["Your photo"].exists)
    }
    func testOneTapTurnsThemRound() { start("UICTContentSizeCategoryL"); swap() }
    func testAtTheLargestText() { start("UICTContentSizeCategoryAccessibilityXXXL"); swap() }
    func testAModelWithOnePictureSaysSo() {
        start("UICTContentSizeCategoryL", "one")
        names("Is changed", "Not used"); seen("This model works with one picture. Tap the one to change.")
        app.buttons["Do not use this image"].tap()
        seen("Your photo is changed as you ask.")
    }
}
