import XCTest

/// A passphrase, a sign-in at a stand-in for Google, the first backup by itself, and the way to it from Restore.
final class BackupUITests: ScreenTest {
    func testABackupGoesToDriveByItselfAndIsFoundThere() {
        let google = DriveStandIn(server)
        app.launchEnvironment["CABOOSE_DRIVE"] = server.url
        server.add(.words("On the left."))
        open()
        say("Which side is the platform on?"); seen("On the left.")
        openSettings()
        tap("Back up or restore")
        seen("Not backed up"); picture("1-none")

        tap("Set a passphrase")
        let one = app.secureTextFields["Passphrase"], two = app.secureTextFields["The same again"], save = app.buttons["Save"]
        XCTAssert(one.waitForExistence(timeout: patience))
        XCTAssertFalse(save.isEnabled)
        one.tap(); one.typeText("a good passphrase")
        two.tap(); two.typeText("a good")
        seen("The two do not match.")
        XCTAssertFalse(save.isEnabled)
        two.typeText(" passphrase")
        picture("2-passphrase")
        save.tap()

        tap("Google Drive")
        seen("It can open only files it made itself")
        picture("3-sign-in")
        tap("Sign in with Google")
        allowTheBrowser()
        // iOS asks about notices once for each install, and another test may have been first.
        if question("Allow").waitForExistence(timeout: 5) { allow("Allow") }
        seen("Backed up")
        XCTAssertEqual(google.names.count, 1)
        for _ in 0..<3 { app.swipeDown() }
        picture("4-backed-up")
        google.add("caboose-old.cbk", at: 1_796_000_000_000, phone: "another", device: "Pixel 8")
        tap("Find it in Google Drive")
        seen("In the Drive of sam@example.com")
        picture("5-list")
        button("\(Calendar.current.component(.day, from: .now)) ").tap()
        seen("Backup found"); seen("From iPhone")
        picture("6-found")
    }

    /// Nothing is cut at the largest text size, and each page scrolls to its end.
    func testThePagesAreReadInLargeText() {
        let google = DriveStandIn(server)
        app.launchEnvironment["CABOOSE_DRIVE"] = server.url
        app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]
        open(); openSettings()
        tap("Back up or restore")
        seen("Not backed up"); picture("large-1")
        tap("Google Drive"); picture("large-2")
        tap("Sign in with Google"); allowTheBrowser()
        seen("sam@example.com"); picture("large-3")
        tap("Find it in Google Drive")
        seen("No Caboose backup found for sam@example.com"); picture("large-4")
        XCTAssert(google.names.isEmpty)
    }

    private func picture(_ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name; a.lifetime = .keepAlways
        add(a)
    }
}
