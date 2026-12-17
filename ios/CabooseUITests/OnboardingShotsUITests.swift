import XCTest

/// Pictures of each first-run step for review: light and dark, normal and largest text.
final class OnboardingShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name
        a.lifetime = .keepAlways
        add(a)
    }

    private func run(_ size: String, _ theme: String) {
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        if size == "largest" {
            app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        }
        app.launch()
        let p = "\(size)-\(theme)-"
        seen("Get started")
        shot(p + "1-welcome")
        getStarted()
        seen("Do you have an AI server?")
        shot(p + "2-question")
        tap("Other ways")
        seen("Type an address")
        shot(p + "3-other-ways")
        other("Type an address", until: app.textFields["Server address"])
        shot(p + "4-connect")
        write(server.url, into: app.textFields["Server address"])
        app.keyboards.buttons["return"].tap()
        shot(p + "5-connect-filled")
        sleep(1)
        app.buttons["Connect"].firstMatch.tap()
        seen("What are we working on?")
        shot(p + "6-chat")
        tapFirst(button("What works"), until: app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Caboose uses")).firstMatch)
        shot(p + "7-what-works")
    }

    func testLightNormal() { run("normal", "light") }
    func testDarkNormal() { run("normal", "dark") }
    func testLightLargest() { run("largest", "light") }
    func testDarkLargest() { run("largest", "dark") }
}
