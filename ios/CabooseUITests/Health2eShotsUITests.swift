import XCTest

/// Pictures of round 2e Book, I booked and the doctors card in a chat, light and dark, normal and largest text.
final class Health2eShotsUITests: ScreenTest {
    private var folder: URL {
        let path = ProcessInfo.processInfo.environment["SHOTS_DIR"] ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appending(path: "health2e-iphone-shots").path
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
    private func launch(_ seed: String, size: String, region: String = "DE", at part: String? = nil) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        app.launchEnvironment = [
            "CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15",
            "CABOOSE_SEED_HEALTH": seed, "CABOOSE_SEED_THEME": "light", "CABOOSE_SEED_REGION": region,
            "CABOOSE_LOCK": "off",
        ]
        if let part { app.launchEnvironment["CABOOSE_SEED_SCROLL"] = part }
        app.launch()
    }

    private func contains(_ text: String) -> NSPredicate { NSPredicate(format: "label CONTAINS[c] %@", text) }
    private func on(_ text: String) -> XCUIElement { app.descendants(matching: .any).matching(contains(text)).firstMatch }

    private func runAppearance(size: String) {
        for (region, name) in [("DE", "de"), ("GB", "gb")] {
            launch("book", size: size, region: region)
            XCTAssertTrue(on("Book with Dr Lena Beispiel").waitForExistence(timeout: patience))
            XCTAssertTrue(app.buttons["Copy"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-book-\(name)-\($0)-\(size)") }
            if name == "de" {
                launch("book", size: size, region: region, at: "By phone")
                XCTAssertTrue(on("By phone").waitForExistence(timeout: patience))
                lightAndDark { shot("ios-book-\(name)-\($0)-\(size)-mid") }
                if size == "largest" {
                    launch("book", size: size, region: region, at: "Web form")
                    XCTAssertTrue(on("Web form").waitForExistence(timeout: patience))
                    lightAndDark { shot("ios-book-\(name)-\($0)-\(size)-mid2") }
                }
            }
            if name == "de" || size == "largest" {
                launch("book", size: size, region: region, at: "end")
                XCTAssertTrue(app.buttons["Cancel"].waitForExistence(timeout: patience))
            } else {
                launch("book", size: size, region: region, at: "By mail")
                XCTAssertTrue(on("By mail").waitForExistence(timeout: patience))
            }
            lightAndDark { shot("ios-book-\(name)-\($0)-\(size)-end") }
        }

        launch("book-when", size: size)
        XCTAssertTrue(app.buttons["Save"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-book-when-\($0)-\(size)") }

        launch("book-when-time", size: size)
        XCTAssertTrue(app.switches.firstMatch.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-book-when-time-\($0)-\(size)") }

        launch("book-mail", size: size)
        XCTAssertTrue(on("Mail draft").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-book-mail-\($0)-\(size)") }
        if size == "largest" {
            launch("book-mail", size: size, at: "end")
            XCTAssertTrue(app.buttons["Not now"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-book-mail-\($0)-\(size)-end") }
        }

        launch("book-reason", size: size)
        XCTAssertTrue(on("Remove the reason from the referral").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-book-reason-\($0)-\(size)") }
        if size == "largest" {
            // "Grund:" is a line inside the one text of the request, which has no part of its own to open at, so this is one drag.
            let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72))
            from.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.27)))
            XCTAssertTrue(on("Grund:").waitForExistence(timeout: patience))
            lightAndDark { shot("ios-book-reason-\($0)-\(size)-mid") }
            launch("book-reason", size: size, at: "end")
            XCTAssertTrue(app.buttons["Remove the reason from the referral"].waitForExistence(timeout: patience))
            lightAndDark { shot("ios-book-reason-\($0)-\(size)-end") }
        }

        launch("booked", size: size)
        XCTAssertTrue(on("Appointment with Dr Lena Beispiel").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-booked-\($0)-\(size)") }
        launch("booked", size: size, at: "Timeline")
        XCTAssertTrue(on("Timeline").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-booked-\($0)-\(size)-timeline") }
        launch("booked", size: size, at: "person:Dr Lena Beispiel")
        XCTAssertTrue(on("Dermatologin, Hautpraxis").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-booked-\($0)-\(size)-people") }

        launch("doctor-chat", size: size, at: "top")
        XCTAssertTrue(on("Find an English-speaking dermatologist near me").waitForExistence(timeout: patience))
        XCTAssertTrue(on("3 doctors found").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-chat-\($0)-\(size)") }
        for (part, key, suffix) in [
            ("doctor:Dr Erika Muster", "Dr Erika Muster, Dermatologin", "cards"),
            ("doctor:Dr Erika Muster:Open", "Closed 21 Dec to 3 Jan", "open"),
            ("doctor:Dr Erika Muster:Red flags", "Not for your insurance", "flags"),
        ] {
            launch("doctor-chat", size: size, at: part)
            XCTAssertTrue(on(key).waitForExistence(timeout: patience))
            lightAndDark { shot("ios-doctor-chat-\($0)-\(size)-\(suffix)") }
        }
        launch("doctor-chat", size: size, at: "doctor:Dr Erika Muster@end")
        XCTAssertTrue(app.buttons.matching(contains("Keep Dr Erika Muster")).firstMatch.waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-chat-\($0)-\(size)-end") }

        launch("doctor-running", size: size)
        XCTAssertTrue(on("Reading hautsite").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-running-\($0)-\(size)") }

        launch("doctor-nothing", size: size)
        XCTAssertTrue(on("No dermatologists found").waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-nothing-\($0)-\(size)") }

        launch("doctor-plan", size: size)
        XCTAssertTrue(app.buttons["Start"].waitForExistence(timeout: patience))
        lightAndDark { shot("ios-doctor-plan-\($0)-\(size)") }
    }

    func test2eNormal() { runAppearance(size: "normal") }
    func test2eLargest() { runAppearance(size: "largest") }
}
