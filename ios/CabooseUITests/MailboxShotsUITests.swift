import XCTest

/// The page of a mailbox that does not get in: refused, refused once, being tried, without its password, and marked by an older version.
/// Invented data, light and dark, normal and largest text.
final class MailboxShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        guard let home = ProcessInfo.processInfo.environment["SIMULATOR_HOST_HOME"] else { return }
        let folder = URL(filePath: "\(home)/mailbox-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: folder.appending(path: "iphone-\(name).png"))
    }
    private func page(_ state: String, _ server: MailStandIn, size: String) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_CONNECTIONS"] = "mail-\(state)"
        // The seed opens Settings on its Connections page.
        app.launchEnvironment["CABOOSE_SEED_SCREEN"] = "settings"
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = server.ports
        app.launchArguments = textSize(size)
        app.launch()
        tap("alex@")
    }
    private func run(_ size: String) throws {
        let server = try MailStandIn(password: "another-password", mails: [])
        page("refused", server, size: size)
        seen("Gmail refused the app password."); seen("Last tried just now")
        XCTAssert(button("Try again").exists && button("Replace password").exists)
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Calendar discovery'")).firstMatch.exists, "a seeded mailbox asks no real server")
        lightAndDark { shot("refused-\($0)-\(size)") }
        server.refuse("LOGIN", "")
        tap("Try again")
        seen("Checking the account")
        lightAndDark { shot("checking-\($0)-\(size)") }
        app.terminate()

        server.heal()
        page("once", server, size: size)
        seen("Gmail did not let Caboose in just now.")
        lightAndDark { shot("once-\($0)-\(size)") }
        app.terminate()

        server.refuse("LOGIN", nil)
        page("silent", server, size: size)
        seen("Gmail has not answered since")
        XCTAssert(button("Try again").exists && button("Replace password").exists)
        lightAndDark { shot("silent-\($0)-\(size)") }
        app.terminate()

        page("gone", server, size: size)
        seen("The password is missing. Enter it again.")
        lightAndDark { shot("gone-\($0)-\(size)") }
        app.terminate()
    }
    func testNormal() throws { try run("normal") }
    func testLargest() throws { try run("largest") }

    /// The mark of an older version goes away by itself at the start of the app.
    func testAWrongMarkIsGoneWithoutATap() throws {
        let server = try MailStandIn(password: "abcdefghijklmnop", mails: [])
        page("old", server, size: "normal")
        seen("Connected")
        XCTAssertFalse(button("Replace password").exists)
    }
}
