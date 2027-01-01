import XCTest

/// Found doctors fold, one opens, Not for me takes it out with Undo, and My doctor keeps one in Your doctors. Pictures of the doctors part
/// folded and opened and of Your doctors, at normal text in light and at the largest text in dark.
final class DoctorsNotForMeUITests: ScreenTest {
    private var folder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "doctors-iphone-shots")
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    private func launch(size: String = "normal", at part: String? = nil) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": "doctors", "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_REGION": "DE",
            "CABOOSE_LOCK": "off",
        ]
        if let part { app.launchEnvironment["CABOOSE_SEED_SCROLL"] = part }
        app.launch()
    }

    private func on(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", text)).firstMatch }
    private func row(_ label: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", label)).firstMatch }

    func testNotForMeAndMyDoctor() {
        launch(at: "doctors")
        tap("Care team")
        let varga = row("Dr Ines Varga")
        for _ in 0..<8 where !varga.exists { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(varga.waitForExistence(timeout: patience))
        XCTAssertTrue(on("Dr Otto Brenner").exists, "the far one is in the last row")
        varga.tap()
        let notForMe = app.buttons["Not for me: Dr Ines Varga"]
        XCTAssertTrue(notForMe.waitForExistence(timeout: patience))
        notForMe.tap()
        XCTAssertTrue(on("Dr Ines Varga is not suggested again.").waitForExistence(timeout: patience))
        XCTAssertFalse(row("Dr Ines Varga").exists)
        app.buttons["Undo"].firstMatch.tap()
        XCTAssertTrue(row("Dr Ines Varga").waitForExistence(timeout: patience))

        row("Marktplatz Practice").tap()
        let mine = app.buttons["My doctor: Marktplatz Practice"]
        XCTAssertTrue(mine.waitForExistence(timeout: patience))
        mine.tap()
        let both = app.buttons["Keep both"]
        if both.waitForExistence(timeout: 2) { both.tap() }
        // A doctor of your own leaves the found list and stands in Your doctors.
        XCTAssertTrue(on("Added to Your health").waitForExistence(timeout: patience))
        XCTAssertFalse(app.buttons["My doctor: Marktplatz Practice"].exists)
    }

    func testShots() {
        for (size, look) in [("normal", "light"), ("largest", "dark")] {
            launch(size: size, at: "doctors")
            tap("Care team")
            let varga = row("Dr Ines Varga")
            for _ in 0..<8 where !varga.exists { app.swipeUp(velocity: .slow) }
            XCTAssertTrue(varga.waitForExistence(timeout: patience))
            switchLook(look)
            shot("iphone-doctors-folded-\(size)-\(look)")
            varga.tap()
            XCTAssertTrue(app.buttons["Not for me: Dr Ines Varga"].waitForExistence(timeout: patience))
            screenAtRest()
            shot("iphone-doctors-opened-\(size)-\(look)")
            launch(size: size, at: "Your doctors")
            tap("Care team")
            XCTAssertTrue(on("Hausarztpraxis Lind").waitForExistence(timeout: patience))
            switchLook(look)
            shot("iphone-your-doctors-\(size)-\(look)")
        }
    }
}
