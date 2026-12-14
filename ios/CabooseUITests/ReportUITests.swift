import XCTest

final class ReportUITests: ScreenTest {
    func testAnAnswerIsReported() {
        server.add(.words("The turntable is 23 m long."))
        open()
        say("How long is the turntable?")
        seen("23 m long")
        app.buttons["More"].tap()
        app.buttons["Who wrote this"].tap()
        seen("Written by stand-in-9b.")
        app.buttons["Close"].tap()
        app.buttons["More"].tap()
        app.buttons["Report this answer"].tap()
        seen("Nothing is sent by itself.")
        // The tests are built with the version of the app.
        let version = Bundle(for: Self.self).object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "no version"
        seen("App: Caboose \(version) (iPhone)")
        XCTAssert(app.buttons["Write a mail"].exists && app.buttons["Share"].exists)
        app.buttons["Close"].tap()
        seen("23 m long")
    }
}
