import XCTest

/// What a person is asked about mail: the certificate of a server at home, and a mail to many people. Invented data, light and dark, normal and largest text.
final class MailAskShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        guard let home = ProcessInfo.processInfo.environment["SIMULATOR_HOST_HOME"] else { return }
        let folder = URL(filePath: "\(home)/loosen-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: folder.appending(path: "iphone-\(name).png"))
    }
    private func start(_ seed: String, _ size: String, screen: String?) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url
        app.launchEnvironment["CABOOSE_SEED_CONNECTIONS"] = seed
        app.launchEnvironment["CABOOSE_SEED_SCREEN"] = screen
        app.launchArguments = textSize(size)
        app.launch()
    }
    private func certificate(_ size: String) {
        for (seed, title) in [("mail-cert", "This server has a certificate of its own"), ("mail-cert-new", "The server's certificate has changed")] {
            start(seed, size, screen: "settings")
            tap("alex@")
            seen(title)
            lightAndDark { shot("\(seed)-\($0)-\(size)") }
            for _ in 0..<12 where !app.buttons["Trust this certificate"].isHittable { app.swipeUp(velocity: .slow) }
            XCTAssert(app.buttons["Trust this certificate"].isHittable)
            if size == "largest" { lightAndDark { shot("\(seed)-end-\($0)-\(size)") } }
            app.terminate()
        }
    }
    func testCertificateNormal() { certificate("normal") }
    func testCertificateLargest() { certificate("largest") }

    private func many(_ size: String) throws {
        let mail = try MailStandIn(password: "abcdefghijklmnop", mails: [])
        app.launchEnvironment["CABOOSE_MAIL_PORTS"] = mail.ports
        let to = (1...12).map { "player\($0)@club.example" }.joined(separator: ", ")
        server.add(.call("email_send", #"{"to":"\#(to)","subject":"Practice on Friday","body":"We start at six. Bring water."}"#), .words("Sent to all."))
        start("mail-send", size, screen: nil)
        say("Tell the team")
        seen("To 12 addresses")
        lightAndDark { shot("send-many-\($0)-\(size)") }
        let all = app.buttons.matching(NSPredicate(format: "label IN %@", ["Show all addresses", "Show more"])).firstMatch
        for _ in 0..<4 where !all.isHittable { app.swipeUp() }
        all.tap()
        seen("player12@club.example")
        lightAndDark { shot("send-many-open-\($0)-\(size)") }
        XCTAssert(mail.sent.isEmpty, "nothing goes out before the answer")
    }
    func testManyNormal() throws { try many("normal") }
    func testManyLargest() throws { try many("largest") }
}
