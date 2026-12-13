import XCTest

/// A page shared from Safari waits in the message box and is not sent.
final class ShareUITests: ScreenTest {
    func testASharedPageIsADraft() {
        server.on("/page") { _ in .init(code: 200, type: "text/html", pieces: [Data("<!doctype html><title>How it turns</title><p>A turntable.</p>".utf8)]) }
        open()
        let safari = XCUIApplication(bundleIdentifier: "com.apple.mobilesafari")
        safari.launch()
        safari.open(URL(string: server.url + "/page")!)
        let share = safari.buttons["ShareButton"].firstMatch
        if !share.waitForExistence(timeout: 5) { safari.buttons["MoreMenuButton"].firstMatch.tap() }
        (share.exists ? share : safari.buttons["Share"].firstMatch).tap()
        let caboose = safari.cells.matching(NSPredicate(format: "label CONTAINS 'Caboose'")).firstMatch
        XCTAssert(caboose.waitForExistence(timeout: 10))
        caboose.tap()
        let add = safari.buttons["Add"].firstMatch
        XCTAssert(add.waitForExistence(timeout: 10))
        add.tap()
        XCTAssert(add.waitForNonExistence(timeout: 5))
        app.activate()
        let draft = app.descendants(matching: .any).matching(NSPredicate(format: "value CONTAINS 'How it turns' AND value CONTAINS '/page'")).firstMatch
        XCTAssert(draft.waitForExistence(timeout: 10))
        XCTAssert(app.buttons["Send"].exists && server.chats.isEmpty)
    }
}
