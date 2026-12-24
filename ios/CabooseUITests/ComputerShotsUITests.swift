import XCTest

/// The pages of a computer from the row in Settings on, over the real store and its keys, with the pretend computers of a debug build. Each
/// state is walked to as a person gets there, and has its picture. The Android app has the same pictures.
final class ComputerShotsUITests: ScreenTest {
    private var theme = "light", large = false

    private func shot(_ name: String) {
        let a = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); a.name = "iphone-\(name)-\(theme)-\(large ? "largest" : "normal")"; a.lifetime = .keepAlways; add(a)
    }
    /// One picture, and one for each further screen of it: goes on until a swipe moves nothing.
    private func shots(_ name: String) {
        shot(name)
        guard large else { return }
        for n in 2...6 {
            let before = XCUIScreen.main.screenshot().pngRepresentation
            app.swipeUp()
            if XCUIScreen.main.screenshot().pngRepresentation == before { break }
            shot("\(name)-\(n)")
        }
    }

    /// Starts anew with nothing connected, on the page to connect. `door` is what the pretend computers do.
    private func start(_ door: String?) {
        app.terminate()
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchEnvironment["CABOOSE_COMPUTER_DOOR"] = door.map { "pretend:\($0)" }
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        open()
        openSettings()
    }
    private func connecting(_ door: String) { start(door); tap("Your computer"); XCTAssert(app.navigationBars["Connect a computer"].waitForExistence(timeout: patience)) }
    private func scan() { tap("The square on the computer") }
    private func yes() { tap("maple") }
    /// Connects, and is then on the page of the computer. `then` is what goes on there from the yes on.
    private func connected(_ then: String, first: String = "") { connecting("\(first)then:\(then.isEmpty ? "x" : then)"); scan(); yes(); tap("Continue") }
    private func folders(_ then: String) { connected(then); tap("Folders"); XCTAssert(app.navigationBars["Folders"].waitForExistence(timeout: patience)) }
    private func back() { app.navigationBars.buttons["BackButton"].firstMatch.tap() }

    private func connect() {
        start(""); seen("Needs Caboose on your computer"); shots("01-settings"); tap("Your computer"); seen("Caboose has to be on your computer too"); seen("Hold this phone"); shots("02-hold")
        connecting("nocamera"); seen("may not use the camera"); shots("04-camera-off")
        connecting("othercode"); scan(); seen("That is another code"); shots("05-other-code")
        connecting("asking"); scan(); seen("Asking the computer"); shots("06-asking")
        connecting(""); scan(); seen("maple"); shots("07-words"); yes(); seen("This phone is connected to"); shots("08-connected")
        // Back instead of Continue: it is connected all the same.
        back(); seen("Ready"); XCTAssertFalse(app.staticTexts["Needs Caboose on your computer"].exists)
    }
    private func broken() {
        for (n, (word, words)) in [("used", "Somebody else used this code."), ("over", "This code no longer works."), ("nobody", "There is no such computer"), ("clock", "The computer could not be checked."), ("no", "Somebody at the computer said no."),
                                   ("lost", "The connection broke off."), ("tries", "Too many tries."), ("new", "Update Caboose on this phone first."), ("old", "Update Caboose on the computer first."), ("failed", "Something went wrong."), ("notin", "The computer did not let this phone in."), ("early", "The computer stopped answering.")].enumerated() {
            connecting(word); scan()
            if ["no", "notin", "lost", "new", "old"].contains(word) { yes() }
            seen(words); shots("\(10 + n)-not-\(word)")
            XCTAssertEqual(button("Scan a new code").exists, !["new", "old"].contains(word))
        }
        tap("Scan a new code"); seen("Hold this phone")
    }
    private func computer() {
        connected("others"); seen("Ready"); seen("Anna and Ben"); shots("30-computer")
        tap("Add another computer"); scan(); seen("It stays one computer"); shots("31-replaces"); tap("Stop"); seen("Ready")
        connected("quiet"); seen("Asking Home computer"); shots("32-computer-asking")
        tap("Disconnect"); seen("Disconnect from Home computer?"); tap("Disconnect"); seen("Disconnecting"); shots("48-disconnecting"); seen("could not be told")
        connected("garbled"); seen("That did not work."); shots("46-computer-failed")
        connected("removed+second"); tap("Connect again"); scan(); yes(); seen("Remove the old one?"); shots("45-remove-old"); tap("Remove the old one"); seen("This phone was removed")
        connected("paused"); seen("is paused until"); shots("33-computer-paused")
        connected("off"); seen("cannot be reached"); shots("34-computer-away")
        tap("Disconnect"); seen("It cannot be reached right now"); shots("35-disconnect-away"); tap("Stay")
        connected("old"); seen("Update Caboose on the computer first."); shots("36-computer-update"); back(); seen("Needs an update"); shots("09-settings-update")
        connected("clock"); seen("could not be checked."); shots("41-computer-not-checked")
        for _ in 0..<3 { tap("Try again") }
        XCTAssert(button("Connect again").waitForExistence(timeout: patience)); if large { app.swipeDown() }; shots("44-computer-new-code"); tap("Connect again"); seen("Hold this phone")
        connected("full"); seen("answers later."); shots("42-computer-later")
        connected("removed"); seen("This phone was removed"); shots("37-removed")
        connected("revoked"); seen("Connect it again."); shots("43-connect-again")
        connected("second+deaf"); seen("Ready"); tap("Add another computer"); scan(); yes(); tap("Continue")
        XCTAssert(app.navigationBars["Your computers"].waitForExistence(timeout: patience)); seen("Home computer, Linux"); seen("Ready"); shots("38-two-computers")
        tap("Home computer, Linux"); tap("Disconnect"); seen("Disconnect from Home computer, Linux?"); shots("39-disconnect")
        tap("Disconnect"); seen("could not be told"); shots("40-not-told")
    }
    private func theFolders() {
        folders(""); seen("Photos 2026"); shots("50-folders"); tap("Add a folder"); seen("Choose it at Home computer"); if large { app.swipeDown() }; shots("51-folders-choose")
        folders("empty"); seen("No folders yet"); shots("52-folders-empty")
        folders("folderaway"); seen("Not there since"); shots("53-folders-one-away"); tap("Holiday slides"); seen("This folder is not there now."); shots("60-folder-away")
        folders("paused"); seen("is paused until"); shots("54-folders-paused")
        folders("later"); tap("Add a folder"); seen("answers later"); if large { app.swipeDown() }; shots("55-folders-later")
        // It is there when it is asked first, and not any more after that.
        folders("away"); seen("cannot be reached"); shots("56-folders-away")
    }
    private func inside() {
        folders("moved"); tap("Photos 2026"); seen("Lake in summer"); shots("61-folder"); tap("Lake in summer"); seen("This is gone or was moved."); shots("64-folder-gone")
        folders(""); tap("Photos 2026"); tap("Lake in summer"); seen("Picture 1.jpg")
        // A row further down is made only when the list gets there, and 50 rows are more screens at the largest text than `tap` goes through.
        for _ in 0..<20 where !(button("Show more").exists && button("Show more").isHittable) { app.swipeUp() }
        tap("Show more")
        for _ in 0..<8 where !app.staticTexts["Picture 60.jpg"].exists { app.swipeUp() }
        seen("Picture 60.jpg"); shot("62-folder-more"); back()
        tap("Old scans"); seen("Nothing in here"); shots("63-folder-empty"); back()
        tap("Stop showing this folder"); seen("Caboose does not see it any more"); shots("66-folder-stop")
        app.buttons["Stop showing"].firstMatch.tap()
        XCTAssert(app.navigationBars["Folders"].waitForExistence(timeout: patience)); XCTAssert(button("Photos 2026").waitForNonExistence(timeout: patience))
        folders("notallowed"); tap("Photos 2026"); seen("This phone may not see this folder any more."); shots("65-folder-not-allowed")
    }

    private func dark() { theme = "dark"; large = true }
    func testConnectLight() { connect() }
    func testConnectDarkLargest() { dark(); connect() }
    func testBrokenLight() { broken() }
    func testBrokenDarkLargest() { dark(); broken() }
    func testComputerLight() { computer() }
    func testComputerDarkLargest() { dark(); computer() }
    func testFoldersLight() { theFolders() }
    func testFoldersDarkLargest() { dark(); theFolders() }
    func testInsideLight() { inside() }
    func testInsideDarkLargest() { dark(); inside() }

    /// Without the switch, which is all that a release has, there is no row.
    func testNoRowWithoutTheSwitch() { start(nil); XCTAssert(button("Connections").waitForExistence(timeout: patience)); XCTAssertFalse(button("Your computer").exists) }

    /// The question of the page before that of the system. The simulator asks once, so this is only right on one that has not said yes yet.
    func testCameraAsk() { theme = "light"; connecting("camera"); seen("The square is read with the camera."); shots("03-camera-ask") }
    func testCameraAskDarkLargest() { dark(); connecting("camera"); seen("The square is read with the camera."); shots("03-camera-ask") }
}
