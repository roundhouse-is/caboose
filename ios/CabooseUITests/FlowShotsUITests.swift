import XCTest

/// Walks the main flows end to end and saves a screenshot per step, for UX reviews. Invented data only.
/// Steps that do not come are skipped, so one missing screen does not hide the rest of a flow.
final class FlowShotsUITests: ScreenTest {
    private var theme = "light"
    private var size = "normal"

    private var shotsFolder: URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let folder = docs.appending(path: "flow-iphone-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    private func shot(_ step: String) {
        RunLoop.current.run(until: .now + 0.5)
        let name = "\(step)-\(theme)-\(size)"
        let image = XCUIScreen.main.screenshot()
        let a = XCTAttachment(screenshot: image); a.name = name; a.lifetime = .keepAlways; add(a)
        try? image.pngRepresentation.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    private func launch(_ env: [String: String]) {
        app.terminate()
        XCUIDevice.shared.appearance = theme == "dark" ? .dark : .light
        app.launchArguments = [
            "-UIPreferredContentSizeCategoryName",
            size == "largest" ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL",
        ]
        var next = ["CABOOSE_FRESH": "1", "CABOOSE_UNDO_SECONDS": "15", "CABOOSE_SEED_THEME": theme]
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
        let box = app.searchFields["Search chats, files, memory"].firstMatch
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
        if reach("Add a medicine") {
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
        if reach("Order now") { _ = soft("I ordered"); shot("health-6-order-sheet"); reach("I ordered") }
        _ = soft("Redeem")
        shot("health-7-ordered")
        launch(["CABOOSE_SEED_HEALTH": "turn"])
        _ = soft("Your turn", patience)
        shot("health-8-your-turn")
    }

    // MARK: A folder: its page, the Add menu; Your turn and the Timetable.

    private func folderAndTurn() {
        launch(["CABOOSE_SEED_ACTIONS": "demo", "CABOOSE_SEED_SCREEN": "chats"])
        _ = soft("Your turn", patience)
        shot("turn-1-chats")
        if reach("See all") { RunLoop.current.run(until: .now + 1); shot("turn-2-all"); backOnce() }
        if reach("Timetable") { _ = soft("Morning mail digest"); shot("turn-3-timetable"); backOnce() }
        if reach("Flat on Elm Street") {
            _ = soft("E-sign the flat contract")
            shot("folder-1-page")
            if reach("Add") {
                _ = soft("A photo or file")
                shot("folder-2-add-menu")
                if reach("A photo or file") { RunLoop.current.run(until: .now + 1); shot("folder-3-add-paper") }
            }
        }
    }

    private func run(_ t: String, _ s: String, _ body: () -> Void) { theme = t; size = s; body() }

    func testFirstRunLightNormal() { run("light", "normal", firstRun) }
    func testFirstRunDarkLargest() { run("dark", "largest", firstRun) }
    func testHealthLightNormal() { run("light", "normal", health) }
    func testHealthDarkLargest() { run("dark", "largest", health) }
    func testFolderAndTurnLightNormal() { run("light", "normal", folderAndTurn) }
    func testFolderAndTurnDarkLargest() { run("dark", "largest", folderAndTurn) }
}
