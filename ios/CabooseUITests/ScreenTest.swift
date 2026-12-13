import XCTest

/// The app as after an install, and a stand-in for the server.
@MainActor class ScreenTest: XCTestCase {
    private(set) var app: XCUIApplication!
    private(set) var server: StandIn!

    override func setUp() async throws {
        continueAfterFailure = false
        server = try StandIn()
        app = XCUIApplication()
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
    }

    /// Starts the app on a new chat, past setup.
    func open() {
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launch()
        seen("What are we working on?")
    }
    func seen(_ text: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let found = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
        XCTAssert(found.waitForExistence(timeout: 10), "\(text) is not on the screen", file: file, line: line)
    }
    func say(_ text: String) {
        let box = app.textViews["Message"].exists ? app.textViews["Message"] : app.textFields["Message"]
        XCTAssert(box.waitForExistence(timeout: 10))
        box.tap(); box.typeText(text)
        app.buttons["Send"].tap()
    }
    /// A button by the start of its label, for rows that also read their value.
    func tap(_ start: String, _ file: StaticString = #filePath, _ line: UInt = #line) {
        let b = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch
        // A row further down is made only when the list gets there.
        for _ in 0..<5 { if b.waitForExistence(timeout: 2), b.isHittable { break }; app.swipeUp() }
        XCTAssert(b.waitForExistence(timeout: 10), "\(start) is not on the screen", file: file, line: line)
        b.tap()
    }
    /// Something behind the plus.
    func turnOn(_ name: String) { app.buttons["Add to your message"].tap(); tap(name) }
    /// The system asks before it shows the page. The stand-in says yes on that page at once.
    func allowTheBrowser() {
        let go = XCUIApplication(bundleIdentifier: "com.apple.springboard").buttons["Continue"].firstMatch
        XCTAssert(go.waitForExistence(timeout: 15))
        go.tap()
    }
    func openSettings() {
        app.navigationBars.buttons.firstMatch.tap()
        tap("Settings")
    }
}
