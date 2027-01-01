import XCTest

/// Walks the main flows end to end and saves a screenshot per step, for UX reviews. Invented data only.
/// Steps that do not come are skipped, so one missing screen does not hide the rest of a flow.
final class FlowShotsUITests: ScreenTest {
    private var size = "normal"

    private var shotsFolder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "flow-iphone-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    private func shot(_ step: String) {
        lightAndDark { look in
            let name = "\(step)-\(look)-\(size)"
            let image = XCUIScreen.main.screenshot()
            let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
            try? image.pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
        }
    }

    private func launch(_ env: [String: String]) {
        app.terminate()
        XCUIDevice.shared.appearance = .light
        app.launchArguments = textSize(size)
        var next = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": "light"]
        for (k, v) in env { next[k] = v }
        app.launchEnvironment = next
        app.launch()
    }

    private func soft(_ text: String, _ wait: Double = 10) -> Bool {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch.waitForExistence(timeout: wait)
    }

    /// Scrolls until a button that starts with `start` can be tapped, then taps it. False when it never comes.
    @discardableResult private func reach(_ start: String, wait: Double = 10) -> Bool {
        let b = button(start)
        _ = b.waitForExistence(timeout: wait)
        for _ in 0..<10 {
            if b.exists, b.isHittable, b.frame.midY > 100, b.frame.midY < app.frame.height * 0.85 { b.tap(); return true }
            if !b.exists { return false }
            app.swipeUp(velocity: .slow)
        }
        if b.exists, b.isHittable { b.tap(); return true }
        return false
    }

    private func backOnce() {
        let b = app.buttons["BackButton"].firstMatch
        if b.exists, b.isHittable { b.tap() } else if app.navigationBars.buttons.firstMatch.exists { app.navigationBars.buttons.firstMatch.tap() }
    }

    // MARK: First run, adding a server, a chat with a tool that asks, and finding the chat again.

    private func firstRun() {
        server.add(.words("A **turntable** turns engines around at the end of a line."), .call("timer_set", #"{"seconds_n":1200}"#), .words("No timer then."))
        launch([:])
        _ = soft("Get started", patience)
        shot("first-1-welcome")
        getStarted()
        _ = soft("Do you have an AI server?")
        shot("first-2-choose")
        if reach("Other ways") { shot("first-3-other-ways") }
        if reach("Type an address") {
            _ = app.textFields["Server address"].waitForExistence(timeout: patience)
            shot("first-4-address")
            write(server.url, into: app.textFields["Server address"])
            app.buttons["Connect"].tap()
        }
        _ = soft("What are we working on?", patience)
        shot("first-5-connected")
        if reach("What works") { _ = soft("Caboose uses your server"); shot("first-6-what-works"); if reach("Done") {} }
        say("What is a turntable?")
        _ = soft("turns engines", patience)
        say("Set a 20 minute timer")
        _ = soft("Needs your OK", patience)
        shot("approval-1-asks")
        if app.buttons["Not now"].exists { app.buttons["Not now"].tap() }
        _ = soft("No timer then.", patience)
        shot("approval-2-skipped")
        app.navigationBars.buttons.firstMatch.tap()
        _ = soft("What is a turntable?")
        shot("search-1-chats")
        let box = app.searchFields["Search chats, files, About me"].firstMatch
        if box.waitForExistence(timeout: 5) {
            box.tap(); app.typeText("engines")
            _ = soft("turntable")
            shot("search-2-results")
        }
    }

    /// Scrolls a field into view above the keyboard, then types into it.
    private func fill(_ label: String, _ text: String) {
        let field = app.textFields[label]
        for _ in 0..<10 where !(field.exists && field.isHittable) { app.swipeUp(velocity: .slow) }
        write(text, into: field)
    }

    // MARK: Your health: start, add a medicine, order it.

    private func health() {
        launch(["CABOOSE_SEED_HEALTH": "start"])
        _ = soft("Your health", patience)
        shot("health-1-new-folder")
        if reach("Start Your health") {
            _ = soft("Lock this folder?")
            shot("health-2-lock")
            reach("Start")
        }
        _ = soft("Medicines")
        shot("health-3-page")
        if reach("Medicines") {
            if reach("Add a medicine") {
                if !app.textFields["Name"].waitForExistence(timeout: 2) { _ = reach("Type it", wait: 4) }
                _ = app.textFields["Name"].waitForExistence(timeout: patience)
                shot("health-4-add-form")
                fill("Name", "Ramipril")
                fill("Strength", "5 mg")
                fill("How many a day", "1")
                fill("In a full pack", "28")
                reach("Save")
            }
            _ = soft("Order by")
            shot("health-5-medicine")
            if reach("More for Ramipril"), reach("Order now") {
                _ = soft("I ordered")
                shot("health-6-order-sheet")
                reach("I ordered")
                _ = soft("Pick up by") || soft("Collect by")
            }
            backOnce()
        }
        _ = soft("Redeem")
        shot("health-7-ordered")
        launch(["CABOOSE_SEED_HEALTH": "turn"])
        _ = soft("Your turn", patience)
        shot("health-8-your-turn")
    }

    // MARK: A folder: its page, the Add menu; Your turn and the Timetable.

    private func folderAndTurn() {
        launch(["CABOOSE_SEED_ACTIONS": "demo", "CABOOSE_SEED_SCREEN": "chats"])
        _ = soft("Today", patience)
        shot("turn-1-chats")
        if reach("See all") { shot("turn-2-all"); backOnce() }
        if reach("Timetable") { _ = soft("Morning mail digest"); shot("turn-3-timetable"); backOnce() }
        if reach("Flat on Elm Street") {
            _ = soft("E-sign the flat contract")
            shot("folder-1-page")
            if reach("Add") {
                _ = soft("Photos")
                shot("folder-2-add-menu")
            }
        }
    }

    private func run(_ s: String, _ body: () -> Void) { size = s; body() }

    func testFirstRunNormal() { run("normal", firstRun) }
    func testFirstRunLargest() { run("largest", firstRun) }
    func testHealthNormal() { run("normal", health) }
    func testHealthLargest() { run("largest", health) }
    func testFolderAndTurnNormal() { run("normal", folderAndTurn) }
    func testFolderAndTurnLargest() { run("largest", folderAndTurn) }
}
