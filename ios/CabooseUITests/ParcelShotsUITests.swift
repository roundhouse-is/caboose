import XCTest

/// A parcel to pick up: on Chats, its page, its code, and the ones that are not sure. Invented data, light and dark, normal and largest text.
final class ParcelShotsUITests: ScreenTest {
    private func shot(_ name: String) {
        guard let home = ProcessInfo.processInfo.environment["SIMULATOR_HOST_HOME"] else { return }
        let folder = URL(filePath: "\(home)/parcel-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: folder.appending(path: "iphone-\(name).png"))
    }
    private func start(_ mode: String, _ open: String?, _ size: String) {
        XCUIDevice.shared.appearance = .light
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_PARCEL"] = mode
        app.launchEnvironment["CABOOSE_SEED_PARCEL_OPEN"] = open
        app.launchArguments = textSize(size)
        app.launch()
    }
    private func pages(_ size: String) {
        start("last", nil, size); seen("Open until 18:30")
        lightAndDark { shot("chats-\($0)-\(size)") }
        // The way by hand: the code from the card, back, and Picked up with its Undo.
        tap("Show code"); seen("Have your identity card ready"); shot("code-light-\(size)")
        tap("Close"); seen("Kiosk Lindenblatt")
        app.terminate()
        for (mode, words) in [("last", "Probably the last day today"), ("waiting", "Kept until about"), ("unsure", "Not sure this one is real"), ("money", "Do not pay from the mail"), ("link", "Came through your mask"), ("locker", "Locker 214")] {
            start(mode, "page", size); seen(mode == "link" ? "The mask names" : words)
            lightAndDark { shot("\(mode)-\($0)-\(size)") }
            app.terminate()
        }
        for (mode, words) in [("link", "Get the code"), ("locker", "Type this at the locker"), ("number", "Show this number")] {
            start(mode, "code", size); seen(words); shot("\(mode)-code-light-\(size)")
            app.terminate()
        }
        for mode in ["order", "shopping"] {
            start(mode, nil, size); seen("Kiosk Lindenblatt")
            lightAndDark { shot("\(mode)-\($0)-\(size)") }
            app.terminate()
        }
    }
    func testNormal() { pages("normal") }
    func testLargest() { pages("largest") }

    func testPickedUpAndUndo() {
        start("last", "page", "normal"); seen("Pick up your parcel")
        tap("Picked up"); seen("Undo"); shot("picked-light-normal")
        tap("Undo"); seen("Pick up your parcel")
    }
    /// One tap on a mail that is not sure makes it a parcel like any other.
    func testItIsReal() {
        start("unsure", "page", "normal"); seen("Not sure this one is real")
        tap("It is real"); seen("You said that this one is real."); seen("Picked up"); shot("real-light-normal")
    }
}
