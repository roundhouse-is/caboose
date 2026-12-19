import XCTest

/// Pictures of Your shopping in each reading state and of the mailbox choice, light and dark, normal and largest text.
final class MailReadingShotsUITests: ScreenTest {
    private let states: [(seed: String, shown: String)] = [
        ("read_all_well", "Mail checked today at 18:42"),
        ("read_reading", "Reading your mail: 34 of about 120"),
        ("read_nothing_found", "No order mails in the last 60 days"),
        ("read_some_failing", "Gmail is slow to answer"),
        ("read_all_failing_same", "Your mailboxes are slow to answer"),
        ("read_all_failing_different", "Gmail and 1 more mailbox need you to sign in again"),
        ("read_recovered", "All read. 12 orders found."),
        ("read_none_on", "No mailbox is turned on"),
        ("mailbox_choice", "Find your orders in your mail?"),
    ]

    private var shotsFolder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "mail-reading-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func capture(theme: String, large: Bool) {
        let size = large ? "largest" : "normal"
        for state in states {
            app.launchEnvironment["CABOOSE_FRESH"] = "1"
            app.launchEnvironment["CABOOSE_SEED_SHOP"] = state.seed
            app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
            app.launch()
            seen(state.shown)
            let data = XCUIScreen.main.screenshot().pngRepresentation
            try? data.write(to: shotsFolder.appending(path: "\(state.seed)-\(theme)-\(size).png"))
            app.terminate()
        }
    }

    func testLightNormal() { capture(theme: "light", large: false) }
    func testDarkNormal() { capture(theme: "dark", large: false) }
    func testLightLargest() { capture(theme: "light", large: true) }
    func testDarkLargest() { capture(theme: "dark", large: true) }
}
