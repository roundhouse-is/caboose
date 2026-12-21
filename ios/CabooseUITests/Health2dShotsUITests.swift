import XCTest

/// Pictures of round 2d People and Find a doctor, light and dark, normal and largest text.
final class Health2dShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2d-iphone-shots").path
        let url = URL(filePath: path, directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: folder.appending(path: "\(name).png"))
    }

    /// Starts on `seed`, opened at the part `at` names (`CABOOSE_SEED_SCROLL`), so no picture needs a finger to scroll.
    private func launch(_ seed: String, size: String, at part: String? = nil) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_REGION": "DE",
            "CABOOSE_LOCK": "off",
        ]
        if let part { app.launchEnvironment["CABOOSE_SEED_SCROLL"] = part }
        app.launch()
    }

    private func contains(_ text: String) -> NSPredicate { NSPredicate(format: "label CONTAINS[c] %@", text) }
    private func on(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(contains(text)).firstMatch }

    private func runAppearance(size: String) {
        launch("people", size: size, at: "People")
        XCTAssertTrue(on("Dr Lena Beispiel").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-people-\($0)-\(size)") }
        launch("people", size: size, at: "person:Dr Max Muster")
        XCTAssertTrue(on("Away 4 to 15 Jan, the practice's page says").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-people-away-\($0)-\(size)") }

        launch("people-empty", size: size, at: "People")
        XCTAssertTrue(on("Find a doctor").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-people-empty-\($0)-\(size)") }

        launch("person-add", size: size)
        XCTAssertTrue(app.staticTexts["Add a person"].waitForExistence(timeout: patience) || app.navigationBars["Add a person"].waitForExistence(timeout: 2))
        lightAndDark { shot("ios-person-add-\($0)-\(size)") }
        if size == "largest" {
            launch("person-add", size: size, at: "end")
            XCTAssertTrue(app.buttons["Save"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-person-add-\($0)-\(size)-end") }
        }

        launch("role", size: size)
        XCTAssertTrue(app.buttons["Your GP"].waitForExistence(timeout: patience) || app.staticTexts["Set role"].waitForExistence(timeout: 2))
        lightAndDark { shot("ios-role-\($0)-\(size)") }
        if size == "largest" {
            launch("role", size: size, at: "end")
            XCTAssertTrue(app.buttons["No role"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-role-\($0)-\(size)-end") }
        }

        for seed in ["find-start", "find-referral"] {
            launch(seed, size: size)
            XCTAssertTrue(app.staticTexts["What kind of doctor?"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-\(seed)-\($0)-\(size)") }
            if size == "largest" {
                launch(seed, size: size, at: "end")
                XCTAssertTrue(app.buttons["Find doctors"].waitForExistence(timeout: patience))
                lightAndDark { shot("ios-\(seed)-\($0)-\(size)-end") }
            }
        }

        launch("find-running", size: size, at: "doctor-search")
        XCTAssertTrue(on("Reading hautsite.example").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-find-running-\($0)-\(size)") }

        launch("cards", size: size, at: "doctors")
        XCTAssertTrue(on("3 doctors found").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-cards-sort-\($0)-\(size)") }
        launch("cards", size: size, at: "doctor:Dr Lena Haut")
        XCTAssertTrue(on("Dr Lena Haut, Dermatologin").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-cards-\($0)-\(size)") }
        if size == "largest" {
            launch("cards", size: size, at: "doctor:Dr Lena Haut@end")
            XCTAssertTrue(app.buttons.matching(contains("Keep Dr Lena Haut")).firstMatch.waitForExistence(timeout: patience))
            lightAndDark { shot("ios-cards-\($0)-\(size)-end") }
        }
        launch("cards", size: size, at: "doctor:Dr Max Muster")
        XCTAssertTrue(on("Musterweg 2, 12345 Musterstadt").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-cards-unknown-\($0)-\(size)") }
        if size == "largest" {
            launch("cards", size: size, at: "doctor:Dr Max Muster@end")
            XCTAssertTrue(app.staticTexts.matching(contains("Identity unclear")).firstMatch.waitForExistence(timeout: patience))
            XCTAssertTrue(app.buttons.matching(contains("Keep Dr Max Muster")).firstMatch.waitForExistence(timeout: patience))
            lightAndDark { shot("ios-cards-unknown-\($0)-\(size)-end") }
        }
        launch("cards", size: size, at: "doctor:Dr Erika Muster")
        XCTAssertTrue(app.staticTexts.matching(contains("Dr Erika Muster, Dermatologin")).firstMatch.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-cards-closed-\($0)-\(size)") }
        if size == "largest" {
            launch("cards", size: size, at: "doctor:Dr Erika Muster@end")
            XCTAssertTrue(app.staticTexts.matching(contains("Not for your insurance")).firstMatch.waitForExistence(timeout: patience))
            lightAndDark { shot("ios-cards-closed-\($0)-\(size)-end") }
        }

        launch("no-results", size: size, at: "no-doctors@end")
        XCTAssertTrue(on("No dermatologists found").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-no-results-\($0)-\(size)") }
        if size == "largest" {
            launch("no-results", size: size, at: "no-doctors")
            XCTAssertTrue(app.buttons["Try any insurance"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-no-results-\($0)-\(size)-end") }
        }

        launch("referral-paper", size: size, at: "paper:Arztbrief Praxis Beispiel")
        XCTAssertTrue(on("Arztbrief Praxis Beispiel").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-referral-paper-\($0)-\(size)") }
        launch("referral-paper", size: size, at: "paper:Arztbrief Praxis Beispiel@end")
        XCTAssertTrue(app.buttons.matching(contains("Find a dermatologist")).firstMatch.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-referral-paper-\($0)-\(size)-find") }
    }

    func test2dNormal() { runAppearance(size: "normal") }
    func test2dLargest() { runAppearance(size: "largest") }
}
