import XCTest

/// A picture that a service tool sent, kept in the chat under the step of the tool, light and dark, normal and largest text.
final class ServicePictureShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
    }

    private func capture(_ size: String) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_CONTACTS": "picture", "CABOOSE_SERVER_URL": server.url]
        app.launchArguments = textSize(size)
        app.launch()
        seen("The garden camera sent this picture")
        let picture = app.images.firstMatch
        XCTAssert(picture.waitForExistence(timeout: patience), "the picture is shown in the chat")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'not answering'")).firstMatch.exists)
        lightAndDark { shot("ios-service-picture-\($0)-\(size)") }
        app.terminate()
    }

    func testNormal() { capture("normal") }
    func testLargest() { capture("largest") }
}
