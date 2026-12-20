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
            case "gift_offer":
                seen("Turn it on")
            case "gift_calendars":
                seen("Family")
            case "gift_turn":
                seen("A gift: Mia's birthday")
            case "gift_settings":
                seen("Birthday and Christmas reminders")
            case "gift_ideas":
                seen("Blue enamel moka pot")
                if large {
                    for _ in 0..<4 { app.swipeDown() }
                    for _ in 0..<14 {
                        let all = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Gift ideas for Mia")).allElementsBoundByIndex
                        let top = all.max { $0.frame.minY < $1.frame.minY }
                        if let top, top.exists, top.frame.minY >= 110, top.frame.minY < 360 { break }
                        let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.60))
                        let to = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.48))
                        from.press(forDuration: 0.1, thenDragTo: to)
                    }
                }
            case "gift_lists":
                let heading = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Gift lists")).firstMatch
                for _ in 0..<8 {
                    if heading.exists, heading.isHittable, heading.frame.minY > 105, heading.frame.maxY < app.frame.height - 80 { break }
                    app.swipeUp()
                }
                seen("Blue enamel moka pot")
            default:
                break
            }
            shot("\(seed)-\(theme)-\(size)")
            if large && ["alert", "listing", "group", "piece", "gift_offer", "gift_turn", "gift_settings", "gift_ideas", "gift_lists"].contains(seed) {
                for _ in 0..<6 { app.swipeUp() }
                    shot("\(seed)-end-\(theme)-\(size)")
            }
            if seed == "order_more" || seed == "receipt" {
                app.swipeUp()
                app.swipeUp()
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

    private static let round2Seeds = ["gift_offer", "gift_turn", "gift_calendars", "gift_settings", "gift_ideas", "gift_lists"]
    func testRound2LightNormal() { captureGroup(theme: "light", large: false, seeds: Self.round2Seeds) }
    func testRound2DarkNormal() { captureGroup(theme: "dark", large: false, seeds: Self.round2Seeds) }
    func testRound2LightLargest() { captureGroup(theme: "light", large: true, seeds: Self.round2Seeds) }
    func testRound2DarkLargest() { captureGroup(theme: "dark", large: true, seeds: Self.round2Seeds) }

    private func captureGiftExtras(theme: String, large: Bool) {
        let size = large ? "largest" : "normal"
        launchSeed("gift_ideas", theme: theme, large: large)
        seen("Blue enamel moka pot")
        let keeps = app.buttons.matching(identifier: "Keep")
        var keep: XCUIElement?
        for _ in 0..<8 {
            keep = keeps.allElementsBoundByIndex.first { $0.exists && $0.isHittable }
            if keep != nil { break }
            app.swipeDown()
        }
        XCTAssertNotNil(keep, "Keep is not on the ideas card")
        keep?.tap()
        seen("Kept")
        let kept = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Kept")).firstMatch
        for _ in 0..<6 where !(kept.exists && kept.isHittable) { app.swipeDown() }
        shot("gift-ideas-kept-\(theme)-\(size)")
        app.terminate()

        launchSeed("gift_lists", theme: theme, large: large)
        let add = app.buttons["Add an idea"].firstMatch
        for _ in 0..<18 {
            if add.exists, add.isHittable, add.frame.maxY < app.frame.height - 20, add.frame.minY > 100 { break }
            app.swipeUp()
        }
        XCTAssert(add.exists && add.isHittable, "Add an idea is not on Your shopping")
        add.tap()
        seen("Who it is for")
        shot("gift-add-idea-\(theme)-\(size)")
        app.terminate()

        launchSeed("empty", theme: theme, large: large)
        seen("No gift ideas yet.")
        let emptyHeading = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Gift lists")).firstMatch
        for _ in 0..<8 {
            if emptyHeading.exists, emptyHeading.isHittable, emptyHeading.frame.minY > 105, emptyHeading.frame.maxY < app.frame.height - 80 { break }
            app.swipeUp()
        }
        shot("gift-lists-empty-\(theme)-\(size)")
        app.terminate()

        launchSeed("gift_lists", theme: theme, large: large)
        seen("Blue enamel moka pot")
        let more = app.buttons["More for Blue enamel moka pot"].firstMatch
        for _ in 0..<8 {
            if more.exists, more.isHittable, more.frame.minY > 70, more.frame.maxY < app.frame.height - 80 { break }
            app.swipeUp()
        }
        XCTAssert(more.exists && more.isHittable, "the gift row menu is not on Your shopping")
        more.tap()
        seen("Watch its price")
        shot("gift-list-menu-\(theme)-\(size)")
        tap("Watch its price")
        seen("Add a watch")
        shot("gift-watch-\(theme)-\(size)")
        app.terminate()
    }
    func testGiftExtrasLightNormal() { captureGiftExtras(theme: "light", large: false) }
    func testGiftExtrasDarkNormal() { captureGiftExtras(theme: "dark", large: false) }
    func testGiftExtrasLightLargest() { captureGiftExtras(theme: "light", large: true) }
    func testGiftExtrasDarkLargest() { captureGiftExtras(theme: "dark", large: true) }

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
        shot("banner-\(theme)-\(size)")
        app.terminate()
    }
    func testExtrasLightNormal() { captureExtras(theme: "light", large: false) }
    func testExtrasDarkNormal() { captureExtras(theme: "dark", large: false) }
    func testExtrasLightLargest() { captureExtras(theme: "light", large: true) }
    func testExtrasDarkLargest() { captureExtras(theme: "dark", large: true) }

    func testGiftOfferTurnsOnPicksCalendarAndShowsGiftStep() {
        launchSeed("gift_offer", theme: "light", large: false)
        seen("Caboose can remind you of birthdays and Christmas two weeks ahead, with gift ideas.")
        tap("Turn it on")
        seen("Which calendars hold the birthdays?")
        let holidays = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Holidays")).firstMatch
        XCTAssert(holidays.waitForExistence(timeout: patience), "Holidays is not on the calendar sheet")
        holidays.tap()
        XCTAssert(app.buttons["Cancel"].waitForExistence(timeout: patience), "Cancel is not on the calendar sheet")
        let done = app.buttons["Done"].firstMatch
        XCTAssert(done.waitForExistence(timeout: patience), "Done is not on the calendar sheet")
        done.tap()
        seen("Mia's birthday is on Sat 16 Jan.")
        app.navigationBars.buttons.firstMatch.tap()
        tap("Timetable")
        seen("A gift: Mia's birthday")
        app.terminate()
    }
}
