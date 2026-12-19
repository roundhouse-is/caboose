import XCTest

/// UI tests and acceptance screenshots for phase 1 of Your shopping.
final class ShopUITests: ScreenTest {
    private static let seeds = ["start", "empty", "find", "folder", "order", "order_more", "delivered", "chat", "draft", "deal", "turn", "late", "chat_card", "receipt"]

    private var shotsFolder: URL {
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appending(path: "shop-shots", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        return url
    }

    private func shot(_ name: String) {
        let data = XCUIScreen.main.screenshot().pngRepresentation
        try? data.write(to: shotsFolder.appending(path: "\(name).png"))
    }

    private func launchSeed(_ seed: String, theme: String, large: Bool) {
        app.launchEnvironment["CABOOSE_FRESH"] = "1"
        app.launchEnvironment["CABOOSE_SEED_SHOP"] = seed
        app.launchEnvironment["CABOOSE_SEED_THEME"] = theme
        app.launchArguments = ["-UIPreferredContentSizeCategoryName", large ? "UICTContentSizeCategoryAccessibilityXXXL" : "UICTContentSizeCategoryL"]
        app.launch()
    }

    private func captureGroup(theme: String, large: Bool, seeds: [String]? = nil) {
        let size = large ? "largest" : "normal"
        for seed in seeds ?? Self.seeds {
            launchSeed(seed, theme: theme, large: large)
            switch seed {
            case "start":
                seen("Your shopping")
            case "empty":
                seen("Find your orders")
            case "find":
                seen("3 orders, 9 mails")
            case "folder":
                seen("Orders")
            case "order":
                seen("Track the parcel")
            case "order_more":
                seen("Kept as its own folder too")
                seen("Voltwerk has packed your graphics card")
            case "delivered":
                seen("Return until")
            case "chat":
                seen("Keep this order in Your shopping?")
            case "draft":
                seen("Watch it")
            case "deal":
                seen("Open the shop")
            case "turn":
                seen("Parcel from Voltwerk today")
            case "late":
                seen("Ask Voltwerk about your order")
            case "chat_card":
                seen("Track the parcel")
            case "receipt":
                seen("Your receipt")
            default:
                break
            }
            Thread.sleep(forTimeInterval: 0.4)
            shot("\(seed)-\(theme)-\(size)")
            if seed == "order_more" || seed == "receipt" {
                app.swipeUp()
                app.swipeUp()
                Thread.sleep(forTimeInterval: 0.4)
                shot("\(seed)-details-\(theme)-\(size)")
            }
            app.terminate()
        }
    }

    func testYourShoppingStartsFromStepOne() {
        launchSeed("start", theme: "light", large: false)
        tap("Your shopping")
        seen("Find your orders in your mail?")
        app.terminate()
    }

    func testSeededOrderPageAtLargestText() {
        launchSeed("order", theme: "light", large: true)
        let track = app.buttons["Track the parcel"].firstMatch
        for _ in 0..<8 {
            if track.exists, track.isHittable { break }
            app.swipeUp()
        }
        XCTAssert(track.waitForExistence(timeout: patience), "Track the parcel is not visible")
        let have = app.buttons["I have it"].firstMatch
        for _ in 0..<8 {
            if have.exists, have.isHittable { break }
            app.swipeUp()
        }
        XCTAssert(have.waitForExistence(timeout: patience), "I have it is not visible")
        app.terminate()
    }

    func testSeededLateOrderAtLargestText() {
        launchSeed("late", theme: "light", large: true)
        seen("Ask Voltwerk about your order")
        let write = app.buttons["Write the mail"].firstMatch
        for _ in 0..<8 {
            if write.exists, write.isHittable { break }
            app.swipeUp()
        }
        XCTAssert(write.waitForExistence(timeout: patience), "Write the mail is not visible")
        app.terminate()
    }

    func testShotsLightNormal() { captureGroup(theme: "light", large: false) }
    func testShotsDarkNormal() { captureGroup(theme: "dark", large: false) }
    func testShotsLightLargest() { captureGroup(theme: "light", large: true) }
    func testShotsDarkLargest() { captureGroup(theme: "dark", large: true) }

    private static let round1aSeeds = ["order_more", "late", "chat_card", "receipt"]
    func testRound1aLightNormal() { captureGroup(theme: "light", large: false, seeds: Self.round1aSeeds) }
    func testRound1aDarkNormal() { captureGroup(theme: "dark", large: false, seeds: Self.round1aSeeds) }
    func testRound1aLightLargest() { captureGroup(theme: "light", large: true, seeds: Self.round1aSeeds) }
    func testRound1aDarkLargest() { captureGroup(theme: "dark", large: true, seeds: Self.round1aSeeds) }
}
