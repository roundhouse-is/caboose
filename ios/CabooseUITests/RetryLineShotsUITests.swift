import XCTest

/// The chat line in away, trying and still away, light and dark, normal and largest text.
final class RetryLineShotsUITests: ScreenTest {
    private var folder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let f = docs.appending(path: "retry-word-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: f, withIntermediateDirectories: true)
        return f
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func look(_ look: String, _ name: String) {
        ground(isDark: look == "dark")
        shot(name)
    }

    private func capture(_ size: String) {
        let probe = configureRetryServer()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light", "CABOOSE_SERVER_URL": server.url, "CABOOSE_LOCK": "none"]
        app.launch()
        seen("What are we working on?")
        probe.up = false
        say("Hello")
        seen("Your server is not answering.")
        lightAndDark { look($0, "iphone-retry-away-\($0)-\(size)") }

        server.hold("/v1/models")
        app.buttons["Try again"].tap()
        seen("Trying...")
        let standIn = server!
        waitTrue("the check reached the stand-in") { standIn.waiting("/v1/models") == 1 }
        lightAndDark { look($0, "iphone-retry-trying-\($0)-\(size)") }

        probe.up = false
        server.release("/v1/models")
        seen("Still not answering. Tried just now.")
        seen("Try again")
        lightAndDark { look($0, "iphone-retry-still-\($0)-\(size)") }
    }

    func testNormal() { capture("normal") }
    func testLargest() { capture("largest") }
}
