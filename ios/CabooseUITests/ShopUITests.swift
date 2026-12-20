import XCTest

/// UI tests and acceptance screenshots for phase 1 of Your shopping.
final class ShopUITests: ScreenTest {
    private static let seeds = ["start", "empty", "find", "folder", "order", "order_more", "asked", "delivered", "chat", "draft", "deal", "turn", "late", "chat_card", "receipt", "share", "shops", "group", "piece", "alert", "listing"]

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
                seen("4 orders found in your mail")
            case "folder":
                seen("Orders")
            case "order":
                seen("Track the parcel")
            case "order_more":
                seen("Kept as its own folder too")
                seen("Voltwerk has packed your graphics card")
            case "asked":
                seen("Marked as asked")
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
            case "share":
                seen("Watch its price")
            case "shops":
                seen("Caboose found 3 shops")
            case "group":
                seen("Add a shop")
            case "piece":
                seen("Cheaper per pair than last time")
            case "alert":
                seen("Is this price alert from Idealo about Tern NV2 2 TB?")
            case "listing":
                seen("It asks for PayPal Friends")
            default:
                break
            }
            Thread.sleep(forTimeInterval: 0.4)
            shot("\(seed)-\(theme)-\(size)")
            if large && ["alert", "listing", "group", "piece"].contains(seed) {
                for _ in 0..<6 { app.swipeUp() }
                Thread.sleep(forTimeInterval: 0.4)
                shot("\(seed)-end-\(theme)-\(size)")
            }
            if seed == "order_more" || seed == "receipt" {
                app.swipeUp()
                app.swipeUp()
                Thread.sleep(forTimeInterval: 0.4)
                shot("\(seed)-details-\(theme)-\(size)")
            }
            app.terminate()
        }
    }

    func testSeveralMailboxesStartOff() {
        launchSeed("mailbox_choice", theme: "light", large: false)
        seen("Find your orders in your mail?")
        let switches = app.switches
        XCTAssertGreaterThanOrEqual(switches.count, 3, "three mailbox switches")
        for i in 0..<switches.count { XCTAssertEqual(switches.element(boundBy: i).value as? String, "0") }
        let find = app.buttons["Find them"]
        for _ in 0..<8 {
            if find.exists, find.isHittable { break }
            app.swipeUp()
        }
        XCTAssertTrue(find.exists)
        XCTAssertFalse(find.isEnabled)
        seen("Gmail"); seen("Posteo"); seen("Outlook")
        app.terminate()
    }

    func testYourShoppingStartsFromStepOne() {
        launchSeed("start", theme: "light", large: false)
        tap("Your shopping")
        seen("Find your orders in Example?")
        for name in ["Find them", "No"] {
            let button = app.buttons[name].firstMatch
            for _ in 0..<8 {
                if button.exists, button.isHittable { break }
                app.swipeUp()
            }
            XCTAssert(button.waitForExistence(timeout: patience), "\(name) is not reachable")
        }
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

    func testSeededAddToCalendarSpansEveryExpectedDay() {
        launchSeed("order_more", theme: "light", large: false)
        let add = app.buttons["Add to calendar"].firstMatch
        for _ in 0..<8 {
            if add.exists, add.isHittable { break }
            app.swipeUp()
        }
        XCTAssert(add.waitForExistence(timeout: patience), "Add to calendar is not visible")
        add.tap()
        seen("Add to your calendar")
        let allDay = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "all day")).firstMatch
        XCTAssert(allDay.waitForExistence(timeout: patience), "the event is not all day")
        app.terminate()
    }

    func testSeededNoReplyShowsAddressBannerInCaboose() {
        launchSeed("noreply", theme: "light", large: false)
        seen("Ask Voltwerk about your order")
        let write = app.buttons["Write the mail"].firstMatch
        for _ in 0..<8 {
            if write.exists, write.isHittable { break }
            app.swipeUp()
        }
        XCTAssert(write.waitForExistence(timeout: patience), "Write the mail is not visible")
        write.tap()
        let banner = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "Add the shop's address")).firstMatch
        XCTAssert(banner.waitForExistence(timeout: patience), "the address banner is not shown")
        app.terminate()
    }

    func testSeededLateOrderOffersWriteTheMailAndIHaveIt() {
        launchSeed("late", theme: "light", large: false)
        seen("Ask Voltwerk about your order")
        seen("Tell Voltwerk it did not come")
        XCTAssertGreaterThanOrEqual(app.buttons.matching(identifier: "I have it").count, 2)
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

    private static let round1bSeeds = ["share", "shops", "group", "piece", "alert", "listing"]
    func testRound1bLightNormal() { captureGroup(theme: "light", large: false, seeds: Self.round1bSeeds) }
    func testRound1bDarkNormal() { captureGroup(theme: "dark", large: false, seeds: Self.round1bSeeds) }
    func testRound1bLightLargest() { captureGroup(theme: "light", large: true, seeds: Self.round1bSeeds) }
    func testRound1bDarkLargest() { captureGroup(theme: "dark", large: true, seeds: Self.round1bSeeds) }

    func testSeededShareShowsWatchItsPriceAndOpensTheSheetWithTheLinkInIt() {
        launchSeed("share", theme: "light", large: false)
        seen("Watch its price")
        tap("Watch its price")
        seen("Add a watch")
        let field = app.textFields.firstMatch
        XCTAssert(field.waitForExistence(timeout: patience))
        XCTAssertTrue((field.value as? String ?? "").contains("bytehaus.example/p/tern-nv2-2tb"), "the link is not in the sheet: \(String(describing: field.value))")
        app.terminate()
    }

    private func typeAProductName(theme: String, large: Bool) {
        launchSeed("share", theme: theme, large: large)
        seen("Watch its price")
        tap("Watch its price")
        seen("Add a watch")
        XCTAssert(app.textFields.firstMatch.waitForExistence(timeout: patience))
        // The chat's own box lies behind the sheet: the sheet's field is the one near the top.
        let field = app.textFields.allElementsBoundByIndex.first { $0.frame.minY > 50 && $0.frame.minY < 400 } ?? app.textFields.firstMatch
        field.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.5)).tap()
        XCTAssert(app.keyboards.firstMatch.waitForExistence(timeout: patience), "the keyboard did not come up")
        field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 80))
        // What lay after the cursor shows shorter each time: the cursor goes to its end and that goes too.
        for _ in 0..<4 where (field.value as? String)?.isEmpty == false {
            field.coordinate(withNormalizedOffset: CGVector(dx: 0.97, dy: 0.5)).tap()
            field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 80))
        }
        field.typeText("DDR5 32GB")
        XCTAssertEqual((field.value as? String)?.replacingOccurrences(of: "\u{00A0}", with: " "), "DDR5 32GB", "the space was lost")
        XCTAssert(button("Find it").waitForExistence(timeout: patience), "a product name reads Find it")
        shot("watch-name-\(theme)-\(large ? "largest" : "normal")")
        app.terminate()
    }

    func testWatchSheetKeepsASpaceInAProductName() { typeAProductName(theme: "light", large: false) }
    func testWatchSheetNameDarkLargest() { typeAProductName(theme: "dark", large: true) }

    func testShotsLightNormal() { captureGroup(theme: "light", large: false) }
    func testShotsDarkNormal() { captureGroup(theme: "dark", large: false) }
    func testShotsLightLargest() { captureGroup(theme: "light", large: true) }
    func testShotsDarkLargest() { captureGroup(theme: "dark", large: true) }

    private static let round1aSeeds = ["order_more", "asked", "late", "chat_card", "receipt"]
    func testRound1aLightNormal() { captureGroup(theme: "light", large: false, seeds: Self.round1aSeeds) }
    func testRound1aDarkNormal() { captureGroup(theme: "dark", large: false, seeds: Self.round1aSeeds) }
    func testRound1aLightLargest() { captureGroup(theme: "light", large: true, seeds: Self.round1aSeeds) }
    func testRound1aDarkLargest() { captureGroup(theme: "dark", large: true, seeds: Self.round1aSeeds) }

    /// The card of found orders before keeping, while keeping, after, and kept orders of one order merged in the list.
    private func captureReview(theme: String, large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("find", theme: theme, large: large)
        seen("4 orders found in your mail")
        seen("Not sure these are orders")
        shot("review-before-\(theme)-\(size)")
        if large {
            for _ in 0..<4 { app.swipeUp() }
            shot("review-before-end-\(theme)-\(size)")
        }
        tap("Keep 3 orders")
        seen("3 orders kept in Your shopping")
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "3 orders kept in Your shopping")).firstMatch.isHittable)
        shot("review-after-\(theme)-\(size)")
        tap("Done")
        seen("Merino socks, 3 pairs")
        XCTAssertTrue(app.staticTexts["Tern NV2 2 TB"].exists)
        XCTAssertFalse(app.staticTexts["Espresso beans 1 kg"].exists)
        shot("review-list-\(theme)-\(size)")
        app.terminate()
        launchSeed("find_keeping", theme: theme, large: large)
        seen("Keeping 3 orders")
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "Keeping 3 orders")).firstMatch.isHittable)
        XCTAssertFalse(button("Keep 3 orders").exists)
        shot("review-keeping-\(theme)-\(size)")
        app.terminate()
        launchSeed("merged", theme: theme, large: large)
        seen("Espresso beans 1 kg")
        shot("merge-old-\(theme)-\(size)")
        app.terminate()
    }

    private func capturePaypal(theme: String, large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("paypal", theme: theme, large: large)
        seen("Gamma SSD 2 TB")
        seen("Paid with PayPal")
        seen("Nothing watched yet. Caboose tells you when a price drops or an item is back in stock.")
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "service@")).firstMatch.exists, "an address is shown")
        XCTAssertEqual(app.buttons.matching(identifier: "Add a watch").count, 1, "Add a watch is repeated")
        shot("paypal-\(theme)-\(size)")
        app.swipeUp()
        shot("paypal-\(theme)-\(size)-more")
        app.terminate()
    }

    func testPaypalLightNormal() { capturePaypal(theme: "light", large: false) }
    func testPaypalDarkNormal() { capturePaypal(theme: "dark", large: false) }
    func testPaypalLightLargest() { capturePaypal(theme: "light", large: true) }
    func testPaypalDarkLargest() { capturePaypal(theme: "dark", large: true) }

    func testReviewLightNormal() { captureReview(theme: "light", large: false) }
    func testReviewDarkNormal() { captureReview(theme: "dark", large: false) }
    func testReviewLightLargest() { captureReview(theme: "light", large: true) }
    func testReviewDarkLargest() { captureReview(theme: "dark", large: true) }

    private func captureExtras(theme: String, large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("order_more", theme: theme, large: large)
        let add = app.buttons["Add to calendar"].firstMatch
        for _ in 0..<8 {
            if add.exists, add.isHittable { break }
            app.swipeUp()
        }
        _ = add.waitForExistence(timeout: patience)
        add.tap()
        _ = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "all day")).firstMatch.waitForExistence(timeout: patience)
        Thread.sleep(forTimeInterval: 0.4)
        shot("calendar-\(theme)-\(size)")
        app.terminate()

        launchSeed("noreply", theme: theme, large: large)
        let write = app.buttons["Write the mail"].firstMatch
        for _ in 0..<8 {
            if write.exists, write.isHittable { break }
            app.swipeUp()
        }
        _ = write.waitForExistence(timeout: patience)
        write.tap()
        _ = app.staticTexts.containing(NSPredicate(format: "label CONTAINS %@", "Add the shop's address")).firstMatch.waitForExistence(timeout: patience)
        Thread.sleep(forTimeInterval: 0.4)
        shot("banner-\(theme)-\(size)")
        app.terminate()
    }
    func testExtrasLightNormal() { captureExtras(theme: "light", large: false) }
    func testExtrasDarkNormal() { captureExtras(theme: "dark", large: false) }
    func testExtrasLightLargest() { captureExtras(theme: "light", large: true) }
    func testExtrasDarkLargest() { captureExtras(theme: "dark", large: true) }
}
