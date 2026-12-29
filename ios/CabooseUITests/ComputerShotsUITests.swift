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
        for (n, (word, words)) in [("used", "This code no longer works."), ("over", "This code no longer works."), ("nobody", "The computer cannot be reached."), ("clock", "The computer could not be checked."), ("no", "Somebody at the computer said no."),
                                   ("lost", "The connection broke off."), ("tries", "Too many tries."), ("new", "Update Caboose on this phone first."), ("old", "Update Caboose on the computer first."), ("failed", "Something went wrong."), ("notin", "The computer did not let this phone in."), ("early", "The computer stopped answering.")].enumerated() {
            connecting(word); scan()
            if ["no", "notin", "lost", "new", "old"].contains(word) { yes() }
            seen(words)
            XCTAssertGreaterThanOrEqual(app.staticTexts["Not connected"].firstMatch.frame.minY, app.navigationBars.firstMatch.frame.maxY, "\(word) does not begin at its top")
            shots("\(10 + n)-not-\(word)")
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
        connected("asks"); seen("asks something that this version does not know"); seen("Ready"); shots("49-computer-asks")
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
        folders(""); seen("Photos 2026"); shots("50-folders"); seen("Add folders at the computer."); XCTAssertFalse(button("Add a folder").exists)
        folders("asksfolder"); seen("waits for a yes to a new folder"); shots("51-folders-asks-folder")
        folders("asks"); seen("asks something that this version does not know"); shots("55-folders-asks")
        folders("empty"); seen("No folders yet"); shots("52-folders-empty")
        folders("folderaway"); seen("Not there since"); shots("53-folders-one-away"); tap("Holiday slides"); seen("This folder is not there now."); shots("60-folder-away")
        folders("paused"); seen("is paused until"); shots("54-folders-paused")
        // It is there when it is asked first, and not any more after that. In the largest text the row then ends below the screen, with its
        // middle on the edge, where a tap does nothing.
        connected("away"); seen("cannot be reached"); if large { app.swipeUp() }
        tap("Folders"); XCTAssert(app.navigationBars["Folders"].waitForExistence(timeout: patience)); seen("cannot be reached"); shots("56-folders-away")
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

    private let film = "Film of the wedding.mov"
    /// Connects and opens a file of the first folder.
    private func file(_ then: String, _ name: String) { folders(then); tap("Photos 2026"); tap(name) }
    /// A tap on a file, and what the person can do with it.
    private func aFile() {
        file("", "Notes.txt"); seen("Water the plants."); shots("70-file-text")
        // The person can close the place chooser, and nothing is said then.
        tap("Save to Files"); let save = app.buttons["Save"].firstMatch, cancel = app.buttons["Cancel"].firstMatch
        // The chooser is another program of the system, which the first time takes a while to start.
        XCTAssert(save.waitForExistence(timeout: slowPatience)); cancel.tap(); XCTAssert(save.waitForNonExistence(timeout: patience))
        XCTAssert(button("Save to Files").exists); XCTAssertFalse(button("Kept as").exists)
        tap("Save to Files"); XCTAssert(save.waitForExistence(timeout: slowPatience)); XCTAssert(save.wait(for: \.isHittable, toEqual: true, timeout: slowPatience)); save.tap()
        // One of an earlier run is there already. Both stay then, and the page says the new name, which has a number.
        let both = app.buttons["Keep Both"].waitForExistence(timeout: 2); if both { app.buttons["Keep Both"].tap() }
        seen(both ? "Kept as Notes " : "Kept as Notes.txt"); XCTAssertFalse(button("Save to Files").exists); shots("71-file-kept"); back()
        // It is not saved here: Files hides such a name, and its chooser never ends when one of an earlier run is there.
        tap(".env"); seen("Water the plants."); seen("The Files app does not list names that start with a dot."); shots("70-file-dot"); back()
        tap("Beach at sunset.jpg"); XCTAssert(app.images["Beach at sunset.jpg"].waitForExistence(timeout: patience)); shot("72-file-picture"); back()
        tap("A letter to the insurance"); seen("The pages of A letter"); shot("73-file-pdf"); back()
        tap("Empty list.txt"); seen("This file is empty."); shot("74-file-empty"); XCTAssertFalse(button("Share").exists); back()
        tap("Notes.txt"); tap("Ask about it"); XCTAssert(app.buttons["Send"].waitForExistence(timeout: patience)); seen("Notes.txt"); shot("79-file-asked"); XCTAssert(server.chats.isEmpty)
        file("mobile+slow", film); seen("You are on mobile data."); shots("75-file-mobile")
        tap("Use mobile data"); seen("24.0 MB of 48.0 MB"); seen("Keep Caboose open"); shots("76-file-fetching"); tap("Stop"); XCTAssert(button("Empty list.txt").waitForExistence(timeout: patience))
        // With `cut` the page goes on by itself as soon as there is a new line, so here nothing comes after the break.
        file("cutoff", film); seen("The connection broke off."); seen("24.0 MB of 48.0 MB is here."); shots("77-file-broke-off")
        XCTAssert(button("Try again").exists)
        file("", film); seen("Caboose cannot show this kind of file."); shots("78-file-no-view"); XCTAssertFalse(button("Ask about it").exists)
    }
    private func noFile() {
        for (n, (word, words)) in [("gone", "This is gone or was moved."), ("nospace", "has no space for this."), ("phonefull", "This phone has no space for this."), ("damaged", "The file arrived damaged."), ("paused", "is paused until"), ("later", "answers later."), ("off", "cannot be reached.")].enumerated() {
            file("x+file:\(word)", "Notes.txt"); seen(words); shots("\(80 + n)-file-\(word)")
        }
    }

    /// Any file of the computer, once somebody there switched it on.
    private func allMyFiles() {
        folders("fetch"); seen("Or switch on All my files"); XCTAssertFalse(button("All my files").exists); shots("90-all-files-off")
        folders("anyfile"); seen("Find any file and open it here"); shots("91-all-files-on")
        tap("All my files"); seen("Only you see what is found."); shots("92-search")
        search("notes"); seen("Home / Documents / House"); tap("Notes.txt"); seen("Water the plants."); back()
        search("nothing"); seen("No file with that name"); shots("94-nothing-found")
        folders("anyfile+toomany"); tap("All my files"); search("e"); seen("Home / Downloads"); shots("93-found")
        folders("anyfile+nohand"); tap("All my files"); search("notes"); tap("Notes.txt"); seen("You did not confirm it."); XCTAssert(button("Try again").exists); shots("95-not-confirmed")
        folders("anyfile+tooold"); tap("All my files"); search("notes"); tap("Notes.txt"); seen("What was found is too old by now."); XCTAssertFalse(button("Try again").exists); shots("96-too-old")
        folders("anyfile+nolock"); tap("All my files"); seen("This phone needs a code for this."); shots("98-no-screen-lock")
    }
    private func search(_ words: String) {
        let box = app.textFields["Find a file"].exists ? app.textFields["Find a file"] : app.searchFields["Find a file"]
        XCTAssert(box.waitForExistence(timeout: patience)); if button("Clear").exists { button("Clear").tap() }
        box.tap(); box.typeText(words + "\n")
    }
    /// The way back from "Not this one".
    private func refused() { connected("refused"); seen("This phone does not use Fernwood AI."); shots("99-refused"); tap("Use it again"); XCTAssert(button("Use it again").waitForNonExistence(timeout: patience)) }

    /// A computer for the chats, from its page to the answer, and what the chat says when it cannot answer now.
    private func chats() {
        func chat(_ name: String, _ words: String, _ says: String) {
            connected(words); tap("Use it for my chats"); XCTAssert(button("Stop using it for chats").waitForExistence(timeout: patience))
            if name == "112-answer" { if large { app.swipeDown() }; shots("111-in-use"); tap("Disconnect"); seen("Your chats go to"); shots("111-disconnect-in-use"); tap("Stay") }
            app.buttons["Done"].firstMatch.tap(); tap("New chat"); say("What do I pack for three rainy days?"); seen(says); shot(name)
        }
        connected("ai"); XCTAssert(button("Use it for my chats").waitForExistence(timeout: patience)); shots("110-use-it")
        chat("112-answer", "ai", "boots and a warm layer")
        openSettings(); tap("Your computer"); seen("answers your chats"); if large { app.swipeUp() }; tap("Stop using it for chats"); XCTAssert(button("Use it for my chats").waitForExistence(timeout: patience))
        chat("113-quiet", "home", "boots and a warm layer"); XCTAssert(button("Not this one").exists)
        chat("114-waits", "ai+waits", "getting ready")
        chat("115-paused", "ai+paused", "paused until")
        chat("117-asks", "internet", "Fernwood AI answers your questions."); tap("Go on"); seen("boots and a warm layer")
        connected("ai"); tap("Use it for my chats"); back(); tap("Server"); shots("118-server")
    }

    /// The computer has its name where a model has one, also while another model answers.
    private func named() {
        server.add(.words("Rain trousers.")); connected("ai"); tap("Use it for my chats"); XCTAssert(button("Stop using it for chats").waitForExistence(timeout: patience))
        app.buttons["Done"].firstMatch.tap(); tap("New chat"); say("What do I pack for three rainy days?"); seen("boots and a warm layer")
        app.buttons["More"].firstMatch.tap(); tap("Ask another model"); seen("The same question goes to one other model, once."); tap("small-9b")
        seen("Rain trousers."); seen("Your next message goes to Home computer, as always."); shot("119-next"); XCTAssertFalse(app.staticTexts["answers"].exists)
    }

    /// Each card of a job by itself in a chat, see `PretendJobs`.
    private func jobs() {
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "jobs"
        for (n, (work, says)) in [("w-asks", "Move 48 files into 5 folders in Best, inside Photos 2026?"), ("w-press", "Caboose never buys or pays."), ("w-going", "Home computer works on it."), ("w-done", "3 new files at"), ("w-put", "Undo"), ("w-stopped", "Somebody stopped it"), ("w-failed", "did not work"), ("w-secret", "Type the password for library.example"), ("w-other", "Sort Smaller photos instead")].enumerated() {
            app.terminate()
            app.launchEnvironment["CABOOSE_SEED_JOB"] = work; app.launchEnvironment["CABOOSE_SEED_THEME"] = theme; app.launchEnvironment["CABOOSE_COMPUTER_DOOR"] = "pretend:jobs"
            app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
            app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url; app.launch(); seen(says)
            // The card opens at its top, also with the largest text: the website it names is in sight before anything is typed. The pictures scroll.
            if work == "w-secret" { XCTAssert(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "Type the password for library.example")).firstMatch.isHittable, "the website of the password card is out of sight") }
            shots("\(130 + n)-\(work)")
            if work == "w-asks" { tap("Show the whole list"); seen("Picture 8.jpg to June/Picture 8.jpg"); shots("137-list"); tap("Move them"); seen("48 files went into 5 folders."); shots("138-moved"); tap("Undo"); seen("Everything is back.") }
            if work == "w-other" { tap("Sort Smaller photos instead"); XCTAssert(button("Sort Smaller photos instead").waitForNonExistence(timeout: patience)) }
            if work == "w-done" { tap("2 steps"); seen("tried"); shot("139-tried") }
            if work == "w-secret" {
                XCTAssertFalse(button("Fill it in").isEnabled)
                let field = app.secureTextFields["Password"].firstMatch; field.tap(); field.typeText("Fern-4711")
                XCTAssert(button("Fill it in").wait(for: \.isEnabled, toEqual: true, timeout: patience)); shot("140-password")
                // The keyboard leaves little room: the website still stands there.
                if large { XCTAssert(app.staticTexts["library.example"].firstMatch.isHittable, "the website is out of sight while the password is typed") }
            }
        }
    }

    /// Where somebody signed in there, and what the chat shows when a page asks for a password.
    private func websites() {
        connected("sites"); seen("4, one asked for a password"); shots("150-row"); tap("Websites"); seen("library.example"); shots("151-list")
        connected("sites+away"); tap("Websites"); seen("cannot be reached"); seen("library.example"); shots("152-off")
        connected("nosites"); seen("None yet"); shots("154-row-none"); tap("Websites"); seen("No websites yet"); shots("153-none")
        connected("ai"); seen("Ready"); XCTAssertFalse(button("Websites").exists)
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "jobs"
        for (name, seed, door, says) in [("155-bank", "w-bank", "sites", "Sign in again at Home computer"), ("156-again", "w-bank", "sites+signedagain", "You signed in to bank.example again."), ("157-password", "w-again", "jobs+sites", "You signed in there on Monday.")] {
            app.terminate()
            app.launchEnvironment["CABOOSE_SEED_JOB"] = seed; app.launchEnvironment["CABOOSE_COMPUTER_DOOR"] = "pretend:\(door)"
            app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url; app.launch(); seen(says); shots(name)
        }
    }

    /// What the chat shows when no browser there works, before and after the tap that shows where to get one.
    private func noBrowser() {
        connected("links"); seen("Ready")
        app.terminate()
        app.launchEnvironment["CABOOSE_SEED_BROWSER"] = "jobs"; app.launchEnvironment["CABOOSE_SEED_JOB"] = "w-browser"; app.launchEnvironment["CABOOSE_COMPUTER_DOOR"] = "pretend:links"
        app.launchEnvironment["CABOOSE_SERVER_URL"] = server.url; app.launch(); seen("Home computer has no browser that Caboose can use."); shots("158-no-browser")
        tap("Show it on Home computer"); seen("Home computer shows the links now."); shots("159-links")
    }

    private func dark() { theme = "dark"; large = true }
    func testWebsitesLight() { websites() }
    func testWebsitesDarkLargest() { dark(); websites() }
    func testNoBrowserLight() { noBrowser() }
    func testNoBrowserDarkLargest() { dark(); noBrowser() }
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

    func testFileLight() { aFile() }
    func testFileDarkLargest() { dark(); aFile() }
    func testNoFileLight() { noFile() }
    func testNoFileDarkLargest() { dark(); noFile() }

    func testAllMyFilesLight() { allMyFiles() }
    func testAllMyFilesDarkLargest() { dark(); allMyFiles() }
    func testChatsLight() { chats() }
    func testChatsDarkLargest() { dark(); chats() }
    func testNamedLight() { named() }
    func testNamedDarkLargest() { dark(); named() }
    func testJobsLight() { jobs() }
    func testJobsDark() { theme = "dark"; jobs() }
    func testJobsLargest() { large = true; jobs() }
    func testJobsDarkLargest() { dark(); jobs() }
    func testRefusedLight() { refused() }
    func testRefusedDarkLargest() { dark(); refused() }

    /// Without the switch, which is all that a release has, there is no row.
    func testNoRowWithoutTheSwitch() { start(nil); XCTAssert(button("Connections").waitForExistence(timeout: patience)); XCTAssertFalse(button("Your computer").exists) }

    /// The question of the page before that of the system. The simulator asks once, so this is only right on one that has not said yes yet.
    func testCameraAsk() { theme = "light"; connecting("camera"); seen("The square is read with the camera."); shots("03-camera-ask") }
    func testCameraAskDarkLargest() { dark(); connecting("camera"); seen("The square is read with the camera."); shots("03-camera-ask") }
}
