import XCTest

/// Screenshots of a folder with two invented mails that a relay brought: the folder, its mails and one mail open.
final class MailShotsUITests: ScreenTest {
    private var shotsFolder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "mail-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    private func tour(theme: String, large: Bool) {
        let size = large ? "largest" : "normal"
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = "relay"
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
        seen("Townname Trip December 2026")
        shot("relay-\(theme)-\(size)-1-folder")
        let mail = app.staticTexts["Your booking 4400112233 is confirmed"].firstMatch
        for _ in 0..<12 where !mail.isHittable { app.swipeUp() }
        XCTAssertTrue(mail.isHittable)
        shot("relay-\(theme)-\(size)-2-mails")
        mail.tap()
        seen("Thank you for your booking")
        shot("relay-\(theme)-\(size)-3-mail")
        app.terminate()
    }

    func testRelayLightNormal() { tour(theme: "light", large: false) }
    func testRelayDarkNormal() { tour(theme: "dark", large: false) }
    func testRelayLightLargest() { tour(theme: "light", large: true) }
    func testRelayDarkLargest() { tour(theme: "dark", large: true) }
}
