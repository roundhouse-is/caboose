import XCTest

/// What Credits says about the line to a computer, and the page with its packages. Light and dark, normal and largest text.
final class LineLicencesShotsUITests: ScreenTest {
    func testLicencesForShots() {
        for size in ["normal", "largest"] {
            app.terminate()
            app.launchArguments = textSize(size)
            app.launchEnvironment = ["CABOOSE_FRESH": "1", "CABOOSE_SEED_THEME": "light", "CABOOSE_COMPUTER_DOOR": "line", "CABOOSE_SERVER_URL": server.url]
            app.launch()
            seen("What are we working on?")
            openSettings()
            // The row of Settings, not "More for" of the chat behind the sheet.
            let more = app.buttons.matching(NSPredicate(format: "label == 'More' OR label BEGINSWITH 'More,'")).firstMatch
            seen("About me")
            // The list makes a row only when it is scrolled to.
            for _ in 0..<12 where !(more.exists && more.isHittable) { app.swipeUp() }
            more.tap(); tap("About"); tap("Credits")
            let row = button("Packages and licences")
            for _ in 0..<12 where !(row.exists && row.isHittable) { app.swipeUp() }
            lightAndDark { shot("ios-licences-credits-\($0)-\(size)") }
            row.tap()
            XCTAssert(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'made of these packages'")).firstMatch.waitForExistence(timeout: patience))
            lightAndDark { shot("ios-licences-top-\($0)-\(size)") }
            for package in ["cmov 0.", "ctutils 0.", "nohash-hasher 0."] { XCTAssert(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", package)).firstMatch.exists || size == "largest", "\(package) is missing") }
            app.swipeUp()
            lightAndDark { shot("ios-licences-list-\($0)-\(size)") }
        }
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        if let dir = ProcessInfo.processInfo.environment["SHOTS_DIR"] {
            let url = URL(filePath: dir, directoryHint: .isDirectory)
            try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
            try? image.pngRepresentation.write(to: url.appending(path: "\(name).png"))
        }
    }
}
